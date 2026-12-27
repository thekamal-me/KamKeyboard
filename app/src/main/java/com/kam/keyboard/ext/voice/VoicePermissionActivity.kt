package com.kam.keyboard.ext.voice

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * Translucent zero-UI trampoline Activity to request RECORD_AUDIO permission
 * when triggered from inside LatinIME (InputMethodService), returning focus immediately
 * to the open keyboard and Inline Voice Bar.
 */
class VoicePermissionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (hasRecordPermission(this)) {
            onResultCallback?.invoke(true)
            onResultCallback = null
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
        } else {
            onResultCallback?.invoke(true)
            onResultCallback = null
            finish()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_RECORD_AUDIO) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            onResultCallback?.invoke(granted)
            onResultCallback = null
        }
        finish()
    }

    companion object {
        private const val REQ_RECORD_AUDIO = 4101
        private var onResultCallback: ((Boolean) -> Unit)? = null

        fun hasRecordPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun request(context: Context, onResult: (Boolean) -> Unit) {
            if (hasRecordPermission(context)) {
                onResult(true)
                return
            }
            onResultCallback = onResult
            val intent = Intent(context, VoicePermissionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            runCatching { context.startActivity(intent) }.onFailure {
                onResultCallback = null
                onResult(false)
            }
        }
    }
}
