package com.kam.keyboard.ext.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast

/**
 * Receives `PackageInstaller.Session` commit callbacks:
 * - Launches Android's official system Update confirmation dialog when `STATUS_PENDING_USER_ACTION` arrives
 *   (avoiding FileProvider `content://` two-hop URI revocation on Xiaomi HyperOS / Google Play Protect).
 * - Displays a clear human-readable message if the OS reports an install error.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirmIntent != null) {
                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirmIntent) }
            }
            return
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            return
        }

        val rawMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val userMsg = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> null // User tapped Cancel
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "مغایرت کلید امضا با نسخه فعلی نصب‌شده — یک‌بار نسخه جدید را مستقیم نصب کنید تا از آن پس آپدیت‌ها خودکار نصب شوند."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "فضای ذخیره‌سازی گوشی برای نصب آپدیت کافی نیست."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "بسته آپدیت با معماری دستگاه سازگار نیست ($rawMsg)."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                "فایل APK ناقص یا نامعتبر است ($rawMsg)."
            else -> if (rawMsg.isNotBlank()) "خطای نصب اندروید: $rawMsg" else "نصب آپدیت انجام نشد (کد $status)"
        }
        if (userMsg != null) {
            runCatching { Toast.makeText(context, userMsg, Toast.LENGTH_LONG).show() }
        }
    }
}
