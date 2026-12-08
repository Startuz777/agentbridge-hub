package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Default port of the embedded hub server. */
const val HUB_DEFAULT_PORT: Int = 8080

/**
 * Observable runtime status of the embedded Ktor hub server.
 *
 * The server itself is owned by [com.ridmark.agentbridgehub.bridges.HubForegroundService];
 * this object only carries state, so the UI can read it without touching the server.
 */
data class HubServerStatus(
    val running: Boolean = false,
    val port: Int = HUB_DEFAULT_PORT,
    /**
     * LAN IPv4 address of this device, or `null` when there is none (no Wi-Fi).
     *
     * A missing LAN address must never be faked with `127.0.0.1`: that address is only
     * reachable from this same device, so printing it as the "LAN URL" would tell the user
     * to hand an agent an address that cannot possibly work from another machine.
     */
    val lanIp: String? = null,
    val lastError: String? = null,
    val startedAtEpochMs: Long = 0L
) {
    val localUrl: String get() = "http://127.0.0.1:$port"

    /** True when a real LAN address was detected (so [lanUrl] is usable from other devices). */
    val lanAvailable: Boolean get() = !lanIp.isNullOrBlank()

    /**
     * LAN base URL. Kept non-null for the existing callers, but falls back to [localUrl]
     * when no LAN address exists — callers that print it as "LAN" must check
     * [lanAvailable] first and show a clear "LAN недоступен" message instead.
     */
    val lanUrl: String get() = lanIp?.takeIf { it.isNotBlank() }?.let { "http://$it:$port" } ?: localUrl
}

/**
 * Singleton holder for [HubServerStatus].
 *
 * Written by the foreground service / server, observed by the Compose UI.
 */
object HubServerRuntime {

    private val _status = MutableStateFlow(HubServerStatus())

    val status: StateFlow<HubServerStatus> = _status.asStateFlow()

    /**
     * Running total of agents the heartbeat decay has flipped back to offline.
     *
     * Purely in-memory: it is a liveness indicator for the dashboard («Авто-ОФФЛАЙН: N»),
     * not persisted state, so restarting the process resets it to zero.
     */
    private val _autoOfflineCount = MutableStateFlow(0)

    val autoOfflineCount: StateFlow<Int> = _autoOfflineCount.asStateFlow()

    /** Adds [count] agents to the auto-offline total (ignores non-positive values). */
    fun addAutoOffline(count: Int) {
        if (count > 0) _autoOfflineCount.value = _autoOfflineCount.value + count
    }

    fun markStarting(port: Int = HUB_DEFAULT_PORT) {
        _status.value = _status.value.copy(
            running = false,
            port = port,
            lastError = null
        )
    }

    fun markStarted(port: Int, lanIp: String?) {
        _status.value = _status.value.copy(
            running = true,
            port = port,
            lanIp = lanIp,
            lastError = null,
            startedAtEpochMs = System.currentTimeMillis()
        )
    }

    /**
     * Republishes the LAN verdict when the detected address changed.
     *
     * The address is captured once when the server starts, so a Wi-Fi network that appears
     * (or disappears) later would otherwise leave the whole UI reporting a stale verdict —
     * the screens would keep saying "LAN недоступен" while `/card` already serves the real
     * LAN URL. Callers pass a freshly detected value (see `LanIpDetector.getLanIp`).
     */
    fun refreshLan(lanIp: String?) {
        val current = _status.value
        if (!current.running || current.lanIp == lanIp) return
        _status.value = current.copy(lanIp = lanIp)
    }

    fun markStopped() {
        _status.value = _status.value.copy(
            running = false,
            lastError = null,
            startedAtEpochMs = 0L
        )
    }

    fun markFailed(message: String) {
        _status.value = _status.value.copy(
            running = false,
            lastError = message,
            startedAtEpochMs = 0L
        )
    }
}