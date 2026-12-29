package com.kam.keyboard.ext.settings

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import com.kam.keyboard.ext.security.KamOpSecGuard
import com.kam.keyboard.ext.sync.KamSyncConfig
import com.kam.keyboard.ext.sync.KamSyncManager
import com.kam.keyboard.ext.sync.LanNetworkBinder
import com.kam.keyboard.ext.sync.QrScannerActivity
import com.kam.keyboard.ext.sync.UdpDiscoveryClient
import helium314.keyboard.latin.R
import helium314.keyboard.settings.SearchSettingsScreen
import kotlinx.coroutines.launch

@Composable
fun KamSyncSettingsScreen(
    onClickBack: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isWsConnected by KamSyncManager.connectionState.collectAsState()
    val liveDetail by KamSyncManager.statusDetail.collectAsState()

    var refreshTick by remember { mutableIntStateOf(0) }
    val isPaired = remember(refreshTick) { KamSyncConfig.isPaired(ctx) }
    val laptopName = remember(refreshTick) { KamSyncConfig.getDeviceName(ctx) }
    val laptopIp = remember(refreshTick) { KamSyncConfig.getIp(ctx) }
    val laptopPort = remember(refreshTick) { KamSyncConfig.getPort(ctx) }

    var discovering by remember { mutableStateOf(false) }
    var testingConn by remember { mutableStateOf(false) }
    var showManualConnect by remember { mutableStateOf(false) }
    var manualIp by remember(refreshTick) { mutableStateOf(KamSyncConfig.getIp(ctx)) }
    var manualPort by remember(refreshTick) { mutableStateOf(KamSyncConfig.getPort(ctx).toString()) }
    var manualToken by remember(refreshTick) { mutableStateOf(KamSyncConfig.getToken(ctx)) }

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var opSecEnabled by remember { mutableStateOf(KamOpSecGuard.isEnabled(ctx)) }
    var autoSyncEnabled by remember { mutableStateOf(KamSyncConfig.isAutoSyncEnabled(ctx)) }
    val vpnActive = remember(refreshTick) { LanNetworkBinder.isVpnActive(ctx) }
    var webhookInput by remember { mutableStateOf(KamSyncConfig.getWebhookUrl(ctx)) }

    LaunchedEffect(Unit) {
        if (KamSyncConfig.isPaired(ctx)) {
            KamSyncManager.connectIfPaired(ctx)
        }
    }

    val qrLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        refreshTick++
        if (KamSyncConfig.isPaired(ctx)) {
            scope.launch {
                val (_, msg) = KamSyncManager.testConnectionAndSync(ctx)
                refreshTick++
                statusMessage = msg
            }
        }
    }

    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.kam_sync_settings_title),
        settings = emptyList()
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Laptop Pairing & Offline LAN / Hotspot Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "KamSync Desktop (LAN / Hotspot)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    isWsConnected -> "● Connected"
                                    isPaired -> "● Paired (Standby)"
                                    else -> "○ Not Paired"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    isWsConnected -> MaterialTheme.colorScheme.primary
                                    isPaired -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }

                        if (isPaired) {
                            Text(
                                text = "Device: $laptopName  •  Address: ${laptopIp.ifBlank { "Auto" }}:$laptopPort",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.kam_sync_settings_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val effectiveStatus = statusMessage ?: liveDetail.takeIf { it.isNotBlank() }
                        effectiveStatus?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (vpnActive && !isWsConnected) {
                            Text(
                                text = "نکته: VPN روی گوشی روشن است. اگر از هات‌اسپات موبایل استفاده می‌کنید، گزینه Bypass LAN (عبور شبکه محلی) را در برنامه VPN فعال کنید.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = "Auto-Sync Clipboard & Screenshots",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "همگام‌سازی خودکار متن و اسکرین‌شات با KamSync لپ‌تاپ",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = autoSyncEnabled,
                                onCheckedChange = { enabled ->
                                    autoSyncEnabled = enabled
                                    KamSyncConfig.setAutoSyncEnabled(ctx, enabled)
                                }
                            )
                        }

                        Button(
                            onClick = {
                                qrLauncher.launch(Intent(ctx, QrScannerActivity::class.java))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.kam_sync_scan_qr))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (discovering) return@OutlinedButton
                                    discovering = true
                                    statusMessage = "Scanning Wi-Fi & Hotspot (UDP 8766 + TCP 8765)…"
                                    scope.launch {
                                        val found = UdpDiscoveryClient.discoverLaptop(ctx, timeoutMs = 1700)
                                        discovering = false
                                        refreshTick++
                                        if (found != null) {
                                            manualIp = found.ip
                                            manualPort = found.port.toString()
                                            statusMessage = "Found ${found.deviceName} at ${found.ip}:${found.port}"
                                            if (KamSyncConfig.isPaired(ctx)) {
                                                val (_, connMsg) = KamSyncManager.testConnectionAndSync(ctx)
                                                statusMessage = connMsg
                                                refreshTick++
                                            } else {
                                                showManualConnect = true
                                                statusMessage = "Found ${found.deviceName} (${found.ip}) — scan QR or paste Auth Token below."
                                            }
                                        } else {
                                            statusMessage = "No KamSync laptop found on current Wi-Fi / Hotspot."
                                        }
                                    }
                                },
                                enabled = !discovering,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.kam_sync_discover_btn))
                            }

                            OutlinedButton(
                                onClick = { showManualConnect = !showManualConnect }
                            ) {
                                Text(if (showManualConnect) "Hide Manual" else "Manual IP")
                            }
                        }

                        if (showManualConnect) {
                            OutlinedTextField(
                                value = manualIp,
                                onValueChange = { manualIp = it },
                                label = { Text("Laptop LAN / Hotspot IP") },
                                placeholder = { Text("e.g. 10.80.73.247 or 192.168.1.50") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = manualPort,
                                    onValueChange = { manualPort = it },
                                    label = { Text("Port") },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.35f)
                                )
                                OutlinedTextField(
                                    value = manualToken,
                                    onValueChange = { manualToken = it },
                                    label = { Text("KamSync Auth Token") },
                                    placeholder = { Text("Paste token from KamSync PC") },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.65f)
                                )
                            }
                            Button(
                                onClick = {
                                    val portNum = manualPort.trim().toIntOrNull() ?: 8765
                                    val saved = KamSyncConfig.saveManualPairing(
                                        context = ctx,
                                        ip = manualIp,
                                        port = portNum,
                                        token = manualToken
                                    )
                                    if (!saved) {
                                        Toast.makeText(
                                            ctx,
                                            "Enter a valid local IP (10.x / 192.168.x / 172.16-31.x) and Auth Token",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@Button
                                    }
                                    refreshTick++
                                    testingConn = true
                                    statusMessage = "Connecting to ${manualIp.trim()}:$portNum…"
                                    scope.launch {
                                        val (ok, msg) = KamSyncManager.testConnectionAndSync(ctx)
                                        testingConn = false
                                        statusMessage = msg
                                        refreshTick++
                                        if (ok) showManualConnect = false
                                    }
                                },
                                enabled = !testingConn,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save & Connect Now")
                            }
                        }

                        if (isPaired) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (testingConn) return@OutlinedButton
                                        testingConn = true
                                        statusMessage = "Reconnecting & syncing Vault…"
                                        scope.launch {
                                            val (_, msg) = KamSyncManager.testConnectionAndSync(ctx)
                                            KamSyncManager.syncVaultNow(ctx)
                                            testingConn = false
                                            statusMessage = msg
                                            refreshTick++
                                        }
                                    },
                                    enabled = !testingConn,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Reconnect & Sync")
                                }
                                TextButton(
                                    onClick = {
                                        KamSyncManager.disconnect()
                                        KamSyncConfig.unpair(ctx)
                                        statusMessage = "Unpaired laptop device"
                                        refreshTick++
                                    }
                                ) {
                                    Text("Unpair", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }

                // 2. OpSec Zero-Leak Guard Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.kam_sync_opsec_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.kam_sync_opsec_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = opSecEnabled,
                            onCheckedChange = { enabled ->
                                opSecEnabled = enabled
                                KamOpSecGuard.setEnabled(ctx, enabled)
                            }
                        )
                    }
                }

                // 3. Custom Webhook Card (Empty by default)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.kam_webhook_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Optional HTTP/HTTPS endpoint for one-tap clipboard forwarding (long-press any clipboard card).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = webhookInput,
                            onValueChange = { webhookInput = it },
                            label = { Text("Webhook URL (optional)") },
                            placeholder = { Text("https://example.com/webhook") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val trimmed = webhookInput.trim()
                                    if (trimmed.isNotEmpty() &&
                                        !trimmed.startsWith("https://") &&
                                        !trimmed.startsWith("http://")
                                    ) {
                                        Toast.makeText(ctx, "URL must start with https:// or http://", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    KamSyncConfig.setWebhookUrl(ctx, trimmed)
                                    Toast.makeText(ctx, "Webhook URL saved", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save Webhook")
                            }
                            if (webhookInput.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        webhookInput = ""
                                        KamSyncConfig.setWebhookUrl(ctx, "")
                                        Toast.makeText(ctx, "Webhook cleared", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("Clear")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
