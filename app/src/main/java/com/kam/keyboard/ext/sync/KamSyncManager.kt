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
import com.kam.keyboard.ext.updater.RemoteVersionInfo
import com.kam.keyboard.ext.vault.VaultItem
import com.kam.keyboard.ext.vault.VaultRepository
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bidirectional Offline LAN & Mobile Hotspot Sync Engine (`KamKeyboard <-> KamSync`):
 * - Uses [LanNetworkBinder] so sockets route directly over local Wi-Fi / Hotspot (`wlan0`, `ap0`),
 *   bypassing 4G+/5G cellular routing, HTTP proxies, and full-tunnel VPNs.
 * - Auto-discovers updated laptop IP via UDP 8766 + fast TCP 8765 `/api/ping` subnet sweep.
 * - Maintains persistent WebSocket with automatic reconnect & keyboard-wakeup checks.
 * - Includes HTTP REST fallback (`POST /api/clip-from-phone` + `GET /api/pull-phone-clips`)
 *   so transfers succeed even if WebSocket was temporarily asleep!
 */
object KamSyncManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val connectMutex = Mutex()
    private val seenClipIds: MutableSet<String> =
        Collections.synchronizedSet(object : LinkedHashSet<String>() {
            override fun add(element: String): Boolean {
                val added = super.add(element)
                if (size > 120) {
                    val it = iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
                return added
            }
        })
    private val recentRemoteContentHashes: MutableMap<String, Long> =
        Collections.synchronizedMap(LinkedHashMap())

    private fun sha256Text(text: String): String {
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }.getOrDefault(text.hashCode().toString())
    }

    private fun markRemoteContentReceived(key: String) {
        val now = System.currentTimeMillis()
        synchronized(recentRemoteContentHashes) {
            val it = recentRemoteContentHashes.entries.iterator()
            while (it.hasNext()) {
                if (now - it.next().value > 15_000L) it.remove()
            }
            recentRemoteContentHashes[key] = now
        }
    }

    private fun wasRecentlyReceivedFromRemote(key: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(recentRemoteContentHashes) {
            val ts = recentRemoteContentHashes[key] ?: return false
            return now - ts <= 15_000L
        }
    }

    @Volatile
    private var wsClient: OkHttpClient? = null
    @Volatile
    private var plainWsClient: OkHttpClient? = null
    @Volatile
    private var restClient: OkHttpClient? = null
    @Volatile
    private var plainRestClient: OkHttpClient? = null
    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var activeBridge: PhoneBridgeServer.BridgeSession? = null
    @Volatile
    private var appCtx: Context? = null
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var lastWakeCheckMs: Long = 0L
    @Volatile
    private var lastFailureError: String = ""

    @Volatile
    private var pendingUpdateMetaDeferred: CompletableDeferred<RemoteVersionInfo?>? = null
    @Volatile
    private var pendingApkDownloadStream: java.io.OutputStream? = null
    @Volatile
    private var pendingApkBytesWritten: Long = 0L
    @Volatile
    private var pendingApkProgressCb: ((Int) -> Unit)? = null
    @Volatile
    private var pendingApkDeferred: CompletableDeferred<Boolean>? = null

    fun hasActiveChannel(): Boolean {
        return activeBridge?.isAlive == true || (_connectionState.value && activeSocket != null)
    }

    suspend fun queryUpdateMetaViaActiveChannel(timeoutMs: Long = 1800L): RemoteVersionInfo? = withContext(Dispatchers.IO) {
        if (!hasActiveChannel()) return@withContext null
        val deferred = CompletableDeferred<RemoteVersionInfo?>()
        pendingUpdateMetaDeferred = deferred
        val req = buildJsonObject {
            put("type", JsonPrimitive("update_meta_req"))
            put("timestamp", JsonPrimitive(System.currentTimeMillis()))
        }.toString()
        if (!sendOverActiveChannel(req)) {
            pendingUpdateMetaDeferred = null
            return@withContext null
        }
        val res = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pendingUpdateMetaDeferred = null
        res
    }

    suspend fun downloadApkViaActiveChannel(
        destFile: File,
        onProgress: (Int) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (!hasActiveChannel()) return@withContext false
        val deferred = CompletableDeferred<Boolean>()
        val fos = runCatching { java.io.BufferedOutputStream(java.io.FileOutputStream(destFile)) }.getOrNull()
            ?: return@withContext false
        pendingApkBytesWritten = 0L
        pendingApkProgressCb = onProgress
        pendingApkDownloadStream = fos
        pendingApkDeferred = deferred
        try {
            val req = buildJsonObject {
                put("type", JsonPrimitive("update_apk_req"))
                put("timestamp", JsonPrimitive(System.currentTimeMillis()))
            }.toString()
            if (!sendOverActiveChannel(req)) {
                return@withContext false
            }
            withTimeoutOrNull(45_000L) { deferred.await() } == true
        } finally {
            runCatching { fos.flush(); fos.close() }
            pendingApkDownloadStream = null
            pendingApkProgressCb = null
            pendingApkDeferred = null
        }
    }

    private val _connectionState = MutableStateFlow(false)
    val connectionState: StateFlow<Boolean> = _connectionState

    private val _statusDetail = MutableStateFlow("")
    val statusDetail: StateFlow<String> = _statusDetail

    fun init(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        ensureHttpClients(ctx)
        PhoneBridgeServer.ensureStarted(ctx)
    }

    internal fun onBridgeSessionConnected(context: Context, session: PhoneBridgeServer.BridgeSession) {
        val prev = activeBridge
        activeBridge = session
        if (prev != null && prev !== session) {
            runCatching { prev.close() }
        }
        lastFailureError = ""
        _connectionState.value = true
        _statusDetail.value = "Connected to ${session.deviceName} (${session.remoteIp}) ✓"
        pushVaultSyncViaBridge(context, session)
    }

    internal fun onBridgeSessionDisconnected(session: PhoneBridgeServer.BridgeSession) {
        if (activeBridge === session) {
            activeBridge = null
            if (activeSocket == null) {
                _connectionState.value = false
            }
        }
    }

    internal fun onBridgeMessageReceived(
        context: Context,
        session: PhoneBridgeServer.BridgeSession,
        rawLine: String
    ) {
        val obj = runCatching { json.parseToJsonElement(rawLine).jsonObject }.getOrNull() ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (type == "ping") {
            val pong = buildJsonObject {
                put("type", JsonPrimitive("pong"))
                put("timestamp", JsonPrimitive(System.currentTimeMillis()))
            }.toString()
            session.sendLine(pong)
            return
        }
        handleIncomingJsonObject(context, obj)
    }

    private fun sendOverActiveChannel(rawJson: String): Boolean {
        val bridge = activeBridge
        if (bridge != null && bridge.isAlive && bridge.sendLine(rawJson)) {
            return true
        }
        val ws = activeSocket
        if (ws != null && _connectionState.value && runCatching { ws.send(rawJson) }.getOrDefault(false)) {
            return true
        }
        return false
    }

    private fun pushVaultSyncViaBridge(context: Context, session: PhoneBridgeServer.BridgeSession) {
        val payload = buildVaultSyncJson(context)
        session.sendLine(payload)
    }

    private fun ensureHttpClients(context: Context) {
        if (wsClient == null) {
            wsClient = LanNetworkBinder.buildLanHttpClient(
                context = context,
                connectTimeoutMs = 2600L,
                readTimeoutMs = 0L, // keep WebSocket open indefinitely
                pingIntervalSec = 20L
            )
        }
        if (plainWsClient == null) {
            plainWsClient = LanNetworkBinder.buildPlainOsHttpClient(
                connectTimeoutMs = 2600L,
                readTimeoutMs = 0L,
                pingIntervalSec = 20L
            )
        }
        if (restClient == null) {
            restClient = LanNetworkBinder.buildLanHttpClient(
                context = context,
                connectTimeoutMs = 2600L,
                readTimeoutMs = 6000L
            )
        }
        if (plainRestClient == null) {
            plainRestClient = LanNetworkBinder.buildPlainOsHttpClient(
                connectTimeoutMs = 2600L,
                readTimeoutMs = 6000L
            )
        }
    }

    fun connectIfPaired(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        ensureHttpClients(ctx)
        PhoneBridgeServer.ensureStarted(ctx)
        if (!KamSyncConfig.isPaired(ctx)) return
        if (activeBridge?.isAlive == true || (_connectionState.value && activeSocket != null)) {
            _connectionState.value = true
            return
        }

        scope.launch {
            val ws = ensureConnectedInternal(ctx)
            if (ws != null) {
                pullPendingClipsFromLaptopInternal(ctx)
            }
        }
    }

    /**
     * Triggered every time the keyboard opens on screen (`LatinIME.onWindowShown`).
     * Reconnects automatically if the socket dropped while phone slept or switched to Hotspot.
     */
    fun onKeyboardShown(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        PhoneBridgeServer.ensureStarted(ctx)
        if (!KamSyncConfig.isPaired(ctx)) return
        val now = System.currentTimeMillis()
        if (activeBridge?.isAlive == true) {
            _connectionState.value = true
            return
        }
        if (_connectionState.value && activeSocket != null) {
            if (now - lastWakeCheckMs > 8000L) {
                lastWakeCheckMs = now
                scope.launch { pullPendingClipsFromLaptopInternal(ctx) }
            }
            return
        }
        if (now - lastWakeCheckMs < 3500L) return
        lastWakeCheckMs = now
        connectIfPaired(ctx)
    }

    fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        runCatching { activeBridge?.close() }
        activeBridge = null
        runCatching { activeSocket?.close(1000, "disconnect") }
        activeSocket = null
        _connectionState.value = false
    }

    private fun scheduleAutoReconnect(context: Context) {
        if (!KamSyncConfig.isPaired(context)) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            val delays = longArrayOf(2500L, 6000L, 14000L, 25000L)
            for (waitMs in delays) {
                delay(waitMs)
                if (!KamSyncConfig.isPaired(context)) break
                if (_connectionState.value && activeSocket != null) break
                val ws = ensureConnectedInternal(context)
                if (ws != null) {
                    pullPendingClipsFromLaptopInternal(context)
                    break
                }
            }
        }
    }

    private suspend fun ensureConnectedInternal(context: Context): WebSocket? = connectMutex.withLock {
        ensureHttpClients(context)
        PhoneBridgeServer.ensureStarted(context)
        if (activeBridge?.isAlive == true) {
            _connectionState.value = true
            return@withLock null
        }
        activeSocket?.let { if (_connectionState.value) return@withLock it }

        val token = KamSyncConfig.getToken(context)
        if (token.isBlank()) return@withLock null
        val port = KamSyncConfig.getPort(context)

        lastFailureError = ""
        // 1. Try all known candidate IPs first ( prioritizing an IP on the current Wi-Fi/Hotspot subnet! )
        val candidates = KamSyncConfig.getCandidateIps(context).sortedByDescending { ip ->
            LanNetworkBinder.findMatchingLocalAddress(ip, context) != null
        }

        for (candidateIp in candidates) {
            val ws = tryOpenWebSocket(context, candidateIp, port, token)
            if (ws != null) {
                KamSyncConfig.updateDiscoveredIpAndPort(context, candidateIp, port)
                _statusDetail.value = "Connected ($candidateIp:$port)"
                return@withLock ws
            }
            if (lastFailureError.contains("401") || lastFailureError.contains("Token mismatch", ignoreCase = true)) {
                _statusDetail.value = "توکن امنیتی با لپ‌تاپ مطابقت ندارد — لطفاً کد QR را دوباره اسکن کنید"
                return@withLock null
            }
        }

        // 2. Stored IP(s) unreachable (e.g. switched between Home Wi-Fi and Mobile Hotspot) -> run Dual UDP+TCP discovery!
        _statusDetail.value = "Searching Wi-Fi / Hotspot for KamSync…"
        val rediscovered = UdpDiscoveryClient.discoverLaptop(context, 1700)
        if (rediscovered != null) {
            val ws = tryOpenWebSocket(context, rediscovered.ip, rediscovered.port, token)
            if (ws != null) {
                _statusDetail.value = "Connected to ${rediscovered.deviceName} (${rediscovered.ip}:${rediscovered.port})"
                return@withLock ws
            }
            if (lastFailureError.contains("401") || lastFailureError.contains("Token mismatch", ignoreCase = true)) {
                _statusDetail.value = "لپ‌تاپ (${rediscovered.ip}) پیدا شد اما توکن اشتباه است — کد QR را دوباره اسکن کنید"
                return@withLock null
            }
        }

        if (activeBridge?.isAlive == true) {
            _connectionState.value = true
            return@withLock null
        }
        _statusDetail.value = if (lastFailureError.isNotBlank()) {
            "Laptop unreachable ($lastFailureError)"
        } else {
            "Laptop offline or unreachable on current network"
        }
        return@withLock null
    }

    private suspend fun tryOpenWebSocket(
        context: Context,
        ip: String,
        port: Int,
        token: String
    ): WebSocket? = withContext(Dispatchers.IO) {
        if (!KamSyncConfig.isPrivateLanIp(ip)) return@withContext null
        val primary = wsClient ?: return@withContext null
        val fallback = plainWsClient
        val ws = tryOpenWebSocketWithClient(context, primary, ip, port, token)
        if (ws != null) return@withContext ws
        if (lastFailureError.contains("401")) return@withContext null
        if (fallback != null) {
            return@withContext tryOpenWebSocketWithClient(context, fallback, ip, port, token)
        }
        return@withContext null
    }

    private suspend fun tryOpenWebSocketWithClient(
        context: Context,
        client: OkHttpClient,
        ip: String,
        port: Int,
        token: String
    ): WebSocket? = withContext(Dispatchers.IO) {
        runCatching { activeSocket?.cancel() }

        val url = "ws://$ip:$port/ws?token=$token"
        val req = Request.Builder()
            .url(url)
            .addHeader("X-Auth-Token", token)
            .build()

        val latch = CompletableDeferred<WebSocket?>()
        val socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                lastFailureError = ""
                activeSocket = webSocket
                _connectionState.value = true
                _statusDetail.value = "Connected ($ip:$port)"
                if (!latch.isCompleted) latch.complete(webSocket)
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
                    if (code != 1000) scheduleAutoReconnect(context)
                }
                if (!latch.isCompleted) latch.complete(null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val httpCode = response?.code
                lastFailureError = if (httpCode != null) {
                    "HTTP $httpCode"
                } else {
                    "${t.javaClass.simpleName}: ${t.message.orEmpty().take(48)}"
                }
                if (activeSocket === webSocket) {
                    activeSocket = null
                    _connectionState.value = false
                    if (httpCode != 401) scheduleAutoReconnect(context)
                }
                if (!latch.isCompleted) latch.complete(null)
            }
        })

        return@withContext runCatching {
            withTimeoutOrNull(2700L) { latch.await() }
        }.getOrNull().also {
            if (it == null) runCatching { socket.cancel() }
        }
    }

    /**
     * Fallback HTTP POST to `/api/clip-from-phone` if WebSocket is closed or mid-reconnect.
     */
    private suspend fun postClipViaHttpFallback(context: Context, payloadJson: String): Boolean =
        withContext(Dispatchers.IO) {
            ensureHttpClients(context)
            val client = restClient ?: return@withContext false
            val token = KamSyncConfig.getToken(context)
            if (token.isBlank()) return@withContext false

            var ip = KamSyncConfig.getIp(context)
            var port = KamSyncConfig.getPort(context)
            if (!KamSyncConfig.isPrivateLanIp(ip)) {
                val found = UdpDiscoveryClient.discoverLaptop(context, 1500) ?: return@withContext false
                ip = found.ip
                port = found.port
            }

            fun attemptPost(targetIp: String, targetPort: Int): Boolean {
                val req = Request.Builder()
                    .url("http://$targetIp:$targetPort/api/clip-from-phone")
                    .addHeader("X-Auth-Token", token)
                    .post(payloadJson.toRequestBody(JSON_MEDIA))
                    .build()
                val okPrimary = runCatching {
                    client.newCall(req).execute().use { resp ->
                        if (resp.code == 401) lastFailureError = "HTTP 401 Token mismatch"
                        resp.isSuccessful
                    }
                }.getOrDefault(false)
                if (okPrimary) return true
                val fallback = plainRestClient ?: return false
                return runCatching {
                    fallback.newCall(req).execute().use { resp ->
                        if (resp.code == 401) lastFailureError = "HTTP 401 Token mismatch"
                        resp.isSuccessful
                    }
                }.getOrDefault(false)
            }

            if (attemptPost(ip, port)) return@withContext true

            val rediscovered = UdpDiscoveryClient.discoverLaptop(context, 1500) ?: return@withContext false
            attemptPost(rediscovered.ip, rediscovered.port)
        }

    private suspend fun pullPendingClipsFromLaptopInternal(context: Context) = withContext(Dispatchers.IO) {
        ensureHttpClients(context)
        val client = restClient ?: return@withContext
        val token = KamSyncConfig.getToken(context)
        val ip = KamSyncConfig.getIp(context)
        val port = KamSyncConfig.getPort(context)
        if (token.isBlank() || !KamSyncConfig.isPrivateLanIp(ip)) return@withContext

        runCatching {
            val req = Request.Builder()
                .url("http://$ip:$port/api/pull-phone-clips")
                .addHeader("X-Auth-Token", token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                val clips = obj["clips"]?.jsonArray ?: return@use
                for (el in clips) {
                    handleIncomingMessage(context, el.toString())
                }
            }
        }
    }

    suspend fun testConnectionAndSync(context: Context): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        ensureHttpClients(ctx)
        PhoneBridgeServer.ensureStarted(ctx)
        if (!KamSyncConfig.isPaired(ctx)) {
            return@withContext false to "Not paired yet — scan QR or enter IP + Token below."
        }
        // If Reverse Hotspot Bridge is already live, verify & sync over it immediately!
        activeBridge?.takeIf { it.isAlive }?.let { bridge ->
            pushVaultSyncViaBridge(ctx, bridge)
            _connectionState.value = true
            return@withContext true to "Connected to ${bridge.deviceName} (${bridge.remoteIp}) ✓"
        }

        runCatching { activeSocket?.close(1000, "retest") }
        activeSocket = null
        val ws = ensureConnectedInternal(ctx)
        if (ws != null) {
            pullPendingClipsFromLaptopInternal(ctx)
            val ip = KamSyncConfig.getIp(ctx)
            val port = KamSyncConfig.getPort(ctx)
            val name = KamSyncConfig.getDeviceName(ctx)
            return@withContext true to "Connected to $name ($ip:$port) ✓"
        }
        // Wait briefly in case UDP wake packet or KamSync Gateway scanner just connected to PhoneBridgeServer (:8767)
        repeat(8) {
            val bridge = activeBridge
            if (bridge != null && bridge.isAlive) {
                pushVaultSyncViaBridge(ctx, bridge)
                _connectionState.value = true
                return@withContext true to "Connected to ${bridge.deviceName} (${bridge.remoteIp}) ✓"
            }
            delay(300L)
        }
        if (lastFailureError.contains("401")) {
            return@withContext false to "لپ‌تاپ در دسترس است اما توکن اشتباه است — لطفاً کد QR داخل KamSync کامپیوتر را دوباره اسکن کنید."
        }
        val vpnHint = if (LanNetworkBinder.isVpnActive(ctx)) {
            " (اگر VPN روشن است، گزینه Bypass LAN را در VPN فعال کنید)"
        } else ""
        val errSuffix = if (lastFailureError.isNotBlank()) " [$lastFailureError]" else ""
        return@withContext false to ("Could not reach KamSync on Wi-Fi / Hotspot. Make sure KamSync Desktop is running.$errSuffix$vpnHint")
    }

    /**
     * Automatically pushes newly copied local text or screenshots to paired KamSync Desktop
     * when Auto-Sync is enabled (guarded by OpSec, User Incognito, and Remote Echo Suppression).
     */
    fun onLocalClipboardAdded(context: Context, entry: ClipboardHistoryEntry) {
        val ctx = context.applicationContext
        if (!KamSyncConfig.isPaired(ctx) || !KamSyncConfig.isAutoSyncEnabled(ctx)) return
        val userIncognito = ctx.prefs().getBoolean(
            Settings.PREF_ALWAYS_INCOGNITO_MODE,
            Defaults.PREF_ALWAYS_INCOGNITO_MODE
        )
        if (userIncognito) return

        if (entry.filename == null) {
            val txt = entry.text.orEmpty()
            if (txt.isBlank()) return
            val key = "txt:${sha256Text(txt)}"
            if (wasRecentlyReceivedFromRemote(key)) return
            if (KamOpSecGuard.shouldBlock(ctx, txt)) return
            pushEntryInternal(ctx, entry, silent = true)
        } else {
            val key = "file:${entry.filename}"
            if (wasRecentlyReceivedFromRemote(key)) return
            pushEntryInternal(ctx, entry, silent = true)
        }
    }

    /**
     * Triggered from the `💻 Sync` button in the Clipboard strip:
     * reconnects, pulls queued PC clips, syncs Vault, and pushes the phone's newest clip if present.
     */
    fun manualSyncClipboardAndVault(context: Context) {
        val ctx = context.applicationContext
        if (!KamSyncConfig.isPaired(ctx)) {
            showImeToast("ابتدا در تنظیمات KamSync با لپ‌تاپ جفت شوید")
            return
        }
        scope.launch {
            PhoneBridgeServer.ensureStarted(ctx)
            val bridge = activeBridge?.takeIf { it.isAlive }
            if (bridge != null) {
                pushVaultSyncViaBridge(ctx, bridge)
                val latestEntry = runCatching { ClipboardDao.getInstance(ctx)?.getAll()?.firstOrNull() }.getOrNull()
                if (latestEntry != null) {
                    onLocalClipboardAdded(ctx, latestEntry)
                }
                showImeToast("💻 همگام‌سازی با لپ‌تاپ انجام شد ✓")
                return@launch
            }
            val ws = ensureConnectedInternal(ctx)
            if (ws != null || activeBridge?.isAlive == true) {
                if (ws != null) {
                    pullPendingClipsFromLaptopInternal(ctx)
                    pushVaultSyncInternal(ctx, ws)
                } else {
                    activeBridge?.let { pushVaultSyncViaBridge(ctx, it) }
                }
                val latestEntry = runCatching { ClipboardDao.getInstance(ctx)?.getAll()?.firstOrNull() }.getOrNull()
                if (latestEntry != null) {
                    onLocalClipboardAdded(ctx, latestEntry)
                }
                showImeToast("💻 همگام‌سازی با لپ‌تاپ انجام شد ✓")
            } else {
                val vpnTip = if (LanNetworkBinder.isVpnActive(ctx)) " (Bypass LAN را در VPN بررسی کنید)" else ""
                showImeToast("لپ‌تاپ در شبکه وای‌فای/هات‌اسپات یافت نشد$vpnTip")
            }
        }
    }

    fun sendClipboardEntryToLaptop(context: Context, entry: ClipboardHistoryEntry) {
        val ctx = context.applicationContext
        if (!KamSyncConfig.isPaired(ctx)) {
            showImeToast("Pair Laptop in KamSync Settings first")
            return
        }
        pushEntryInternal(ctx, entry, silent = false)
    }

    private fun pushEntryInternal(context: Context, entry: ClipboardHistoryEntry, silent: Boolean) {
        val ctx = context.applicationContext
        scope.launch {
            if (entry.filename == null) {
                val txt = entry.text.orEmpty()
                if (txt.isBlank()) return@launch
                if (KamOpSecGuard.shouldBlock(ctx, txt)) {
                    if (!silent) showImeToast(ctx.getString(R.string.kam_opsec_blocked))
                    return@launch
                }
                val clipId = UUID.randomUUID().toString()
                seenClipIds.add(clipId)
                val msg = buildJsonObject {
                    put("type", JsonPrimitive("clip_push"))
                    put("id", JsonPrimitive(clipId))
                    put("contentType", JsonPrimitive("text"))
                    put("text", JsonPrimitive(txt))
                    put("imageBase64", JsonPrimitive(""))
                    put("timestamp", JsonPrimitive(System.currentTimeMillis()))
                }.toString()

                val ok = sendOverActiveChannel(msg) || run {
                    val ws = ensureConnectedInternal(ctx)
                    sendOverActiveChannel(msg) || (ws != null && runCatching { ws.send(msg) }.getOrDefault(false)) ||
                        postClipViaHttpFallback(ctx, msg)
                }
                if (!silent) {
                    val failMsg = if (lastFailureError.contains("401")) {
                        "توکن KamSync اشتباه است — کد QR را دوباره اسکن کنید"
                    } else {
                        "Laptop unreachable on Wi-Fi / Hotspot"
                    }
                    showImeToast(if (ok) "Sent to Laptop (KamSync) ✓" else failMsg)
                }
            } else {
                val imgFile = KamClipboardPolicy.resolveClipboardFile(entry)
                if (imgFile == null) {
                    if (!silent) showImeToast("Image file unavailable")
                    return@launch
                }
                val webpBase64 = encodeImageFileToWebpBase64(imgFile)
                if (webpBase64.isNullOrEmpty()) {
                    if (!silent) showImeToast("Failed to compress image to WebP")
                    return@launch
                }
                val clipId = UUID.randomUUID().toString()
                seenClipIds.add(clipId)
                val msg = buildJsonObject {
                    put("type", JsonPrimitive("clip_push"))
                    put("id", JsonPrimitive(clipId))
                    put("contentType", JsonPrimitive("image"))
                    put("text", JsonPrimitive(""))
                    put("imageBase64", JsonPrimitive(webpBase64))
                    put("timestamp", JsonPrimitive(System.currentTimeMillis()))
                }.toString()

                val ok = sendOverActiveChannel(msg) || run {
                    val ws = ensureConnectedInternal(ctx)
                    sendOverActiveChannel(msg) || (ws != null && runCatching { ws.send(msg) }.getOrDefault(false)) ||
                        postClipViaHttpFallback(ctx, msg)
                }
                if (!silent) {
                    showImeToast(if (ok) "Image sent to Laptop (WebP) ✓" else "Laptop unreachable on Wi-Fi / Hotspot")
                }
            }
        }
    }

    fun syncVaultNow(context: Context) {
        val ctx = context.applicationContext
        if (!KamSyncConfig.isPaired(ctx)) return
        scope.launch {
            val bridge = activeBridge?.takeIf { it.isAlive }
            if (bridge != null) {
                pushVaultSyncViaBridge(ctx, bridge)
                return@launch
            }
            val ws = ensureConnectedInternal(ctx)
            if (ws != null) {
                pushVaultSyncInternal(ctx, ws)
                pullPendingClipsFromLaptopInternal(ctx)
            } else {
                activeBridge?.takeIf { it.isAlive }?.let { pushVaultSyncViaBridge(ctx, it) }
            }
        }
    }

    private fun buildVaultSyncJson(context: Context): String {
        val items = VaultRepository.getAll(context)
        return buildJsonObject {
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
    }

    private fun pushVaultSyncInternal(context: Context, ws: WebSocket) {
        runCatching { ws.send(buildVaultSyncJson(context)) }
    }

    private fun handleIncomingMessage(context: Context, rawText: String) {
        val obj = runCatching { json.parseToJsonElement(rawText).jsonObject }.getOrNull() ?: return
        handleIncomingJsonObject(context, obj)
    }

    private fun handleIncomingJsonObject(context: Context, obj: JsonObject) {
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return

        when (type) {
            "clip_push" -> {
                val clipId = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (clipId.isNotBlank() && !seenClipIds.add(clipId)) {
                    return // Deduplicate if delivered via both WS and pending pull
                }

                val userIncognito = runCatching {
                    context.prefs().getBoolean(
                        Settings.PREF_ALWAYS_INCOGNITO_MODE,
                        Defaults.PREF_ALWAYS_INCOGNITO_MODE
                    )
                }.getOrDefault(false)
                if (userIncognito) return

                val contentType = obj["contentType"]?.jsonPrimitive?.contentOrNull ?: "text"
                val ts = obj["timestamp"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()

                if (contentType == "text") {
                    val text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (text.isBlank() || KamOpSecGuard.shouldBlock(context, text)) return
                    markRemoteContentReceived("txt:${sha256Text(text)}")

                    scope.launch(Dispatchers.Main) {
                        ClipboardDao.getInstance(context)?.addClip(ts, false, text, context, fromRemoteSync = true)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        runCatching { cm?.setPrimaryClip(ClipData.newPlainText("KamSync", text)) }
                        showImeToast("💻 متن از لپ‌تاپ دریافت شد ✓")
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
                    markRemoteContentReceived("file:${tmpImg.name}")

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
                        showImeToast("💻 تصویر از لپ‌تاپ دریافت شد ✓")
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

            "hello" -> {
                val devName = obj["deviceName"]?.jsonPrimitive?.contentOrNull
                if (!devName.isNullOrBlank()) {
                    KamSyncConfig.updateDiscoveredIpAndPort(
                        context,
                        KamSyncConfig.getIp(context),
                        KamSyncConfig.getPort(context),
                        devName
                    )
                }
            }

            "update_meta_res" -> {
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                if (!ok) {
                    pendingUpdateMetaDeferred?.complete(null)
                    return
                }
                val code = obj["versionCode"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                val name = obj["versionName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val notes = obj["releaseNotes"]?.jsonPrimitive?.contentOrNull.orEmpty()
                pendingUpdateMetaDeferred?.complete(
                    if (code > 0) RemoteVersionInfo(versionCode = code, versionName = name, releaseNotes = notes) else null
                )
            }

            "update_apk_chunk" -> {
                val stream = pendingApkDownloadStream ?: return
                val b64 = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val total = obj["totalBytes"]?.jsonPrimitive?.longOrNull ?: 0L
                if (b64.isNotEmpty()) {
                    val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        runCatching {
                            stream.write(bytes)
                            pendingApkBytesWritten += bytes.size
                            if (total > 0L) {
                                val pct = ((pendingApkBytesWritten * 100L) / total).toInt().coerceIn(0, 99)
                                pendingApkProgressCb?.invoke(pct)
                            }
                        }.onFailure {
                            pendingApkDeferred?.complete(false)
                        }
                    }
                }
            }

            "update_apk_done" -> {
                runCatching { pendingApkDownloadStream?.flush() }
                pendingApkProgressCb?.invoke(100)
                pendingApkDeferred?.complete(true)
            }

            "update_apk_err" -> {
                pendingApkDeferred?.complete(false)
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
