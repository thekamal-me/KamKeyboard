package com.kam.keyboard.ext.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kam.keyboard.ext.sync.KamSyncConfig
import com.kam.keyboard.ext.sync.LanNetworkBinder
import com.kam.keyboard.ext.sync.UdpDiscoveryClient
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Serializable
data class RemoteVersionInfo(
    val versionCode: Int = 0,
    val versionName: String = "",
    val apkUrl: String = "",
    val apkFile: String = "",
    val releaseNotes: String = ""
)

data class UpdateCheckResult(
    val hasUpdate: Boolean,
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val remoteVersionName: String = "",
    val remoteVersionCode: Int = 0,
    val source: String = "",
    val isLanSource: Boolean = false,
    val apkUrl: String = "",
    val releaseNotes: String = "",
    val errorMessage: String? = null
)

/**
 * Dual Update System (`ext.updater`):
 * 1. First checks local laptop KamSync server (`http://<laptop-ip>:8765/update/android/version.json`)
 *    with a strict 2-second timeout (works completely offline on Wi-Fi / Mobile Hotspot).
 * 2. If laptop is unreachable or does not host a newer versionCode, automatically checks
 *    GitHub Releases (`BuildConfig.GITHUB_REPO`).
 * 3. Downloads signed APK and triggers Android's official in-place installer
 *    (`UpdateFileProvider` + `REQUEST_INSTALL_PACKAGES`) so app data & permissions stay intact.
 */
object DualUpdateManager {
    private val json = Json { ignoreUnknownKeys = true }

    // Strict 2-second budget for local LAN laptop check
    private val lanHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(1800, TimeUnit.MILLISECONDS)
        .callTimeout(2000, TimeUnit.MILLISECONDS)
        .build()

    // HTTPS client for GitHub Releases check & APK downloads
    private val cloudHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun checkForUpdate(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext

        // Step 1: Check local laptop LAN / Hotspot server (bypasses proxy & VPN)
        val lanResult = withTimeoutOrNull(2600L) {
            checkLaptopLanInternal(appCtx)
        }
        if (lanResult != null && lanResult.hasUpdate) {
            return@withContext lanResult
        }

        // Step 2: Fallback to GitHub Releases if laptop was unreachable or had no newer build
        return@withContext checkGitHubReleasesInternal()
    }

    private suspend fun checkLaptopLanInternal(context: Context): UpdateCheckResult? {
        var ip = KamSyncConfig.getIp(context)
        var port = KamSyncConfig.getPort(context)

        if (ip.isBlank() || !KamSyncConfig.isPrivateLanIp(ip)) {
            val discovered = UdpDiscoveryClient.discoverLaptop(context, timeoutMs = 1500) ?: return null
            ip = discovered.ip
            port = discovered.port
        }
        if (!KamSyncConfig.isPrivateLanIp(ip)) return null

        val fetched = fetchLanVersionJson(context, ip, port)
            ?: run {
                // Stored IP may have changed on Hotspot; run dual UDP+TCP discovery
                val rediscovered = UdpDiscoveryClient.discoverLaptop(context, timeoutMs = 1500) ?: return null
                ip = rediscovered.ip
                port = rediscovered.port
                if (!KamSyncConfig.isPrivateLanIp(ip)) return null
                fetchLanVersionJson(context, ip, port)
            }
            ?: return null

        val hasNewer = fetched.versionCode > BuildConfig.VERSION_CODE
        val resolvedApkUrl = when {
            fetched.apkUrl.startsWith("http://") || fetched.apkUrl.startsWith("https://") -> fetched.apkUrl
            else -> "http://$ip:$port/update/android/KamKeyboard.apk"
        }

        return UpdateCheckResult(
            hasUpdate = hasNewer,
            remoteVersionName = fetched.versionName.ifBlank { "${fetched.versionCode}" },
            remoteVersionCode = fetched.versionCode,
            source = "KamSync LAN ($ip:$port)",
            isLanSource = true,
            apkUrl = if (hasNewer) resolvedApkUrl else "",
            releaseNotes = fetched.releaseNotes
        )
    }

