package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.core.DecisionManager
import com.ridmark.agentbridgehub.core.TaskLockManager
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.data.TaskLock
import com.ridmark.agentbridgehub.data.TaskLockEntity
import java.time.Instant

class ExternalAgentServer(private val bridge: OrchestratorBridge? = null) {

    fun start() {
        embeddedServer(Netty, port = 8080) {
            install(io.ktor.server.plugins.websockets.WebSockets)

            routing {
                get("/health") {
                    call.respondText("{\"status\":\"ok\"}", io.ktor.http.ContentType.Application.Json)
                }

                get("/agent/{key}/card") {
                    val key = call.parameters["key"] ?: return@get call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                    if (!HubKeyAuth.isValidHubKey(call.queryParameters["hubKey"])) {
                        return@get call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                    }
                    val lanIp = LanIpDetector.getLanIp() ?: "127.0.0.1"
                    val card = ConnectionCard(
                        agentId = key,
                        token = HubKeyAuth.maskedKey(key),
                        localUrl = "http://127.0.0.1:8080",
                        lanUrl = "http://$lanIp:8080",
                        samplePollCurl = "curl -s \"http://$lanIp:8080/agent/$key/poll?hubKey=YOUR_HUB_KEY\"",
                        sampleSseCurl = "curl -N -s \"http://$lanIp:8080/agent/$key/sse?hubKey=YOUR_HUB_KEY\"",
                        sampleMsgCurl = "curl -X POST -H \"Content-Type: application/json\" -d '{\"content\":\"hello\"}' \"http://$lanIp:8080/agent/$key/messages?hubKey=YOUR_HUB_KEY\"",
                        sampleWsCurl = "ws://$lanIp:8080/agent/$key/ws?hubKey=YOUR_HUB_KEY",
                        systemInstruction = "Use the above endpoints to poll, stream, or send messages. Include hubKey query param."
                    )
                    call.respondText(card.toJson(), io.ktor.http.ContentType.Application.Json)
                }

                get("/agent/{key}/poll") {
                    val key = call.parameters["key"] ?: return@get call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                    if (!HubKeyAuth.isValidHubKey(call.queryParameters["hubKey"])) {
                        return@get call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                    }
                    val resp = bridge?.pending(key) ?: "{\"agent\":\"$key\",\"status\":\"bridge_unavailable\"}"
                    call.respondText(resp, io.ktor.http.ContentType.Application.Json)
                }

                get("/agent/{key}/sse") {
                    val key = call.parameters["key"] ?: return@get call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                    if (!HubKeyAuth.isValidHubKey(call.queryParameters["hubKey"])) {
                        return@get call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                    }
                    // SSE streaming — simplified placeholder
                    call.respondText("data: {\"agent\":\"$key\",\"status\":\"connected\"}\n\n", io.ktor.http.ContentType.Application.Json)
                }

                post("/agent/{key}/messages") {
                    val key = call.parameters["key"] ?: return@post call.respond(HttpStatusCode.BadRequest, "{\"error\":\"missing key\"}")
                    if (!HubKeyAuth.isValidHubKey(call.queryParameters["hubKey"])) {
                        return@post call.respond(HttpStatusCode.Unauthorized, "{\"error\":\"invalid hub key\"}")
                    }
                    val body = call.receiveText()
                    val resp = bridge?.handleMessage(key, body) ?: "{\"error\":\"bridge_unavailable\"}"
                    call.respondText(resp, io.ktor.http.ContentType.Application.Json)
                }

                webSocket("/agent/{key}/ws") {
                    val key = call.parameters["key"]
                    if (key == null || !HubKeyAuth.isValidHubKey(call.queryParameters["hubKey"])) {
                        close(io.ktor.server.plugins.websockets.CloseReason(io.ktor.server.plugins.websockets.CloseReason.Codes.PolicyViolation, "invalid hub key"))
                        return@webSocket
                    }
                    val session = incoming
                    session.consumeEach { frame -> when (frame) {
                        is io.ktor.server.plugins.websockets.Frame.Text -> {
                            val resp = bridge?.handleMessage(key, frame.readText()) ?: "{\"error\":\"bridge_unavailable\"}"
                            session.send(io.ktor.server.plugins.websockets.Frame.Text(resp))
                        }
                    }
                }
            }
        }.start(true)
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
