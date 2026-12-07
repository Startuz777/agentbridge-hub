package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.core.OrchestratorBridge
import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json

/**
 * Mode B — embedded HTTP server for external agents.
 * Port 8080. Transport: Long-Polling (/poll), SSE (/sse), WebSocket (/ws),
 * message receiving (/messages). All /agent/{key} endpoints are gated by hub key.
 * OrchestratorBridge (TurnManager, DecisionManager, TaskLockManager, Room) is the real
 * backend for /poll and /messages — no empty stubs.
 */
class ExternalAgentServer(private val bridge: OrchestratorBridge? = null) {

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    fun start(port: Int = 8080) {
        embeddedServer(Netty, port = port) {
            install(io.ktor.server.plugins.websockets.WebSockets)

            routing {
                get("/health") {
                    call.respondText("{\"status\":\"ok\"}", io.ktor.http.ContentType.Application.Json)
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
                            modeDescription = "Long-Polling / SSE / WebSocket via port $port"
                        )
                        call.respondText(Json.encodeToString(card), io.ktor.http.ContentType.Application.Json)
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
                        call.respondText(resp, io.ktor.http.ContentType.Application.Json)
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
                        call.respondText("data: {\"agent\":\"$key\",\"stream\":\"sse\",\"status\":\"ready\"}\n\n", io.ktor.http.ContentType.Application.Json)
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
                        call.respondText(resp, io.ktor.http.ContentType.Application.Json)
                    }

                    webSocket("/ws") {
                        val key = call.parameters["key"]
                        if (key == null || !HubKeyAuth.isValidHubKey(call.queryParameters["hubKey"])) {
                            close(io.ktor.server.plugins.websockets.CloseReason(io.ktor.server.plugins.websockets.CloseReason.Codes.PolicyViolation, "invalid hub key"))
                            return@webSocket
                        }
                        val session = incoming
                        session.consumeEach { frame ->
                            when (frame) {
                                is io.ktor.server.plugins.websockets.Frame.Text -> {
                                    val resp = bridge?.handleMessage(key, frame.readText()) ?: "{\"error\":\"bridge_unavailable\"}"
                                    session.send(io.ktor.server.plugins.websockets.Frame.Text(resp))
                                }
                            }
                        }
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
