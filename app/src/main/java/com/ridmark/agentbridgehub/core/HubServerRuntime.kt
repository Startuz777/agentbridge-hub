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
    val lanIp: String = "127.0.0.1",
    val lastError: String? = null,
    val startedAtEpochMs: Long = 0L
) {
    val localUrl: String get() = "http://127.0.0.1:$port"

    val lanUrl: String get() = "http://$lanIp:$port"
}

/**
 * Singleton holder for [HubServerStatus].
 *
 * Written by the foreground service / server, observed by the Compose UI.
 */
object HubServerRuntime {

    private val _status = MutableStateFlow(HubServerStatus())

    val status: StateFlow<HubServerStatus> = _status.asStateFlow()

    fun markStarting(port: Int = HUB_DEFAULT_PORT) {
        _status.value = _status.value.copy(
            running = false,
            port = port,
            lastError = null
        )
    }

    fun markStarted(port: Int, lanIp: String) {
        _status.value = _status.value.copy(
            running = true,
            port = port,
            lanIp = lanIp,
            lastError = null,
            startedAtEpochMs = System.currentTimeMillis()
        )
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