package com.kam.keyboard.ext.sync

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import androidx.core.content.FileProvider
import com.kam.keyboard.ext.clipboard.KamClipboardPolicy
import com.kam.keyboard.ext.security.KamOpSecGuard
import com.kam.keyboard.ext.vault.VaultItem
import com.kam.keyboard.ext.vault.VaultRepository
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Offline LAN / Hotspot WebSocket Sync Engine (`ws://<ip>:8765/ws?token=<token>` + `X-Auth-Token`):
 * - Auto-discovers updated laptop IP via UDP 8766 when Wi-Fi or Hotspot changes
 * - Compresses outgoing screenshots/images to WebP before sending `clip_push`
 * - Places incoming `clip_push` items from laptop directly into Android ClipboardManager & 80-item SQLite history
 * - Syncs permanent notes via `vault_sync`
 */
object KamSyncManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val wsHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // keep WebSocket open
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var appCtx: Context? = null

    private val _connectionState = MutableStateFlow(false)
    val connectionState: StateFlow<Boolean> = _connectionState

    fun init(context: Context) {
        appCtx = context.applicationContext
    }

    fun connectIfPaired(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (!KamSyncConfig.isPaired(ctx)) return
        if (_connectionState.value && activeSocket != null) return

        scope.launch {
            ensureConnectedInternal(ctx)
        }
    }

    fun disconnect() {
        runCatching { activeSocket?.close(1000, "disconnect") }
        activeSocket = null
        _connectionState.value = false
    }

    private suspend fun ensureConnectedInternal(context: Context): WebSocket? {
        activeSocket?.let { if (_connectionState.value) return it }
        val token = KamSyncConfig.getToken(context)
        if (token.isBlank()) return null

        var ip = KamSyncConfig.getIp(context)
        var port = KamSyncConfig.getPort(context)

        if (ip.isBlank() || !KamSyncConfig.isPrivateLanIp(ip)) {
            val found = UdpDiscoveryClient.discoverLaptop(context, 1400)
            if (found != null) {
                ip = found.ip
                port = found.port
            }
        }
        if (ip.isBlank() || !KamSyncConfig.isPrivateLanIp(ip)) return null

        val connected = tryOpenWebSocket(context, ip, port, token)
        if (connected != null) return connected

        // Stored IP failed (e.g., switched from home Wi-Fi to mobile hotspot) -> auto-discover via UDP 8766!
        val rediscovered = UdpDiscoveryClient.discoverLaptop(context, 1500) ?: return null
        return tryOpenWebSocket(context, rediscovered.ip, rediscovered.port, token)
    }

    private suspend fun tryOpenWebSocket(
        context: Context,
        ip: String,
        port: Int,
        token: String
    ): WebSocket? = withContext(Dispatchers.IO) {
        if (!KamSyncConfig.isPrivateLanIp(ip)) return@withContext null
        runCatching { activeSocket?.cancel() }

        val url = "ws://$ip:$port/ws?token=$token"
        val req = Request.Builder()
            .url(url)
            .addHeader("X-Auth-Token", token)
            .build()

        val latch = kotlinx.coroutines.CompletableDeferred<WebSocket?>()
        val socket = wsHttpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeSocket = webSocket
                _connectionState.value = true
                if (!latch.isCompleted) latch.complete(webSocket)
                // Immediately synchronize Vault upon connecting
                pushVaultSyncInternal(context, webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(context, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeSocket === webSocket) {
                    activeSocket = null
                    _connectionState.value = false
                }
                if (!latch.isCompleted) latch.complete(null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeSocket === webSocket) {
                    activeSocket = null
                    _connectionState.value = false
                }
                if (!latch.isCompleted) latch.complete(null)
            }
        })

        return@withContext runCatching {
            kotlinx.coroutines.withTimeoutOrNull(3200) { latch.await() }
        }.getOrNull().also {
            if (it == null) runCatching { socket.cancel() }
        }
    }

    fun sendClipboardEntryToLaptop(context: Context, entry: ClipboardHistoryEntry) {
        val ctx = context.applicationContext
        if (!KamSyncConfig.isPaired(ctx)) {
            showImeToast("Scan Laptop QR Code in KamSync Settings first")
            return
        }

        scope.launch {
            if (entry.filename == null) {
                val txt = entry.text.orEmpty()
                if (txt.isBlank()) return@launch
                if (KamOpSecGuard.shouldBlock(ctx, txt)) {
                    showImeToast(ctx.getString(R.string.kam_opsec_blocked))
                    return@launch
                }
                val ws = ensureConnectedInternal(ctx)
                if (ws == null) {
                    showImeToast("Laptop unreachable on Wi-Fi / Hotspot")
                    return@launch
                }
                val msg = buildJsonObject {
                    put("type", JsonPrimitive("clip_push"))
                    put("id", JsonPrimitive(UUID.randomUUID().toString()))
                    put("contentType", JsonPrimitive("text"))
                    put("text", JsonPrimitive(txt))
                    put("imageBase64", JsonPrimitive(""))
                    put("timestamp", JsonPrimitive(System.currentTimeMillis()))
                }.toString()
                val ok = ws.send(msg)
                showImeToast(if (ok) "Sent to Laptop (KamSync) ✓" else "Failed to send to Laptop")
            } else {
                val imgFile = KamClipboardPolicy.resolveClipboardFile(entry)
                if (imgFile == null) {
                    showImeToast("Image file unavailable")
                    return@launch
                }
                val webpBase64 = encodeImageFileToWebpBase64(imgFile)
                if (webpBase64.isNullOrEmpty()) {
                    showImeToast("Failed to compress image to WebP")
                    return@launch
                }
                val ws = ensureConnectedInternal(ctx)
                if (ws == null) {
                    showImeToast("Laptop unreachable on Wi-Fi / Hotspot")
                    return@launch
                }
                val msg = buildJsonObject {
                    put("type", JsonPrimitive("clip_push"))
                    put("id", JsonPrimitive(UUID.randomUUID().toString()))
                    put("contentType", JsonPrimitive("image"))
                    put("text", JsonPrimitive(""))
                    put("imageBase64", JsonPrimitive(webpBase64))
                    put("timestamp", JsonPrimitive(System.currentTimeMillis()))
                }.toString()
                val ok = ws.send(msg)
                showImeToast(if (ok) "Image sent to Laptop (WebP) ✓" else "Failed to send image")
            }
        }
    }

    fun syncVaultNow(context: Context) {
        val ctx = context.applicationContext
        if (!KamSyncConfig.isPaired(ctx)) return
        scope.launch {
            val ws = ensureConnectedInternal(ctx) ?: return@launch
            pushVaultSyncInternal(ctx, ws)
        }
    }

    private fun pushVaultSyncInternal(context: Context, ws: WebSocket) {
        val items = VaultRepository.getAll(context)
        val payload = buildJsonObject {
            put("type", JsonPrimitive("vault_sync"))
            put("items", buildJsonArray {
                items.forEach { it ->
                    if (!KamOpSecGuard.shouldBlock(context, it.content)) {
                        add(buildJsonObject {
                            put("id", JsonPrimitive(it.id))
                            put("title", JsonPrimitive(it.title))
                            put("category", JsonPrimitive(it.category))
                            put("content", JsonPrimitive(it.content))
                            put("updatedAt", JsonPrimitive(it.updatedAt))
                        })
                    }
                }
            })
        }.toString()
        runCatching { ws.send(payload) }
    }

    private fun handleIncomingMessage(context: Context, rawText: String) {
        val obj = runCatching { json.parseToJsonElement(rawText).jsonObject }.getOrNull() ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return

        when (type) {
            "clip_push" -> {
                val isIncognito = runCatching { Settings.getValues()?.mIncognitoModeEnabled == true }.getOrDefault(false)
                if (isIncognito) return

                val contentType = obj["contentType"]?.jsonPrimitive?.contentOrNull ?: "text"
                val ts = obj["timestamp"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()

                if (contentType == "text") {
                    val text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (text.isBlank() || KamOpSecGuard.shouldBlock(context, text)) return

                    scope.launch(Dispatchers.Main) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("KamSync", text))
                        ClipboardDao.getInstance(context)?.addClip(ts, false, text)
                        showImeToast("💻 Received clipboard from Laptop")
                    }
                } else if (contentType == "image") {
                    val b64 = obj["imageBase64"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (b64.isBlank()) return
                    val cleanB64 = b64.substringAfter("base64,", b64)
                    val bytes = runCatching { Base64.decode(cleanB64, Base64.DEFAULT) }.getOrNull() ?: return
                    if (bytes.isEmpty()) return

                    val clipDir = File(context.filesDir, "clipboard").apply { mkdirs() }
                    val tmpImg = File(clipDir, "kamsync_${System.currentTimeMillis()}.webp")
                    runCatching { tmpImg.writeBytes(bytes) }.onFailure { return }

                    val authority = context.getString(R.string.clipboard_provider_authority)
                    val uri = runCatching { FileProvider.getUriForFile(context, authority, tmpImg) }.getOrNull()

                    scope.launch(Dispatchers.Main) {
                        ClipboardDao.getInstance(context)?.insertNewEntry(
                            timestamp = ts,
                            pinned = false,
                            text = "KamSync Image",
                            filename = tmpImg.name,
                            mimeTypes = listOf("image/webp"),
                            context = context
                        )
                        if (uri != null) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = ClipData(
                                ClipDescription("KamSync Image", arrayOf("image/webp")),
                                ClipData.Item(uri)
                            )
                            runCatching { cm?.setPrimaryClip(clip) }
                        }
                        showImeToast("💻 Image received from Laptop")
                    }
                }
            }

            "vault_sync" -> {
                val arr = obj["items"]?.jsonArray ?: return
                val remoteList = arr.mapNotNull { el ->
                    val itemObj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val content = itemObj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (content.isBlank()) return@mapNotNull null
                    VaultItem(
                        id = itemObj["id"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { UUID.randomUUID().toString() },
                        title = itemObj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        category = itemObj["category"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "note" },
                        content = content,
                        updatedAt = itemObj["updatedAt"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()
                    )
                }
                VaultRepository.mergeRemoteSync(context, remoteList) { txt ->
                    KamOpSecGuard.shouldBlock(context, txt)
                }
            }
        }
    }

    fun encodeImageFileToWebpBase64(file: File, maxDim: Int = 1400, quality: Int = 84): String? {
        return runCatching {
            val orig = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val w = orig.width
            val h = orig.height
            val bitmap = if (w > maxDim || h > maxDim) {
                val scale = min(maxDim.toFloat() / w, maxDim.toFloat() / h)
                Bitmap.createScaledBitmap(
                    orig,
                    (w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1),
                    true
                )
            } else orig

            val baos = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            bitmap.compress(format, quality, baos)
            if (bitmap !== orig) bitmap.recycle()
            orig.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun showImeToast(message: String) {
        scope.launch(Dispatchers.Main) {
            runCatching { KeyboardSwitcher.getInstance().showToast(message, true) }
        }
    }
}
