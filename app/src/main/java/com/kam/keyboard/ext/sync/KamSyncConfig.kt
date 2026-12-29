package com.kam.keyboard.ext.sync

import android.content.Context
import com.kam.keyboard.ext.security.SecureKeyStorePrefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class QrPairingPayload(
    val ip: String,
    val ips: List<String> = emptyList(),
    val port: Int = 8765,
    val token: String,
    val deviceId: String = "",
    val deviceName: String = "KamSync-PC"
)

@Serializable
data class UdpDiscoverResponse(
    val app: String = "",
    val port: Int = 8765,
    val deviceId: String = "",
    val deviceName: String = ""
)

/**
 * Encrypted storage & validation for KamSync laptop pairing and custom Webhooks.
 * Zero hardcoded IPs, tokens, or webhook URLs.
 */
object KamSyncConfig {
    private const val KEY_IP = "kam_sync_ip"
    private const val KEY_CANDIDATE_IPS = "kam_sync_candidate_ips"
    private const val KEY_PORT = "kam_sync_port"
    private const val KEY_TOKEN = "kam_sync_token_secret"
    private const val KEY_DEVICE_ID = "kam_sync_device_id"
    private const val KEY_DEVICE_NAME = "kam_sync_device_name"
    private const val KEY_WEBHOOK_URL = "kam_webhook_url_secret"
    private const val KEY_AUTO_SYNC_CLIP = "kam_sync_auto_clip_enabled"

    private val json = Json { ignoreUnknownKeys = true }

    fun isPrivateLanIp(ip: String): Boolean {
        val trimmed = ip.trim()
        if (trimmed == "127.0.0.1" || trimmed == "localhost") return true
        val parts = trimmed.split(".")
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        // Explicitly reject 169.254.x.x APIPA link-local dead interfaces
        if (nums[0] == 169 && nums[1] == 254) return false
        return when {
            nums[0] == 10 -> true
            nums[0] == 192 && nums[1] == 168 -> true
            nums[0] == 172 && nums[1] in 16..31 -> true
            nums[0] == 100 && nums[1] in 64..127 -> true // CGNAT / Carrier Hotspot
            else -> false
        }
    }

    fun parseAndSaveQrJson(context: Context, rawQr: String): QrPairingPayload? {
        val parsed = runCatching { json.decodeFromString<QrPairingPayload>(rawQr.trim()) }.getOrNull()
            ?: return null
        val allIps = (listOf(parsed.ip) + parsed.ips).map { it.trim() }.filter { isPrivateLanIp(it) }.distinct()
        if (parsed.token.isBlank() || allIps.isEmpty()) return null
        val cleanPayload = parsed.copy(ip = allIps.first(), ips = allIps)
        savePairing(context, cleanPayload)
        return cleanPayload
    }

    fun savePairing(context: Context, payload: QrPairingPayload) {
        val allIps = (listOf(payload.ip) + payload.ips).map { it.trim() }.filter { isPrivateLanIp(it) }.distinct()
        val primaryIp = allIps.firstOrNull() ?: payload.ip.trim()
        SecureKeyStorePrefs.putPlainString(context, KEY_IP, primaryIp)
        SecureKeyStorePrefs.putPlainString(context, KEY_CANDIDATE_IPS, allIps.joinToString(","))
        SecureKeyStorePrefs.putPlainString(context, KEY_PORT, payload.port.toString())
        SecureKeyStorePrefs.putSecretString(context, KEY_TOKEN, payload.token.trim())
        SecureKeyStorePrefs.putPlainString(context, KEY_DEVICE_ID, payload.deviceId.trim())
        SecureKeyStorePrefs.putPlainString(context, KEY_DEVICE_NAME, payload.deviceName.trim().ifEmpty { "KamSync-PC" })
    }

