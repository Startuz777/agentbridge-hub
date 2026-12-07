package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.core.OrchestratorBridge
import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.http.HttpStatusCode
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import java.io.IOException

class ExternalAgentServer(private val bridge: OrchestratorBridge? = null) {

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    fun start(port: Int = 8080) {
        embeddedServer(Netty, port = port) {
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
                            sampleWsCurl = "ws://$lanIp:$port/agent/$key/ws?hubKey=$hubKey",
                            systemInstruction = "Use the above endpoints to poll, stream, or send messages. Include hubKey query param.",
                            modeDescription = "Long-Polling / SSE via port $port"
                        )
                        call.respondText(Json.encodeToString(card), ContentType.Application.Json)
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
                        val resp = bridge?.pending(key) ?: "{\"agent\":\"$key\",\"status\":\"bridge_unavailable\"}"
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
                        val bridgeRef = bridge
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
                        val resp = bridge?.handleMessage(key, body) ?: "{\"error\":\"bridge_unavailable\"}"
                        call.respondText(resp, ContentType.Application.Json)
                    }
                }
            }
        }.start(wait = true)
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
