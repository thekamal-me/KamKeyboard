package com.kam.keyboard.ext.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kam.keyboard.ext.updater.DualUpdateManager
import com.kam.keyboard.ext.updater.UpdateCheckResult
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun KamUpdateDialog(
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var checking by remember { mutableStateOf(true) }
    var checkResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var actionHint by remember { mutableStateOf<String?>(null) }
    var checkTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(checkTrigger) {
        checking = true
        actionHint = null
        checkResult = DualUpdateManager.checkForUpdate(ctx)
        checking = false
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = {
            Text(
                text = stringResource(R.string.kam_update_title),
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Installed version: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when {
                    checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Text(
                                text = "Checking Laptop LAN (2s), then GitHub Releases…",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    downloading -> {
                        Text(
                            text = "Downloading signed update package ($downloadProgress%)…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        LinearProgressIndicator(
                            progress = { (downloadProgress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    downloadedApk != null -> {
                        Text(
                            text = "Update APK verified and ready to install in-place (all settings, clipboard & permissions will be preserved).",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }

                    checkResult != null -> {
                        val res = checkResult!!
                        if (res.hasUpdate) {
                            Text(
                                text = "New version available: v${res.remoteVersionName} (build ${res.remoteVersionCode})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Source: ${res.source}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (res.releaseNotes.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = res.releaseNotes.take(280),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (res.errorMessage != null) {
                            Text(
                                text = "Could not check updates: ${res.errorMessage}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Text(
                                text = "Kam Keyboard is up to date ✓",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                actionHint?.let { hint ->
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        },
        confirmButton = {
            val res = checkResult
            when {
                checking || downloading -> {}

                downloadedApk != null -> {
                    Button(
                        onClick = {
                            val opened = DualUpdateManager.launchPackageInstaller(ctx, downloadedApk!!)
                            if (!opened) {
                                actionHint = "Grant 'Install unknown apps' permission, then tap Install Update again."
                            } else {
                                onDismiss()
                            }
                        }
                    ) {
                        Text("Install Update")
                    }
                }

                res != null && res.hasUpdate -> {
                    Button(
                        onClick = {
                            downloading = true
                            downloadProgress = 0
                            actionHint = null
                            scope.launch {
                                val dl = DualUpdateManager.downloadApk(
                                    context = ctx,
                                    apkUrl = res.apkUrl,
                                    isLanSource = res.isLanSource,
                                    isBridgeSource = res.isBridgeSource,
                                    onProgress = { pct -> downloadProgress = pct }
                                )
                                downloading = false
                                dl.onSuccess { file ->
                                    val sigCheck = DualUpdateManager.verifySignatureCompatibility(ctx, file)
                                    if (!sigCheck.compatible) {
                                        downloadedApk = null
                                        actionHint = "مغایرت کلید امضای فایل دانلودشده (${sigCheck.apkShortHash}) با نسخه فعلی نصب‌شده (${sigCheck.installedShortHash}). برای رفع دائمی: هنگام باز بودن KamSync لپ‌تاپ آپدیت کنید یا کلید امضا را در GitHub Secrets ثبت کنید."
                                        return@onSuccess
                                    }
                                    downloadedApk = file
                                    val opened = DualUpdateManager.launchPackageInstaller(ctx, file)
                                    if (!opened) {
                                        actionHint = "Allow 'Install unknown apps' for Kam Keyboard, then tap Install Update."
                                    }
                                }.onFailure { err ->
                                    actionHint = "Download failed: ${err.message}"
                                }
                            }
                        }
                    ) {
                        Text("Download & Update")
                    }
                }

                else -> {
                    TextButton(onClick = { checkTrigger++ }) {
                        Text("Re-check")
                    }
                }
            }
        },
        dismissButton = {
            if (!downloading) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.dialog_close))
                }
            }
        }
    )
}
