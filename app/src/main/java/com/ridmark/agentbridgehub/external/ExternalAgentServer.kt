package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.core.HUB_DEFAULT_PORT
import com.ridmark.agentbridgehub.core.HubServerRuntime
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Embedded Ktor (Netty) server exposed to external agents on port 8080.
 *
 * Endpoints that really exist: `/health`, `/agent/{key}/card`, `/agent/{key}/poll`,
 * `/agent/{key}/sse`, `POST /agent/{key}/messages`. There is **no** WebSocket endpoint,
 * so the connection card advertises long-polling / SSE only.
 *
 * Lifecycle: created and stopped by [com.ridmark.agentbridgehub.bridges.HubForegroundService].
 * Startup is non-blocking ([startAsync]) so the service thread is never parked inside Netty.
 */
class ExternalAgentServer(bridge: OrchestratorBridge? = null) {

    @Volatile
    private var bridgeOrchestrator: OrchestratorBridge? = bridge

    @Volatile
    private var stopAction: (() -> Unit)? = null

    @Volatile
    private var running: Boolean = false

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    val isRunning: Boolean get() = running

    val lanAddress: String get() = lanIp

    /** Attaches the Room-backed bridge if the singleton was created without one. */
    fun attachBridge(bridge: OrchestratorBridge) {
        if (bridgeOrchestrator == null) {
            bridgeOrchestrator = bridge
        }
    }

    /**
     * Starts the server without blocking the calling thread.
     *
     * @return true when the engine started; false when it is already running or failed
     *         (the failure is published through [HubServerRuntime]).
     */
    fun startAsync(port: Int = HUB_DEFAULT_PORT): Boolean {
        if (running) return true
        HubServerRuntime.markStarting(port)
        return try {
            val engine = embeddedServer(Netty, port = port) { hubModule(port) }
            engine.start(wait = false)
            stopAction = { engine.stop(gracePeriodMillis = 500, timeoutMillis = 3000) }
            running = true
            HubServerRuntime.markStarted(port, lanIp)
            true
        } catch (t: Throwable) {
            running = false
            stopAction = null
            HubServerRuntime.markFailed(t.message ?: t.javaClass.simpleName)
            false
        }
    }

    /** Stops the server and releases the port. Safe to call when it is not running. */
    fun stop() {
        try {
            stopAction?.invoke()
        } catch (t: Throwable) {
            // The engine is going away anyway — nothing useful to report.
        } finally {
            stopAction = null
            running = false
            HubServerRuntime.markStopped()
        }
    }

    private fun Application.hubModule(port: Int) {
        routing {
            get("/health") {
                call.respondText("{\"status\":\"ok\"}", ContentType.Application.Json)
            }

            route("/agent/{key}") {
                get("/card") {
                    val key = call.parameters["key"]
                    if (key == null) {
                        call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                        return@get
                    }
                    val hubKey = call.queryParameters["hubKey"]
                    if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                        call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                        return@get
                    }
                    val card = ConnectionCard(
                        agentKey = key,
                        localUrl = "http://127.0.0.1:$port/agent/$key",
                        lanUrl = "http://$lanIp:$port/agent/$key",
                        token = HubKeyAuth.maskedKey(key),
                        sampleLongPollCurl = "curl -s \"http://$lanIp:$port/agent/$key/poll?hubKey=$hubKey\"",
                        sampleSseCurl = "curl -N -s \"http://$lanIp:$port/agent/$key/sse?hubKey=$hubKey\"",
                        systemInstruction = "Use the above endpoints to poll, stream, or send messages. Include hubKey query param.",
                        modeDescription = "Long-Polling / SSE via port $port"
                    )
                    // Built by hand instead of relying on a serializer for a plain data class.
                    val cardJson = buildString {
                        append("{")
                        append("\"agentKey\":").append(quote(card.agentKey)).append(',')
                        append("\"localUrl\":").append(quote(card.localUrl)).append(',')
                        append("\"lanUrl\":").append(quote(card.lanUrl)).append(',')
                        append("\"token\":").append(quote(card.token)).append(',')
                        append("\"sampleLongPollCurl\":").append(quote(card.sampleLongPollCurl)).append(',')
                        append("\"sampleSseCurl\":").append(quote(card.sampleSseCurl)).append(',')
                        append("\"systemInstruction\":").append(quote(card.systemInstruction)).append(',')
                        append("\"modeDescription\":").append(quote(card.modeDescription))
                        append("}")
                    }
                    call.respondText(cardJson, ContentType.Application.Json)
                }

                get("/poll") {
                    val key = call.parameters["key"]
                    if (key == null) {
                        call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                        return@get
                    }
                    val hubKey = call.queryParameters["hubKey"]
                    if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                        call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                        return@get
                    }
                    val resp = bridgeOrchestrator?.pending(key)
                        ?: "{\"agent\":\"$key\",\"status\":\"bridge_unavailable\"}"
                    call.respondText(resp, ContentType.Application.Json)
                }

                get("/sse") {
                    val key = call.parameters["key"]
                    if (key == null) {
                        call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                        return@get
                    }
                    val hubKey = call.queryParameters["hubKey"]
                    if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                        call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                        return@get
                    }
                    // SSE stream: periodically stream real pending data from Room via bridge.pending(key).
                    // Emits SSE formatted lines: data: {"agent":"...","status":"...","messages":N,"pending":N}\n\n
                    val bridgeRef = bridgeOrchestrator
                    if (bridgeRef == null) {
                        // No bridge attached – emit an explicit error event instead of fabricated data.
                        call.respondTextWriter(
                            ContentType.Text.EventStream,
                            writer = {
                                write("data: {\"agent\":\"$key\",\"error\":\"bridge_unavailable\"}\n\n")
                                flush()
                            }
                        )
                        return@get
                    }
                    call.respondTextWriter(
                        ContentType.Text.EventStream,
                        writer = {
                            while (true) {
                                try {
                                    val pending = bridgeRef.pending(key)
                                    write("data: $pending\n\n")
                                    flush()
                                    delay(2000)
                                } catch (e: IOException) {
                                    // Client disconnected – stop streaming
                                    break
                                } catch (e: CancellationException) {
                                    // Coroutine cancelled – rethrow
                                    throw e
                                } catch (e: Exception) {
                                    delay(1000)
                                }
                            }
                        }
                    )
                }

                post("/messages") {
                    val key = call.parameters["key"]
                    if (key == null) {
                        call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                        return@post
                    }
                    val hubKey = call.queryParameters["hubKey"]
                    if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                        call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                        return@post
                    }
                    val body = call.receiveText()
                    val resp = bridgeOrchestrator?.handleMessage(key, body)
                        ?: "{\"error\":\"bridge_unavailable\"}"
                    call.respondText(resp, ContentType.Application.Json)
                }
            }
        }
    }

    private fun quote(value: String): String {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"" + escaped + "\""
    }

    companion object {
        @Volatile
        private var INSTANCE: ExternalAgentServer? = null

        fun getInstance(bridge: OrchestratorBridge? = null): ExternalAgentServer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ExternalAgentServer(bridge).also { INSTANCE = it }
            }
        }
    }
}