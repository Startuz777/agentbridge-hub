package com.ridmark.agentbridgehub.external

import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Enumeration
import kotlin.sequences.sequence

/**
 * Detects local LAN IP address (IPv4) for display in Connection Cards.
 * Filters out loopback, virtual, and link-local interfaces.
 */
object LanIpDetector {

    private const val TAG = "LanIpDetector"

    /** Returns the first suitable LAN IPv4 address, or null if none found. */
    fun getLanIp(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            iterateNetworkInterfaces(interfaces)
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }
                .flatMap { iterateInetAddresses(it) }
                .filter { it is Inet4Address }
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .map { it.hostAddress }
                .firstOrNull()
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to enumerate network interfaces", e)
            null
        }
    }

    /** Returns all non-loopback IPv4 addresses for debugging/multi-interface devices. */
    fun getAllLanIps(): List<String> {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            iterateNetworkInterfaces(interfaces)
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }
                .flatMap { iterateInetAddresses(it) }
                .filter { it is Inet4Address }
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .map { it.hostAddress }
                .toList()
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to enumerate network interfaces", e)
            emptyList()
        }
    }

    /** Iterate over all NetworkInterface instances. */
    private fun iterateNetworkInterfaces(iface: NetworkInterface?): sequence.Producer<NetworkInterface> = sequence {
        if (iface != null) yield(iface)
    }

    /** Iterate over all InetAddress instances for a given NetworkInterface. */
    private fun iterateInetAddresses(iface: NetworkInterface?): sequence.Producer<InetAddress> = sequence {
        if (iface != null) yieldAll(iface.inetAddresses)
    }