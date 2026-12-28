package com.kam.keyboard.ext.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Ensures local LAN & Mobile Hotspot sockets (both when Android is Wi-Fi client
 * AND when Android itself hosts the Mobile Hotspot while 4G+/5G or a VPN is active)
 * route directly through the local Wi-Fi / Hotspot interface, bypassing HTTP/SOCKS
 * proxies and full-tunnel VPN capture.
 */
object LanNetworkBinder {

    data class LanInterfaceInfo(
        val name: String,
        val address: Inet4Address,
        val broadcast: InetAddress?,
        val prefixLength: Int
    )

    private val NON_LAN_IFACE_REGEX =
        Regex("^(tun|ppp|wg|tap|rmnet|ccmni|pdp|clat|v4-rmnet|ipsec|sit|lo|dummy).*", RegexOption.IGNORE_CASE)

    fun getActiveLanInterfaces(): List<LanInterfaceInfo> {
        val result = mutableListOf<LanInterfaceInfo>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement() ?: continue
                if (!iface.isUp || iface.isLoopback || iface.isPointToPoint) continue
                val name = iface.name.orEmpty()
                if (NON_LAN_IFACE_REGEX.matches(name)) continue

                for (ia in iface.interfaceAddresses) {
                    val addr = ia.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ipStr = addr.hostAddress.orEmpty()
                        if (KamSyncConfig.isPrivateLanIp(ipStr)) {
                            val prefix = ia.networkPrefixLength.toInt().let {
                                if (it in 8..30) it else 24
                            }
                            result.add(
                                LanInterfaceInfo(
                                    name = name,
                                    address = addr,
                                    broadcast = ia.broadcast,
                                    prefixLength = prefix
                                )
                            )
                        }
                    }
                }
            }
        }
        return result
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

    /**
     * Finds the local Wi-Fi / Hotspot IPv4 address that shares the exact CIDR subnet with [targetIp].
     * Example: Phone Hotspot `ap0` = `10.80.73.1/24` matches Laptop `10.80.73.247`.
     */
    fun findMatchingLocalAddress(targetIp: String): Inet4Address? {
        val targetInt = ipToInt(targetIp) ?: return null
        for (info in getActiveLanInterfaces()) {
            val localInt = ipToInt(info.address.hostAddress ?: continue) ?: continue
            val mask = if (info.prefixLength == 0) 0 else (-1 shl (32 - info.prefixLength))
            if ((localInt and mask) == (targetInt and mask)) {
                return info.address
            }
        }
        return null
    }

    /**
     * Creates a SocketFactory that binds outgoing sockets directly to the matching local
     * Wi-Fi/Hotspot interface (bypassing 4G+ cellular default route & VPN tun0),
     * falling back to ConnectivityManager's TRANSPORT_WIFI Network or default SocketFactory.
     */
    fun createLanSocketFactory(context: Context?): SocketFactory {
        return object : SocketFactory() {
            private fun bindToLocalOrWifi(socket: Socket, targetHost: String?) {
                if (!targetHost.isNullOrBlank()) {
                    val localMatch = findMatchingLocalAddress(targetHost)
                    if (localMatch != null) {
                        val bound = runCatching {
                            socket.bind(InetSocketAddress(localMatch, 0))
                            true
                        }.getOrDefault(false)
                        if (bound) return
                    }
                }
                // Fallback: bind to active Android Wi-Fi Network if present (bypasses VPN tun0 on shared Wi-Fi)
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

            override fun createSocket(): Socket = Socket(Proxy.NO_PROXY)

            override fun createSocket(host: String, port: Int): Socket {
                val s = Socket(Proxy.NO_PROXY)
                bindToLocalOrWifi(s, host)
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
                val s = Socket(Proxy.NO_PROXY)
                bindToLocalOrWifi(s, host.hostAddress)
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
            .writeTimeout(5000L, TimeUnit.MILLISECONDS)
        if (pingIntervalSec > 0L) {
            builder.pingInterval(pingIntervalSec, TimeUnit.SECONDS)
        }
        return builder.build()
    }
}
