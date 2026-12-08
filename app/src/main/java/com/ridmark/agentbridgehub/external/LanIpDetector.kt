package com.ridmark.agentbridgehub.external

import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Collections
import java.util.Enumeration

/**
 * Detects local LAN IP address (IPv4) for display in Connection Cards.
 * Filters out loopback, virtual, and link-local interfaces.
 *
 * Filtering is intentionally strict: a mobile-data interface (`rmnet_data*`) is
 * point-to-point and is never a usable LAN address, so it is rejected instead of being
 * advertised as one. [describe] exposes *why* an interface was rejected, which lets the UI
 * explain "LAN недоступен (нет Wi-Fi)" in a verifiable way instead of guessing.
 */
object LanIpDetector {

    private const val TAG = "LanIpDetector"

    /** One network interface as seen by the detector, with the verdict and the reason. */
    data class LanInterfaceInfo(
        val name: String,
        /** First non-loopback IPv4 address of the interface, or `null`. */
        val address: String?,
        /** True when [getLanIp] would accept this interface. */
        val included: Boolean,
        /** Human-readable Russian explanation of the verdict. */
        val reason: String
    )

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

    /**
     * Diagnostic view of every network interface: which IPv4 address it carries, whether
     * [getLanIp] would accept it, and — when it would not — the exact reason.
     *
     * Read-only: it never mutates state and never throws (a failed enumeration becomes an
     * empty list), so it is safe to call from a UI self-diagnostic.
     */
    fun describe(): List<LanInterfaceInfo> {
        val result = mutableListOf<LanInterfaceInfo>()
        try {
            val interfaces: Enumeration<NetworkInterface> = NetworkInterface.getNetworkInterfaces()
                ?: return emptyList()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val address = Collections.list(iface.inetAddresses)
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    ?.hostAddress
                val reason = when {
                    !iface.isUp -> "интерфейс выключен"
                    iface.isLoopback -> "loopback"
                    iface.isVirtual -> "виртуальный"
                    iface.isPointToPoint -> "point-to-point (мобильный интернет)"
                    address == null -> "нет IPv4-адреса"
                    else -> "подходит"
                }
                val included = iface.isUp && !iface.isLoopback && !iface.isVirtual &&
                    !iface.isPointToPoint && address != null
                result.add(LanInterfaceInfo(iface.name, address, included, reason))
            }
        } catch (e: SocketException) {
            Log.w(TAG, "Failed to describe network interfaces", e)
        }
        return result
    }

    /**
     * One-line, human-readable explanation of the LAN verdict, ready for the UI.
     *
     * When an address exists it is returned directly; otherwise the reasons of every rejected
     * interface are appended, so the user can tell "Wi-Fi is simply off" apart from a real
     * detection failure.
     */
    fun describeSummary(): String {
        val ip = getLanIp()
        if (ip != null) return "LAN: $ip"
        val rejected = describe().filter { !it.included }
        if (rejected.isEmpty()) return "LAN-адрес не найден: подходящих интерфейсов нет"
        return "LAN-адрес не найден (" +
            rejected.joinToString("; ") { "${it.name}: ${it.reason}" } + ")"
    }
}
