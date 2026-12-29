package com.kam.keyboard.ext.clipboard

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Lightweight transparent Activity launched from the IME Clipboard banner to grant
 * MediaStore screenshot read permission on Android 13–17+ (HyperOS / One UI / Pixel).
 */
class ScreenshotPermissionActivity : ComponentActivity() {

    @SuppressLint("InvalidFragmentVersionForActivityResult")
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.any { it } || ScreenshotClipboardWatcher.hasMediaReadPermission(applicationContext)
        if (granted) {
            ScreenshotClipboardWatcher.init(applicationContext)
            ScreenshotClipboardWatcher.scanRecentScreenshots(applicationContext, lookbackSec = 300L)
            Toast.makeText(
                applicationContext,
                "دریافت خودکار اسکرین‌شات در کلیپ‌بورد فعال شد ✓",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(
                applicationContext,
                "بدون مجوز تصاویر، اسکرین‌شات‌های سیستم قابل خواندن نیستند",
                Toast.LENGTH_SHORT
            ).show()
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ScreenshotClipboardWatcher.hasMediaReadPermission(this)) {
            ScreenshotClipboardWatcher.init(applicationContext)
            ScreenshotClipboardWatcher.scanRecentScreenshots(applicationContext, lookbackSec = 300L)
            finish()
            return
        }

        val perms = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES
            )
            else -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
        permissionLauncher.launch(perms)
    }
}