    fun saveManualPairing(
        context: Context,
        ip: String,
        port: Int,
        token: String,
        deviceName: String = "KamSync-PC"
    ): Boolean {
        val cleanIp = ip.trim()
        val cleanToken = token.trim()
        if (!isPrivateLanIp(cleanIp) || cleanToken.isBlank()) return false
        val safePort = if (port in 1..65535) port else 8765
        savePairing(
            context,
            QrPairingPayload(
                ip = cleanIp,
                ips = listOf(cleanIp),
                port = safePort,
                token = cleanToken,
                deviceId = getDeviceId(context),
                deviceName = deviceName.ifBlank { "KamSync-PC" }
            )
        )
        return true
    }

    fun updateDiscoveredIpAndPort(context: Context, newIp: String, newPort: Int, deviceName: String? = null) {
        val trimmed = newIp.trim()
        if (trimmed.isNotBlank() && isPrivateLanIp(trimmed)) {
            val merged = (listOf(trimmed) + getCandidateIps(context)).distinct().take(6)
            SecureKeyStorePrefs.putPlainString(context, KEY_IP, trimmed)
            SecureKeyStorePrefs.putPlainString(context, KEY_CANDIDATE_IPS, merged.joinToString(","))
        }
        if (newPort in 1..65535) {
            SecureKeyStorePrefs.putPlainString(context, KEY_PORT, newPort.toString())
        }
        if (!deviceName.isNullOrBlank()) {
            SecureKeyStorePrefs.putPlainString(context, KEY_DEVICE_NAME, deviceName.trim())
        }
    }

    fun unpair(context: Context) {
        SecureKeyStorePrefs.putPlainString(context, KEY_IP, "")
        SecureKeyStorePrefs.putPlainString(context, KEY_CANDIDATE_IPS, "")
        SecureKeyStorePrefs.putSecretString(context, KEY_TOKEN, "")
        SecureKeyStorePrefs.putPlainString(context, KEY_DEVICE_ID, "")
        SecureKeyStorePrefs.putPlainString(context, KEY_DEVICE_NAME, "")
    }

    fun isPaired(context: Context): Boolean = getToken(context).isNotBlank()

    fun getIp(context: Context): String = SecureKeyStorePrefs.getPlainString(context, KEY_IP, "")

    fun getCandidateIps(context: Context): List<String> {
        val primary = getIp(context)
        val extra = SecureKeyStorePrefs.getPlainString(context, KEY_CANDIDATE_IPS, "")
            .split(",")
            .map { it.trim() }
            .filter { isPrivateLanIp(it) }
        return (listOfNotNull(primary.takeIf { isPrivateLanIp(it) }) + extra).distinct()
    }

    fun getPort(context: Context): Int =
        SecureKeyStorePrefs.getPlainString(context, KEY_PORT, "8765").toIntOrNull() ?: 8765
    fun getToken(context: Context): String = SecureKeyStorePrefs.getSecretString(context, KEY_TOKEN, "")
    fun getDeviceId(context: Context): String = SecureKeyStorePrefs.getPlainString(context, KEY_DEVICE_ID, "")
    fun getDeviceName(context: Context): String =
        SecureKeyStorePrefs.getPlainString(context, KEY_DEVICE_NAME, "Laptop")

    fun getWebhookUrl(context: Context): String =
        SecureKeyStorePrefs.getSecretString(context, KEY_WEBHOOK_URL, "").trim()

    fun setWebhookUrl(context: Context, url: String) {
        SecureKeyStorePrefs.putSecretString(context, KEY_WEBHOOK_URL, url.trim())
    }

    fun isAutoSyncEnabled(context: Context): Boolean =
        SecureKeyStorePrefs.getPlainString(context, KEY_AUTO_SYNC_CLIP, "true") != "false"

    fun setAutoSyncEnabled(context: Context, enabled: Boolean) {
        SecureKeyStorePrefs.putPlainString(context, KEY_AUTO_SYNC_CLIP, if (enabled) "true" else "false")
    }
}
