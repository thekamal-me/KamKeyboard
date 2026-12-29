package com.kam.keyboard.ext.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Smart LAN & Mobile Hotspot Socket Router for Android 12–17+ (including Xiaomi HyperOS):
 *
 * Key Android `netd` (`RouteController.h`) Policy Routing Rule Priorities:
 *  - 10500: `RULE_PRIORITY_EXPLICIT_NETWORK` (`Network.bindSocket(socket)`)
 *  - 12000: `RULE_PRIORITY_VPN_FALLTHROUGH` (`tun0` VPN)
 *  - 16000: `RULE_PRIORITY_LOCAL_NETWORK` (`ap0` / `wlan1` Mobile Hotspot & USB Tethering!)
 *  - 22000: `RULE_PRIORITY_DEFAULT_NETWORK` (`rmnet_data0` 4G+/5G Mobile Data)
 *
 * Therefore:
 *  1. When the phone is a **Wi-Fi / Ethernet client** AND `findMatchingAndroidNetwork(context, host)`
 *     confirms that `Network`'s `LinkProperties` actually owns `host`'s IPv4 subnet, we bind via
 *     `matchingNetwork.bindSocket(socket)` (Priority 10500 -> bypasses BOTH VPN `tun0` AND 4G+).
 *  2. When the phone is **hosting Mobile Hotspot** (`ap0` = `10.80.73.1/24` -> Laptop `10.80.73.247`),
 *     `ap0` is in `LOCAL_NETWORK` (Priority 16000), NOT in `ConnectivityManager.allNetworks`.
 *     We MUST NOT bind the socket to an unrelated `TRANSPORT_WIFI` network (`wlan0`) and MUST NOT
 *     pre-bind source IP before `netdClientConnect` — leaving the socket unbound with `Proxy.NO_PROXY`
 *     (identical to Chrome) lets Android `netd` route straight through `RULE_PRIORITY_LOCAL_NETWORK`
 *     (16000), ahead of `4G+` Mobile Data (22000)!
 */
object LanNetworkBinder {

    data class LanInterfaceInfo(
        val name: String,
        val address: Inet4Address,
        val broadcast: InetAddress?,
        val prefixLength: Int
    )

    private val NON_LAN_IFACE_REGEX =
        Regex("^(tun|ppp|wg|tap|rmnet|ccmni|pdp|clat|v4-rmnet|ipsec|sit|lo|dummy|epdg).*", RegexOption.IGNORE_CASE)

