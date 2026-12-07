package com.ridmark.agentbridgehub.external

import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Enumeration

/**
 * Detects local LAN IP address (IPv4) for display in Connection Cards.
 * Filters out loopback, virtual, and link-local interfaces.
 */
object LanIpDetector {

    private const val TAG = "LanIpDetector"

    /** Returns the first suitable LAN IPv4 address, or null if none found. */
    fun getLanIp(): String? {
        return try {
            val interfaces: Enumeration<NetworkInterface> = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual || iface.isPointToPoint) continue
                val addrs: Enumeration<InetAddress> = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to enumerate network interfaces", e)
            null
        }
    }

    /** Returns all non-loopback IPv4 addresses for debugging/multi-interface devices. */
    fun getAllLanIps(): List<String> {
        return try {
            val result = mutableListOf<String>()
            val interfaces: Enumeration<NetworkInterface> = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual || iface.isPointToPoint) continue
                val addrs: Enumeration<InetAddress> = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress
                        if (ip != null) result.add(ip)
                    }
                }
            }
            result
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to enumerate network interfaces", e)
            emptyList()
        }
    }
}