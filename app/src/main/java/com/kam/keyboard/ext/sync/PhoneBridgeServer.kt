package com.kam.keyboard.ext.sync

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

/**
 * Reverse Hotspot & LAN Full-Duplex TCP Bridge (`0.0.0.0:8767`):
 *
 * Why this solves Android 12–17 + Xiaomi HyperOS Hotspot `SocketTimeoutException` permanently:
 * When `4G+/5G` Mobile Data is active alongside Mobile Hotspot, Android Bionic's `netdClientConnect`
 * stamps `RULE_PRIORITY_IMPLICIT_NETWORK` (14000, cellular `rmnet_data0`) onto outbound Java `Socket.connect()`
 * calls ahead of `RULE_PRIORITY_LOCAL_NETWORK` (15000, Hotspot `ap0`), causing outbound TCP connections
 * from the phone to `10.80.73.247:8765` to route toward the cellular carrier and time out.
 *
 * By contrast, an INCOMING TCP connection accepted via [ServerSocket.accept] on `0.0.0.0:8767` from
 * KamSync Desktop (for which the phone's Hotspot IP is Windows's Default Gateway!) NEVER invokes
 * `netdClientConnect`: the Linux kernel clones `sk_mark` directly from incoming interface `ap0`
 * (`LOCAL_NETWORK`), establishing an instant, authenticated, full-duplex JSON stream even while
 * 4G+ Mobile Data, VPN, or Windows Inbound Firewall are active!
 */
object PhoneBridgeServer {
    const val BRIDGE_PORT = 8767
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptJob: Job? = null

    class BridgeSession(
        private val socket: Socket,
        private val writer: BufferedWriter,
        val remoteIp: String,
        val remotePort: Int,
        val deviceName: String
    ) {
        private val writeLock = Any()

        val isAlive: Boolean
            get() = !socket.isClosed && socket.isConnected

        fun sendLine(rawJson: String): Boolean {
            if (!isAlive) return false
            return runCatching {
                val singleLine = rawJson.replace("\r", "").replace("\n", "")
                synchronized(writeLock) {
                    writer.write(singleLine)
                    writer.write("\n")
                    writer.flush()
                }
                true
            }.getOrDefault(false)
        }

        fun close() {
            runCatching { socket.close() }
        }
    }

    fun ensureStarted(context: Context) {
        val appCtx = context.applicationContext
        if (acceptJob?.isActive == true && serverSocket?.isClosed == false) return
        synchronized(this) {
            if (acceptJob?.isActive == true && serverSocket?.isClosed == false) return
            runCatching { serverSocket?.close() }
            acceptJob = scope.launch {
                while (isActive) {
                    val ss = runCatching {
                        ServerSocket().apply {
                            reuseAddress = true
                            bind(InetSocketAddress("0.0.0.0", BRIDGE_PORT))
                        }
                    }.getOrNull()

                    if (ss == null) {
                        delay(3000L)
                        continue
                    }
                    serverSocket = ss

                    while (isActive && !ss.isClosed) {
                        val client = runCatching { ss.accept() }.getOrNull() ?: break
                        scope.launch {
                            handleClientSocket(appCtx, client)
                        }
                    }
                    runCatching { ss.close() }
                    delay(1500L)
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val ba = a.trim().toByteArray(Charsets.UTF_8)
        val bb = b.trim().toByteArray(Charsets.UTF_8)
        if (ba.isEmpty() || ba.size != bb.size) return false
        return MessageDigest.isEqual(ba, bb)
    }

    private fun handleClientSocket(context: Context, socket: Socket) {
        var registeredSession: BridgeSession? = null
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 4000 // 4s auth handshake timeout

            val remoteIp = (socket.inetAddress?.hostAddress).orEmpty()
            if (!KamSyncConfig.isPrivateLanIp(remoteIp)) {
                socket.close()
                return
            }

            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

            val authLine = reader.readLine() ?: run {
                socket.close()
                return
            }
            val authObj = runCatching { json.parseToJsonElement(authLine).jsonObject }.getOrNull() ?: run {
                socket.close()
                return
            }
            val msgType = authObj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val providedToken = authObj["token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val expectedToken = KamSyncConfig.getToken(context)

            if (msgType != "auth" || expectedToken.isBlank() || !constantTimeEquals(providedToken, expectedToken)) {
                val failMsg = buildJsonObject {
                    put("type", JsonPrimitive("auth_fail"))
                    put("reason", JsonPrimitive(if (expectedToken.isBlank()) "unpaired" else "token_mismatch"))
                }.toString()
                runCatching {
                    writer.write(failMsg + "\n")
                    writer.flush()
                }
                socket.close()
                return
            }

            val pcPort = authObj["port"]?.jsonPrimitive?.intOrNull ?: 8765
            val pcDeviceId = authObj["deviceId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val pcName = authObj["deviceName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "KamSync-PC" }

            val expectedDevId = KamSyncConfig.getDeviceId(context)
            if (expectedDevId.isBlank() && pcDeviceId.isNotBlank()) {
                KamSyncConfig.savePairing(
                    context,
                    QrPairingPayload(
                        ip = remoteIp,
                        ips = listOf(remoteIp),
                        port = pcPort,
                        token = expectedToken,
                        deviceId = pcDeviceId,
                        deviceName = pcName
                    )
                )
            } else {
                KamSyncConfig.updateDiscoveredIpAndPort(context, remoteIp, pcPort, pcName)
            }

            // Auth succeeded — extend read timeout to 55s (PC sends ping every 18s)
            socket.soTimeout = 55_000
            val session = BridgeSession(
                socket = socket,
                writer = writer,
                remoteIp = remoteIp,
                remotePort = pcPort,
                deviceName = pcName
            )
            val okFrame = buildJsonObject {
                put("type", JsonPrimitive("auth_ok"))
                put("app", JsonPrimitive("KamKeyboard"))
            }.toString()
            if (!session.sendLine(okFrame)) {
                socket.close()
                return
            }

            registeredSession = session
            KamSyncManager.onBridgeSessionConnected(context, session)

            while (!socket.isClosed) {
                val line = reader.readLine() ?: break
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                KamSyncManager.onBridgeMessageReceived(context, session, trimmed)
            }
        } catch (_: Exception) {
        } finally {
            registeredSession?.let { KamSyncManager.onBridgeSessionDisconnected(it) }
            runCatching { socket.close() }
        }
    }
}
