package com.kam.keyboard.ext.security

import android.content.Context

/**
 * OpSec Zero-Leak Guard:
 * Lightweight regex filter (enabled by default) preventing sensitive API keys,
 * private keys, and bearer/JWT tokens from being saved in clipboard history or
 * synced over the network.
 */
object KamOpSecGuard {
    private const val PREF_OPSEC_ENABLED = "kam_opsec_guard_enabled"
    private const val MAX_SCAN_LEN = 80_000

    private val SECRET_PATTERNS = listOf(
        "Private Key" to Regex("-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----"),
        "API Secret Key (sk-)" to Regex("\\bsk-(?:proj-|ant-|live-|test-|svcacct-)?[A-Za-z0-9_-]{20,}\\b"),
        "Google API Key (AIza)" to Regex("\\bAIza[0-9A-Za-z_-]{35}\\b"),
        "GitHub Token" to Regex("\\b(?:gh[pousr]_[A-Za-z0-9]{25,}|github_pat_[A-Za-z0-9_]{30,})\\b"),
        "Bearer Token" to Regex("\\bBearer\\s+[A-Za-z0-9\\-._~+/]{20,}=*", RegexOption.IGNORE_CASE),
        "JWT Token" to Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b"),
        "AWS Access Key" to Regex("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"),
        "Service Token" to Regex("\\b(?:xox[baprs]-[A-Za-z0-9-]{15,}|glpat-[A-Za-z0-9_-]{20,}|hf_[A-Za-z0-9]{25,})\\b")
    )

    fun isEnabled(context: Context): Boolean =
        SecureKeyStorePrefs.getBoolean(context, PREF_OPSEC_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        SecureKeyStorePrefs.putBoolean(context, PREF_OPSEC_ENABLED, enabled)
    }

    fun inspect(context: Context, text: CharSequence?): Pair<Boolean, String?> {
        if (text.isNullOrBlank()) return false to null
        if (!isEnabled(context)) return false to null
        val sample = if (text.length > MAX_SCAN_LEN) text.subSequence(0, MAX_SCAN_LEN).toString() else text.toString()
        for ((name, regex) in SECRET_PATTERNS) {
            if (regex.containsMatchIn(sample)) {
                return true to name
            }
        }
        return false to null
    }

    @JvmStatic
    fun shouldBlock(context: Context, text: CharSequence?): Boolean = inspect(context, text).first
}
