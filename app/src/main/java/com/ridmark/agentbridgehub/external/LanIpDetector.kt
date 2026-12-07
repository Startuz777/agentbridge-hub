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

    /**
     * Returns the first suitable LAN IPv4 address, or null if none found.
     * Priority: non-loopback, non-virtual, non-link-local, up and running interfaces.
     */
    fun getLanIp(): String? {
        return try {
            val interfaces: Enumeration<NetworkInterface> = NetworkInterface.getNetworkInterfaces()
            interfaces.asSequence()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }
                .flatMap { it.inetAddresses.asSequence() }
                .filter { it is Inet4Address }
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .map { it.hostAddress }
                .firstOrNull()
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to enumerate network interfaces", e)
            null
        }
    }

    /**
     * Returns all non-loopback IPv4 addresses for debugging/multi-interface devices.
     */
    fun getAllLanIps(): List<String> {
        return try {
            val interfaces: Enumeration<NetworkInterface> = NetworkInterface.getNetworkInterfaces()
            interfaces.asSequence()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }
                .flatMap { it.inetAddresses.asSequence() }
                .filter { it is Inet4Address }
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .map { it.hostAddress }
                .toList()
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to enumerate network interfaces", e)
            emptyList()
        }
    }

    private fun Enumeration<NetworkInterface>.asSequence(): Sequence<NetworkInterface> = sequence {
        var e = this@asSequence
        while (e.hasMoreElements()) yield(e.nextElement())
    }

    private fun Enumeration<InetAddress>.asSequence(): Sequence<InetAddress> = sequence {
        var e = this@asSequence
        while (e.hasMoreElements()) yield(e.nextElement())
    }
}