    fun isVpnActive(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)
    }

    fun getActiveLanInterfaces(context: Context? = null): List<LanInterfaceInfo> {
        val byIp = LinkedHashMap<String, LanInterfaceInfo>()

        // 1. Enumerate OS NetworkInterfaces with per-interface fault isolation
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = runCatching { interfaces.nextElement() }.getOrNull() ?: continue
                val name = runCatching { iface.name.orEmpty() }.getOrDefault("")
                if (name.isNotBlank() && NON_LAN_IFACE_REGEX.matches(name)) continue
                val isLoopback = runCatching { iface.isLoopback }.getOrDefault(false)
                if (isLoopback) continue
                val isUp = runCatching { iface.isUp }.getOrDefault(true)
                if (!isUp) continue

                val addrs = runCatching { iface.interfaceAddresses }.getOrNull() ?: continue
                for (ia in addrs) {
                    val addr = ia?.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ipStr = addr.hostAddress.orEmpty()
                        if (KamSyncConfig.isPrivateLanIp(ipStr) && ipStr != "127.0.0.1") {
                            val prefix = ia.networkPrefixLength.toInt().let {
                                if (it in 8..30) it else 24
                            }
                            byIp[ipStr] = LanInterfaceInfo(
                                name = name.ifBlank { "lan" },
                                address = addr,
                                broadcast = ia.broadcast,
                                prefixLength = prefix
                            )
                        }
                    }
                }
            }
        }

        // 2. Augment with ConnectivityManager LinkProperties
        if (context != null) {
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                @Suppress("DEPRECATION")
                cm?.allNetworks?.forEach { net ->
                    val caps = cm.getNetworkCapabilities(net) ?: return@forEach
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    ) {
                        return@forEach
                    }
                    val lp = cm.getLinkProperties(net) ?: return@forEach
                    val ifName = lp.interfaceName.orEmpty()
                    if (ifName.isNotBlank() && NON_LAN_IFACE_REGEX.matches(ifName)) return@forEach
                    for (la in lp.linkAddresses) {
                        val addr = la.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ipStr = addr.hostAddress.orEmpty()
                            if (KamSyncConfig.isPrivateLanIp(ipStr) && ipStr != "127.0.0.1" && !byIp.containsKey(ipStr)) {
                                val prefix = la.prefixLength.let { if (it in 8..30) it else 24 }
                                byIp[ipStr] = LanInterfaceInfo(
                                    name = ifName.ifBlank { "wifi" },
                                    address = addr,
                                    broadcast = null,
                                    prefixLength = prefix
                                )
                            }
                        }
                    }
                }
            }
        }

        return byIp.values.toList()
    }

    fun ipToInt(ip: String): Int? {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return null
        var acc = 0
        for (p in parts) {
            val v = p.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            acc = (acc shl 8) or v
        }
        return acc
    }

    fun intToIp(v: Int): String =
        "${(v ushr 24) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 8) and 0xFF}.${v and 0xFF}"

    fun isSameSubnet(ipA: String, ipB: String, prefixLength: Int): Boolean {
        val a = ipToInt(ipA) ?: return false
        val b = ipToInt(ipB) ?: return false
        val safePrefix = prefixLength.coerceIn(8, 30)
        val mask = -1 shl (32 - safePrefix)
        return (a and mask) == (b and mask)
    }

    /**
     * Returns a non-VPN Wi-Fi/Ethernet [Network] ONLY when its `LinkProperties` explicitly owns
     * the exact IPv4 subnet of [targetIp]. Returns `null` when phone is hosting Mobile Hotspot
     * (so we never hijack Hotspot traffic onto an unrelated `wlan0` interface!).
     */
    fun findMatchingAndroidNetwork(context: Context?, targetIp: String): Network? {
        if (context == null || targetIp.isBlank()) return null
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            @Suppress("DEPRECATION")
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                ) continue
                val lp = cm.getLinkProperties(net) ?: continue
                for (la in lp.linkAddresses) {
                    val addr = la.address
                    if (addr is Inet4Address) {
                        val localIp = addr.hostAddress ?: continue
                        if (isSameSubnet(localIp, targetIp, la.prefixLength)) {
                            return net
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun findMatchingLocalAddress(targetIp: String, context: Context? = null): Inet4Address? {
        for (info in getActiveLanInterfaces(context)) {
            val localIp = info.address.hostAddress ?: continue
            if (isSameSubnet(localIp, targetIp, info.prefixLength)) {
                return info.address
            }
        }
        return null
    }

    private fun bindSocketOnlyIfWifiClientSubnetMatches(socket: Socket, context: Context?, targetHost: String?) {
        if (socket.isBound) return
        val host = targetHost?.trim().orEmpty()
        if (host.isEmpty()) return

        // ONLY bind to an Android Network if its LinkProperties explicitly contains `host`'s subnet.
        // If `host` is on Mobile Hotspot (`ap0` / `LOCAL_NETWORK`), `matchingNetwork` is null,
        // and leaving the socket unbound routes directly through Android's `LOCAL_NETWORK` table (16000)
        // ahead of 4G+ cellular (22000) — exact same path used by Chrome!
        val matchingNetwork = findMatchingAndroidNetwork(context, host)
        if (matchingNetwork != null) {
            runCatching { matchingNetwork.bindSocket(socket) }
        }
    }

    private class SmartLanSocket(
        private val appContext: Context?
    ) : Socket(Proxy.NO_PROXY) {

        private fun extractHost(endpoint: SocketAddress?): String? {
            val inet = endpoint as? InetSocketAddress ?: return null
            return inet.address?.hostAddress ?: inet.hostString
        }

        override fun connect(endpoint: SocketAddress?) {
            bindSocketOnlyIfWifiClientSubnetMatches(this, appContext, extractHost(endpoint))
            super.connect(endpoint)
        }

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            bindSocketOnlyIfWifiClientSubnetMatches(this, appContext, extractHost(endpoint))
            super.connect(endpoint, timeout)
        }
    }

    fun createLanSocketFactory(context: Context?): SocketFactory {
        val appCtx = context?.applicationContext
        return object : SocketFactory() {
            override fun createSocket(): Socket = SmartLanSocket(appCtx)

            override fun createSocket(host: String, port: Int): Socket {
                val s = SmartLanSocket(appCtx)
                s.connect(InetSocketAddress(host, port))
                return s
            }

            override fun createSocket(
                host: String,
                port: Int,
                localHost: InetAddress,
                localPort: Int
            ): Socket {
                val s = Socket(Proxy.NO_PROXY)
                s.bind(InetSocketAddress(localHost, localPort))
                s.connect(InetSocketAddress(host, port))
                return s
            }

            override fun createSocket(host: InetAddress, port: Int): Socket {
                val s = SmartLanSocket(appCtx)
                s.connect(InetSocketAddress(host, port))
                return s
            }

            override fun createSocket(
                address: InetAddress,
                port: Int,
                localAddress: InetAddress,
                localPort: Int
            ): Socket {
                val s = Socket(Proxy.NO_PROXY)
                s.bind(InetSocketAddress(localAddress, localPort))
                s.connect(InetSocketAddress(address, port))
                return s
            }
        }
    }

    fun buildLanHttpClient(
        context: Context?,
        connectTimeoutMs: Long = 2800L,
        readTimeoutMs: Long = 5000L,
        pingIntervalSec: Long = 0L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(createLanSocketFactory(context?.applicationContext))
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(6000L, TimeUnit.MILLISECONDS)
        if (pingIntervalSec > 0L) {
            builder.pingInterval(pingIntervalSec, TimeUnit.SECONDS)
        }
        return builder.build()
    }

    /**
     * Pure OS-routed `Proxy.NO_PROXY` client with zero custom `SocketFactory`
     * (100% identical to browser/standard Android socket routing) used as instant fallback.
     */
    fun buildPlainOsHttpClient(
        connectTimeoutMs: Long = 2800L,
        readTimeoutMs: Long = 5000L,
        pingIntervalSec: Long = 0L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(6000L, TimeUnit.MILLISECONDS)
        if (pingIntervalSec > 0L) {
            builder.pingInterval(pingIntervalSec, TimeUnit.SECONDS)
        }
        return builder.build()
    }
}
