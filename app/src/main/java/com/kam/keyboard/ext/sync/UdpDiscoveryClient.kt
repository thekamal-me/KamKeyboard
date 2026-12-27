package com.kam.keyboard.ext.sync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * UDP Port 8766 Auto-Discovery Client (`KAMSYNC_DISCOVER_V1`).
 * Works completely offline across shared Wi-Fi AND mobile hotspot subnets
 * (broadcasts to both 255.255.255.255 and every active IPv4 subnet broadcast address).
 */
object UdpDiscoveryClient {
    private const val UDP_DISCOVER_PORT = 8766
    private const val DISCOVER_MAGIC = "KAMSYNC_DISCOVER_V1"
    private val json = Json { ignoreUnknownKeys = true }

    data class DiscoveredHost(
        val ip: String,
        val port: Int,
        val deviceId: String,
        val deviceName: String
    )

    suspend fun discoverLaptop(
        context: Context,
        timeoutMs: Int = 1400
    ): DiscoveredHost? = withContext(Dispatchers.IO) {
        val expectedDeviceId = KamSyncConfig.getDeviceId(context)
        val payloadBytes = DISCOVER_MAGIC.toByteArray(Charsets.UTF_8)

        var fallbackMatch: DiscoveredHost? = null
        var socket: DatagramSocket? = null

        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = timeoutMs
            }

            val targets = collectBroadcastTargets()
            for (addr in targets) {
                runCatching {
                    val pkt = DatagramPacket(payloadBytes, payloadBytes.size, addr, UDP_DISCOVER_PORT)
                    socket.send(pkt)
                }
            }

            val recvBuf = ByteArray(2048)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(150)
                socket.soTimeout = remaining
                val recvPkt = DatagramPacket(recvBuf, recvBuf.size)
                try {
                    socket.receive(recvPkt)
                } catch (_: Exception) {
                    break
                }

                val raw = String(recvPkt.data, 0, recvPkt.length, Charsets.UTF_8).trim()
                val parsed = runCatching { json.decodeFromString<UdpDiscoverResponse>(raw) }.getOrNull()
                    ?: continue
                if (!parsed.app.equals("KamSync", ignoreCase = true)) continue

                val senderIp = recvPkt.address?.hostAddress.orEmpty()
                if (senderIp.isBlank()) continue

                val host = DiscoveredHost(
                    ip = senderIp,
                    port = if (parsed.port in 1..65535) parsed.port else 8765,
                    deviceId = parsed.deviceId,
                    deviceName = parsed.deviceName.ifBlank { "KamSync-PC" }
                )

                if (expectedDeviceId.isBlank() || host.deviceId == expectedDeviceId) {
                    KamSyncConfig.updateDiscoveredIpAndPort(context, host.ip, host.port, host.deviceName)
                    return@withContext host
                }
                if (fallbackMatch == null) {
                    fallbackMatch = host
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { socket?.close() }
        }

        fallbackMatch?.let {
            KamSyncConfig.updateDiscoveredIpAndPort(context, it.ip, it.port, it.deviceName)
        }
        return@withContext fallbackMatch
    }

    private fun collectBroadcastTargets(): Set<InetAddress> {
        val targets = linkedSetOf<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    if (ia.address is Inet4Address && ia.broadcast != null) {
                        targets.add(ia.broadcast)
                    }
                }
            }
        }
        return targets
    }
}
