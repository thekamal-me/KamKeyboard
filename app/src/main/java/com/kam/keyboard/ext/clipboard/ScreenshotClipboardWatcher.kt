package com.kam.keyboard.ext.clipboard

import android.Manifest
import android.content.ClipDescription
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * Watches Android MediaStore for newly captured system screenshots (Xiaomi HyperOS, Samsung One UI,
 * Pixel/AOSP) which save to `Pictures/Screenshots` or `DCIM/Screenshots` without pushing to
 * Android's `ClipboardManager`, and imports them directly into KamKeyboard's 80-item FIFO clipboard.
 */
object ScreenshotClipboardWatcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val importedMediaIds: MutableSet<Long> =
        Collections.synchronizedSet(object : LinkedHashSet<Long>() {
            override fun add(element: Long): Boolean {
                val added = super.add(element)
                if (size > 100) {
                    val it = iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
                return added
            }
        })

    @Volatile
    private var observerRegistered = false
    @Volatile
    private var baselineEpochSec: Long = System.currentTimeMillis() / 1000L - 15L
    @Volatile
    private var pendingScanJob: Job? = null

    fun hasMediaReadPermission(context: Context): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            }
            else -> {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext
        if (observerRegistered) return
        if (!hasMediaReadPermission(appCtx)) return

        synchronized(this) {
            if (observerRegistered) return
            baselineEpochSec = System.currentTimeMillis() / 1000L - 20L
            runCatching {
                val observer = object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        scheduleDebouncedScan(appCtx, delayMs = 450L)
                    }

                    override fun onChange(selfChange: Boolean, uri: Uri?) {
                        scheduleDebouncedScan(appCtx, delayMs = 450L)
                    }
                }
                appCtx.contentResolver.registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    true,
                    observer
                )
                observerRegistered = true
            }
        }
    }

    private fun scheduleDebouncedScan(context: Context, delayMs: Long) {
        pendingScanJob?.cancel()
        pendingScanJob = scope.launch {
            delay(delayMs)
            val imported = scanInternal(context, minEpochSec = baselineEpochSec)
            if (!imported) {
                // Retry once 750ms later in case HyperOS/OneUI had IS_PENDING=1 while flushing screenshot
                delay(750L)
                scanInternal(context, minEpochSec = baselineEpochSec)
            }
        }
    }

    fun scanRecentScreenshots(context: Context, lookbackSec: Long = 120L) {
        val appCtx = context.applicationContext
        if (!hasMediaReadPermission(appCtx)) return
        init(appCtx)
        val cutoff = (System.currentTimeMillis() / 1000L - lookbackSec).coerceAtMost(baselineEpochSec.coerceAtLeast(0L))
        val effectiveMin = maxOf(System.currentTimeMillis() / 1000L - lookbackSec, cutoff)
        scope.launch {
            scanInternal(appCtx, minEpochSec = effectiveMin)
        }
    }

    private suspend fun scanInternal(context: Context, minEpochSec: Long): Boolean = withContext(Dispatchers.IO) {
        if (!hasMediaReadPermission(context)) return@withContext false
        val prefs = context.prefs()
        if (!prefs.getBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, Defaults.PREF_ENABLE_CLIPBOARD_HISTORY)) {
            return@withContext false
        }
        // Respect user-enabled Incognito mode from keyboard menu
        if (prefs.getBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, Defaults.PREF_ALWAYS_INCOGNITO_MODE)) {
            return@withContext false
        }

        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_MODIFIED
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.IS_PENDING)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        var importedAny = false

        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Images.Media.DATE_ADDED} >= ? OR ${MediaStore.Images.Media.DATE_MODIFIED} >= ?",
                arrayOf(minEpochSec.toString(), minEpochSec.toString()),
                "${MediaStore.Images.Media._ID} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val addedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                }
                val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                } else -1

                var inspected = 0
                while (cursor.moveToNext() && inspected < 6) {
                    inspected++
                    if (pendingCol >= 0 && cursor.getInt(pendingCol) != 0) {
                        continue // Still being written by system screenshot service
                    }

                    val mediaId = cursor.getLong(idCol)
                    if (importedMediaIds.contains(mediaId)) continue

                    val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    val relPath = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty().ifBlank { "image/png" } else "image/png"
                    if (!mime.startsWith("image/", ignoreCase = true)) continue

                    if (!looksLikeScreenshot(displayName, relPath)) continue

                    val epochSec = maxOf(
                        if (addedCol >= 0) cursor.getLong(addedCol) else 0L,
                        if (modCol >= 0) cursor.getLong(modCol) else 0L
                    )
                    if (epochSec < minEpochSec) continue

                    val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaId)
                    val tsMs = if (epochSec > 1_000_000_000_000L) epochSec else (epochSec * 1000L).coerceAtLeast(System.currentTimeMillis() - 120_000L)
                    val desc = ClipDescription("Screenshot", arrayOf(mime))

                    withContext(Dispatchers.Main) {
                        val entry = ClipboardDao.getInstance(context)?.addClipUri(
                            timestamp = tsMs,
                            pinned = false,
                            uri = contentUri,
                            description = desc,
                            context = context
                        )
                        if (entry != null) {
                            importedMediaIds.add(mediaId)
                            baselineEpochSec = maxOf(baselineEpochSec, epochSec)
                            importedAny = true
                        }
                    }
                }
            }
        }
        return@withContext importedAny
    }

    private fun looksLikeScreenshot(displayName: String, path: String): Boolean {
        val combined = "$path/$displayName".lowercase()
        return combined.contains("screenshot") ||
            combined.contains("screen_shot") ||
            combined.contains("screenshots") ||
            combined.contains("اسکرین") ||
            combined.contains("ekran") // Turkish screenshot naming
    }
}
