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
 * Ensures local LAN & Mobile Hotspot sockets (both when Android is Wi-Fi client
 * AND when Android itself hosts the Mobile Hotspot while 4G+/5G or a VPN is active)
 * route directly through the local Wi-Fi / Hotspot interface, bypassing HTTP/SOCKS
 * proxies, cellular default routes, and VPN capture where permitted by Android netd.
 *
 * Crucial OkHttp 4.x Detail:
 * OkHttp's `RealConnection.connectSocket` ALWAYS calls zero-arg `socketFactory.createSocket()`
 * and later invokes `socket.connect(InetSocketAddress, connectTimeout)`. Therefore we return
 * [LanBoundSocket], which intercepts `connect(...)` right before opening the TCP handshake
 * and binds the underlying descriptor to the matching Android [Network] or local Hotspot IPv4!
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
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)
    }

    /**
     * Collects all active local LAN / Wi-Fi / Hotspot (`wlan0`, `ap0`, `wlan1`, `swlan0`, `rndis0`)
     * IPv4 interfaces with per-interface fault isolation (so SELinux ioctl restrictions on Android 16/17
     * virtual interfaces never abort discovery) plus ConnectivityManager LinkProperties.
     */
    fun getActiveLanInterfaces(context: Context? = null): List<LanInterfaceInfo> {
        val byIp = LinkedHashMap<String, LanInterfaceInfo>()

        // 1. Enumerate OS NetworkInterfaces with per-interface & per-flag isolation
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = runCatching { interfaces.nextElement() }.getOrNull() ?: continue
                val name = runCatching { iface.name.orEmpty() }.getOrDefault("")
                if (name.isNotBlank() && NON_LAN_IFACE_REGEX.matches(name)) continue
                val isLoopback = runCatching { iface.isLoopback }.getOrDefault(false)
                if (isLoopback) continue
                // Note: Do NOT drop isPointToPoint (USB tethering rndis/ncm may report P2P),
                // and default isUp to true if SELinux blocks SIOCGIFFLAGS on an interface that has a live IPv4.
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

        // 2. Augment with ConnectivityManager LinkProperties (guaranteed ioctl-free on Android 11–17)
        if (context != null) {
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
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
     * Finds an upstream non-VPN Android [Network] (Wi-Fi / Ethernet) whose subnet directly matches [targetIp].
     * Binding to this [Network] sets Android netd's `explicitlySelected` fwmark (priority 10500),
     * bypassing BOTH 4G+/5G cellular routing AND full-tunnel VPN (`tun0`, priority 12000)!
     */
    fun findMatchingAndroidNetwork(context: Context?, targetIp: String): Network? {
        if (context == null || targetIp.isBlank()) return null
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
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

    /**
     * Finds the local Wi-Fi / Hotspot / USB-Tether IPv4 address sharing the subnet with [targetIp].
     * Example: Phone Hotspot `ap0` = `10.80.73.1/24` matches Laptop `10.80.73.247`.
     */
    fun findMatchingLocalAddress(targetIp: String, context: Context? = null): Inet4Address? {
        for (info in getActiveLanInterfaces(context)) {
            val localIp = info.address.hostAddress ?: continue
            if (isSameSubnet(localIp, targetIp, info.prefixLength)) {
                return info.address
            }
        }
        return null
    }

    private fun bindSocketToLanOrHotspot(socket: Socket, context: Context?, targetHost: String?) {
        if (socket.isBound) return
        val host = targetHost?.trim().orEmpty()

        if (host.isNotEmpty()) {
            // 1. Shared Wi-Fi / Ethernet: bind via Android Network fwmark (bypasses VPN tun0 + 4G+)
            val matchingNetwork = findMatchingAndroidNetwork(context, host)
            if (matchingNetwork != null) {
                val netBound = runCatching {
                    matchingNetwork.bindSocket(socket)
                    true
                }.getOrDefault(false)
                if (netBound) return
            }

            // 2. Phone Mobile Hotspot (`ap0` / `wlan1`) or USB Tethering (`rndis0`):
            // bind socket source IP directly to the matching local interface IPv4 (e.g. 10.80.73.1)
            val localMatch = findMatchingLocalAddress(host, context)
            if (localMatch != null) {
                val ipBound = runCatching {
                    socket.bind(InetSocketAddress(localMatch, 0))
                    true
                }.getOrDefault(false)
                if (ipBound) return
            }
        }

        // 3. Fallback: if connected to a non-VPN Wi-Fi network (and not hosting Hotspot on another subnet), bind to Wi-Fi
        if (context != null) {
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val wifiNet = cm?.allNetworks?.firstOrNull { net ->
                    val caps = cm.getNetworkCapabilities(net)
                    caps != null &&
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }
                wifiNet?.bindSocket(socket)
            }
        }
    }

    /**
     * Custom [Socket] returned by zero-arg `SocketFactory.createSocket()` so OkHttp's
     * `socket.connect(InetSocketAddress, timeout)` binds to the Wi-Fi / Hotspot interface
     * right before initiating the TCP SYN!
     */
    private class LanBoundSocket(
        private val appContext: Context?
    ) : Socket(Proxy.NO_PROXY) {

        private fun extractHost(endpoint: SocketAddress?): String? {
            val inet = endpoint as? InetSocketAddress ?: return null
            return inet.address?.hostAddress ?: inet.hostString
        }

        override fun connect(endpoint: SocketAddress?) {
            if (!isBound) {
                bindSocketToLanOrHotspot(this, appContext, extractHost(endpoint))
            }
            super.connect(endpoint)
        }

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            if (!isBound) {
                bindSocketToLanOrHotspot(this, appContext, extractHost(endpoint))
            }
            super.connect(endpoint, timeout)
        }
    }

    fun createLanSocketFactory(context: Context?): SocketFactory {
        val appCtx = context?.applicationContext
        return object : SocketFactory() {
            override fun createSocket(): Socket = LanBoundSocket(appCtx)

            override fun createSocket(host: String, port: Int): Socket {
                val s = LanBoundSocket(appCtx)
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
                val s = LanBoundSocket(appCtx)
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
}