    private fun fetchLanVersionJson(context: Context, ip: String, port: Int): RemoteVersionInfo? {
        val url = "http://$ip:$port/update/android/version.json"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        val token = KamSyncConfig.getToken(context)
        if (token.isNotBlank()) {
            reqBuilder.header("X-Auth-Token", token)
        }
        val req = reqBuilder.build()

        val primary = runCatching {
            val client = LanNetworkBinder.buildLanHttpClient(
                context = context,
                connectTimeoutMs = 1300L,
                readTimeoutMs = 1600L
            )
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else resp.body?.string()?.takeIf { it.isNotBlank() }?.let { parseVersionJson(it.trimStart('\uFEFF')) }
            }
        }.getOrNull()
        if (primary != null) return primary

        return runCatching {
            val fallback = LanNetworkBinder.buildPlainOsHttpClient(
                connectTimeoutMs = 1300L,
                readTimeoutMs = 1600L
            )
            fallback.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else resp.body?.string()?.takeIf { it.isNotBlank() }?.let { parseVersionJson(it.trimStart('\uFEFF')) }
            }
        }.getOrNull()
    }

    private fun checkGitHubReleasesInternal(): UpdateCheckResult {
        val repo = BuildConfig.GITHUB_REPO.trim()
        if (repo.isBlank() || !repo.contains("/")) {
            return UpdateCheckResult(
                hasUpdate = false,
                errorMessage = "GitHub repository is not configured"
            )
        }

        return runCatching {
            val latestUrl = "https://api.github.com/repos/$repo/releases/latest"
            val req = Request.Builder()
                .url(latestUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KamKeyboard-Updater/${BuildConfig.VERSION_NAME}")
                .build()

            cloudHttpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    // Repository has no published releases yet
                    return UpdateCheckResult(
                        hasUpdate = false,
                        remoteVersionName = BuildConfig.VERSION_NAME,
                        remoteVersionCode = BuildConfig.VERSION_CODE,
                        source = "GitHub Releases"
                    )
                }
                if (!resp.isSuccessful) {
                    return UpdateCheckResult(
                        hasUpdate = false,
                        errorMessage = "GitHub HTTP ${resp.code}"
                    )
                }

                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val tagName = root["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val releaseBody = root["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val assets = root["assets"]?.jsonArray.orEmpty()

                var apkAssetUrl = ""
                var versionJsonAssetUrl = ""

                for (assetEl in assets) {
                    val assetObj = runCatching { assetEl.jsonObject }.getOrNull() ?: continue
                    val name = assetObj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val dlUrl = assetObj["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (dlUrl.isBlank()) continue
                    if (name.equals("version.json", ignoreCase = true)) {
                        versionJsonAssetUrl = dlUrl
                    } else if (name.endsWith(".apk", ignoreCase = true)) {
                        // Prefer KamKeyboard.apk if multiple APKs exist
                        if (apkAssetUrl.isBlank() || name.equals("KamKeyboard.apk", ignoreCase = true)) {
                            apkAssetUrl = dlUrl
                        }
                    }
                }

                var remoteCode = 0
                var remoteName = tagName.removePrefix("v").removePrefix("V")

                if (versionJsonAssetUrl.isNotBlank()) {
                    val vReq = Request.Builder()
                        .url(versionJsonAssetUrl)
                        .header("User-Agent", "KamKeyboard-Updater/${BuildConfig.VERSION_NAME}")
                        .build()
                    runCatching {
                        cloudHttpClient.newCall(vReq).execute().use { vResp ->
                            if (vResp.isSuccessful) {
                                val parsed = parseVersionJson(vResp.body?.string().orEmpty())
                                if (parsed != null && parsed.versionCode > 0) {
                                    remoteCode = parsed.versionCode
                                    if (parsed.versionName.isNotBlank()) {
                                        remoteName = parsed.versionName
                                    }
                                    if (apkAssetUrl.isBlank() && parsed.apkUrl.startsWith("https://")) {
                                        apkAssetUrl = parsed.apkUrl
                                    }
                                }
                            }
                        }
                    }
                }

                if (remoteCode <= 0 && remoteName.isNotBlank()) {
                    remoteCode = deriveVersionCodeFromSemVer(remoteName)
                }

                val hasUpdate = remoteCode > BuildConfig.VERSION_CODE && apkAssetUrl.isNotBlank()
                UpdateCheckResult(
                    hasUpdate = hasUpdate,
                    remoteVersionName = remoteName.ifBlank { BuildConfig.VERSION_NAME },
                    remoteVersionCode = remoteCode,
                    source = "GitHub Releases",
                    isLanSource = false,
                    apkUrl = if (hasUpdate) apkAssetUrl else "",
                    releaseNotes = releaseBody
                )
            }
        }.getOrElse { err ->
            UpdateCheckResult(
                hasUpdate = false,
                errorMessage = err.message ?: "Network unavailable"
            )
        }
    }

    private fun parseVersionJson(raw: String): RemoteVersionInfo? {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val code = obj["versionCode"]?.jsonPrimitive?.intOrNull ?: return null
        val name = obj["versionName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val apkUrl = obj["apkUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val apkFile = obj["apkFile"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val notes = obj["releaseNotes"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return RemoteVersionInfo(
            versionCode = code,
            versionName = name,
            apkUrl = apkUrl,
            apkFile = apkFile,
            releaseNotes = notes
        )
    }

    private fun deriveVersionCodeFromSemVer(semVer: String): Int {
        val clean = semVer.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        val parts = clean.split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return 0
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
        return major * 10000 + minor * 100 + patch
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        isLanSource: Boolean,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val targetApk = File(updatesDir, "KamKeyboard-update.apk")
            val tempApk = File(updatesDir, "KamKeyboard-update.apk.part")
            if (tempApk.exists()) tempApk.delete()

            val reqBuilder = Request.Builder()
                .url(apkUrl)
                .header("User-Agent", "KamKeyboard-Updater/${BuildConfig.VERSION_NAME}")

            if (isLanSource) {
                val token = KamSyncConfig.getToken(context)
                if (token.isNotBlank()) {
                    reqBuilder.header("X-Auth-Token", token)
                }
            }

            val dlClient = if (isLanSource) {
                LanNetworkBinder.buildLanHttpClient(
                    context = context,
                    connectTimeoutMs = 4000L,
                    readTimeoutMs = 30000L
                )
            } else {
                cloudHttpClient
            }

            dlClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IllegalStateException("Empty APK response")
                val totalBytes = body.contentLength()
                var downloadedBytes = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(tempApk).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0) {
                                val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (tempApk.length() < 100_000L) {
                tempApk.delete()
                throw IllegalStateException("Downloaded file is incomplete or invalid")
            }

            // Verify APK/ZIP header ('P', 'K')
            val header = ByteArray(2)
            tempApk.inputStream().use { it.read(header) }
            if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                tempApk.delete()
                throw IllegalStateException("Downloaded file is not a valid Android APK package")
            }

            if (targetApk.exists()) targetApk.delete()
            if (!tempApk.renameTo(targetApk)) {
                tempApk.copyTo(targetApk, overwrite = true)
                tempApk.delete()
            }
            onProgress(100)
            targetApk
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallUnknownAppsSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * Launches Android's official in-place APK installer via `UpdateFileProvider`.
     * Returns `true` if the system package installer was opened, or `false` if the user
     * was redirected to grant `REQUEST_INSTALL_PACKAGES` first.
     */
    fun launchPackageInstaller(context: Context, apkFile: File): Boolean {
        if (!canInstallPackages(context)) {
            openInstallUnknownAppsSettings(context)
            return false
        }
        val authority = context.getString(R.string.update_provider_authority)
        val apkUri = FileProvider.getUriForFile(context, authority, apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }
}
