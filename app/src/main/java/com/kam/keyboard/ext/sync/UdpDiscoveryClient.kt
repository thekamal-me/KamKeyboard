package com.kam.keyboard.ext.sync

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Dual-Mode Offline Laptop Discovery for Wi-Fi & Mobile Hotspot:
 * 1. Per-interface bound UDP Port 8766 Broadcast (`KAMSYNC_DISCOVER_V1`) — works even when 4G+ or VPN is active.
 * 2. Fast parallel TCP Port 8765 `/api/ping` `/24` subnet sweep — works even when Windows Firewall
 *    or Hotspot AP multicast filtering blocks UDP 8766 packets!
 */
object UdpDiscoveryClient {
    private const val UDP_DISCOVER_PORT = 8766
    private const val DEFAULT_TCP_PORT = 8765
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
        timeoutMs: Int = 1600
    ): DiscoveredHost? = withContext(Dispatchers.IO) {
        val expectedDeviceId = KamSyncConfig.getDeviceId(context)
        val udpTimeout = (timeoutMs * 0.55).toInt().coerceIn(550, 1100)

        // Stage 1: Interface-bound UDP 8766 broadcast discovery
        val udpFound = discoverViaUdp(context, expectedDeviceId, udpTimeout)
        if (udpFound != null) {
            KamSyncConfig.updateDiscoveredIpAndPort(context, udpFound.ip, udpFound.port, udpFound.deviceName)
            return@withContext udpFound
        }

        // Stage 2: Fast parallel TCP 8765 (/api/ping) subnet sweep across active Wi-Fi / Hotspot /24s
        val tcpFound = discoverViaTcpSubnetSweep(context, expectedDeviceId)
        if (tcpFound != null) {
            KamSyncConfig.updateDiscoveredIpAndPort(context, tcpFound.ip, tcpFound.port, tcpFound.deviceName)
            return@withContext tcpFound
        }

        return@withContext null
    }

    private fun discoverViaUdp(
        context: Context,
        expectedDeviceId: String,
        timeoutMs: Int
    ): DiscoveredHost? {
        val payloadBytes = DISCOVER_MAGIC.toByteArray(Charsets.UTF_8)
        val lanIfaces = LanNetworkBinder.getActiveLanInterfaces(context)
        val sockets = mutableListOf<DatagramSocket>()
        var fallbackMatch: DiscoveredHost? = null

        try {
            // 1. Bind a dedicated UDP socket per local Wi-Fi / Hotspot interface so packets exit `ap0`/`wlan0` directly
            for (info in lanIfaces) {
                runCatching {
                    val s = DatagramSocket(InetSocketAddress(info.address, 0)).apply {
                        broadcast = true
                        soTimeout = 180
                    }
                    sockets.add(s)
                    val targets = linkedSetOf<InetAddress>()
                    info.broadcast?.let { targets.add(it) }
                    val localInt = LanNetworkBinder.ipToInt(info.address.hostAddress.orEmpty())
                    if (localInt != null) {
                        val bcastIp = LanNetworkBinder.intToIp((localInt and -256) or 0xFF)
                        runCatching { targets.add(InetAddress.getByName(bcastIp)) }
                    }
                    runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
                    for (t in targets) {
                        runCatching {
                            s.send(DatagramPacket(payloadBytes, payloadBytes.size, t, UDP_DISCOVER_PORT))
                        }
                    }
                }
            }

            // 2. Also send on an unbound broadcast socket as fallback
            runCatching {
                val genericSocket = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 180
                }
                sockets.add(genericSocket)
                val bcast = InetAddress.getByName("255.255.255.255")
                genericSocket.send(DatagramPacket(payloadBytes, payloadBytes.size, bcast, UDP_DISCOVER_PORT))
            }

            val recvBuf = ByteArray(2048)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline && sockets.isNotEmpty()) {
                for (sock in sockets) {
                    val remaining = (deadline - System.currentTimeMillis()).toInt()
                    if (remaining <= 0) break
                    sock.soTimeout = remaining.coerceIn(90, 220)
                    val recvPkt = DatagramPacket(recvBuf, recvBuf.size)
                    val received = try {
                        sock.receive(recvPkt)
                        true
                    } catch (_: Exception) {
                        false
                    }
                    if (!received) continue

                    val raw = String(recvPkt.data, 0, recvPkt.length, Charsets.UTF_8).trim()
                    val parsed = runCatching { json.decodeFromString<UdpDiscoverResponse>(raw) }.getOrNull()
                        ?: continue
                    if (!parsed.app.equals("KamSync", ignoreCase = true)) continue

                    val senderIp = recvPkt.address?.hostAddress.orEmpty()
                    if (senderIp.isBlank()) continue

                    val host = DiscoveredHost(
                        ip = senderIp,
                        port = if (parsed.port in 1..65535) parsed.port else DEFAULT_TCP_PORT,
                        deviceId = parsed.deviceId,
                        deviceName = parsed.deviceName.ifBlank { "KamSync-PC" }
                    )
                    if (expectedDeviceId.isBlank() || host.deviceId == expectedDeviceId) {
                        return host
                    }
                    if (fallbackMatch == null) fallbackMatch = host
                }
            }
        } catch (_: Exception) {
        } finally {
            sockets.forEach { runCatching { it.close() } }
        }
        return fallbackMatch
    }

    private suspend fun discoverViaTcpSubnetSweep(
        context: Context,
        expectedDeviceId: String
    ): DiscoveredHost? = coroutineScope {
        val port = KamSyncConfig.getPort(context).let { if (it in 1..65535) it else DEFAULT_TCP_PORT }
        val token = KamSyncConfig.getToken(context)
        val lanIfaces = LanNetworkBinder.getActiveLanInterfaces(context)

        val candidateIps = linkedSetOf<String>()
        val savedCandidates = KamSyncConfig.getCandidateIps(context).filter { KamSyncConfig.isPrivateLanIp(it) }
        // 1. Prioritize exact previously paired IPs & common Windows Mobile Hotspot gateway
        savedCandidates.forEach { candidateIps.add(it) }
        candidateIps.add("192.168.137.1") // Windows PC Mobile Hotspot default host IP

        // 2. Also read /proc/net/arp if accessible (lists Hotspot-connected laptop IP immediately)
        runCatching {
            java.io.File("/proc/net/arp").takeIf { it.canRead() }?.forEachLine { line ->
                val ip = line.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
                if (KamSyncConfig.isPrivateLanIp(ip) && ip != "127.0.0.1") {
                    candidateIps.add(ip)
                }
            }
        }

        // 3. Sweep /24 subnets of active LAN interfaces AND previously paired Hotspot subnets
        // (essential on Android 15/16+ where SELinux hides `ap0` from NetworkInterface.getNetworkInterfaces()!)
        val subnetSeeds = linkedSetOf<String>()
        for (info in lanIfaces) {
            info.address.hostAddress?.let { subnetSeeds.add(it) }
        }
        savedCandidates.take(3).forEach { subnetSeeds.add(it) }

        for (seedIp in subnetSeeds) {
            val baseInt = LanNetworkBinder.ipToInt(seedIp) ?: continue
            val prefix24 = baseInt and -256
            for (hostByte in 1..254) {
                val ip = LanNetworkBinder.intToIp(prefix24 or hostByte)
                candidateIps.add(ip)
            }
        }

        if (candidateIps.isEmpty()) return@coroutineScope null

        val probeClient = LanNetworkBinder.buildLanHttpClient(
            context = context,
            connectTimeoutMs = 420L,
            readTimeoutMs = 550L
        )
        val winner = CompletableDeferred<DiscoveredHost?>()
        var fallback: DiscoveredHost? = null
        val sem = Semaphore(56)

        val jobs = candidateIps.take(512).map { ip ->
            async(Dispatchers.IO) {
                if (winner.isCompleted) return@async
                sem.withPermit {
                    if (winner.isCompleted) return@withPermit
                    val host = probeSingleTcpHost(probeClient, ip, port, token) ?: return@withPermit
                    if (expectedDeviceId.isBlank() || host.deviceId.isBlank() || host.deviceId == expectedDeviceId) {
                        winner.complete(host)
                    } else if (fallback == null) {
                        fallback = host
                    }
                }
            }
        }

        val matched = withTimeoutOrNull(1800L) {
            val waiter = async { winner.await() }
            val allWatcher = async {
                jobs.awaitAll()
                if (!winner.isCompleted) winner.complete(fallback)
            }
            val res = waiter.await()
            allWatcher.cancel()
            res
        }
        jobs.forEach { it.cancel() }
        return@coroutineScope matched ?: fallback
    }

    fun probeSingleTcpHost(
        client: okhttp3.OkHttpClient,
        ip: String,
        port: Int,
        token: String
    ): DiscoveredHost? {
        // 1. Try /api/ping (KamSync v1.1+)
        runCatching {
            val reqBuilder = Request.Builder().url("http://$ip:$port/api/ping")
            if (token.isNotBlank()) reqBuilder.addHeader("X-Auth-Token", token)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val obj = json.parseToJsonElement(body).jsonObject
                    val appName = obj["app"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (appName.equals("KamSync", ignoreCase = true)) {
                        return DiscoveredHost(
                            ip = ip,
                            port = obj["port"]?.jsonPrimitive?.intOrNull ?: port,
                            deviceId = obj["deviceId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            deviceName = obj["deviceName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "KamSync-PC" }
                        )
                    }
                }
            }
        }

        // 2. Backwards-compatible fallback with KamSync v1.0 (`GET /api/sync` when token is paired, or `GET /`)
        if (token.isNotBlank()) {
            runCatching {
                val req = Request.Builder()
                    .url("http://$ip:$port/api/sync")
                    .addHeader("X-Auth-Token", token)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val obj = json.parseToJsonElement(body).jsonObject
                        if (obj["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                            return DiscoveredHost(
                                ip = ip,
                                port = port,
                                deviceId = "",
                                deviceName = obj["deviceName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "KamSync-PC" }
                            )
                        }
                    }
                }
            }
        }
        return null
    }
}
