package com.ridmark.agentbridgehub.external

import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.serialization.json.Json

/**
 * Mode B — embedded HTTP server for external agents.
 * Port 8080. Transport: Long-Polling (base), SSE, WebSocket endpoints advertised
 * via ConnectionCard. All requests are gated by the hub key (see HubKeyAuth).
 */
class ExternalAgentServer {

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    fun start(port: Int = PORT) {
        embeddedServer(Netty, port = port) {
            routing {
                get("/health") {
                    call.respondText("oke")
                }

                route("/agent/{key}") {
                    get("/card") {
                        val key = call.parameters["key"]
                        if (key == null) {
                            call.respondText("Missing key")
                            return@get
                        }
                        val queryKey = call.queryParameters["hubKey"]
                        if (queryKey == null || !HubKeyAuth.isValidHubKey(queryKey)) {
                            call.respondText("Invalid or missing hub key")
                            return@get
                        }
                        val card = ConnectionCard(
                            agentKey = key,
                            localUrl = "http://127.0.0.1:$port/agent/$key",
                            lanUrl = "http://$lanIp:$port/agent/$key",
                            token = queryKey,
                            sampleLongPollCurl = "curl -N 'http://$lanIp:$port/agent/$key/poll?hubKey=$queryKey'",
                            sampleSseCurl = "curl -N 'http://$lanIp:$port/agent/$key/sse?hubKey=$queryKey'",
                            sampleWsCurl = "ws://$lanIp:$port/agent/$key/ws?hubKey=$queryKey",
                            systemInstruction = "Connect to AgentBridge Hub as external agent using the hub key above.",
                            modeDescription = "Long-Polling / SSE / WebSocket, port $port"
                        )
                        call.respondText(Json.encodeToString(card))
                    }

                    get("/poll") {
                        val key = call.parameters["key"]
                        if (key == null) {
                            call.respondText("Missing key")
                            return@get
                        }
                        val hubKey = call.queryParameters["hubKey"]
                        if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                            call.respondText("Invalid or missing hub key")
                            return@get
                        }
                        call.respondText("""{"agent":"$key","pending":false,"sessionId":"${java.util.UUID.randomUUID()}"}""")
                    }

                    get("/sse") {
                        val key = call.parameters["key"]
                        if (key == null) {
                            call.respondText("Missing key")
                            return@get
                        }
                        val hubKey = call.queryParameters["hubKey"]
                        if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                            call.respondText("Invalid or missing hub key")
                            return@get
                        }
                        call.respondText("""{"agent":"$key","stream":"sse","status":"ready"}""")
                    }

                    post("/messages") {
                        val key = call.parameters["key"]
                        if (key == null) {
                            call.respondText("Missing key")
                            return@post
                        }
                        val hubKey = call.queryParameters["hubKey"]
                        if (hubKey == null || !HubKeyAuth.isValidHubKey(hubKey)) {
                            call.respondText("Invalid or missing hub key")
                            return@post
                        }
                        val body = call.receiveText()
                        call.respondText("""{"agent":"$key","accepted":true,"echo":${Json.encodeToString(body)}}""")
                    }
                }
            }
        }.start(wait = true)
    }

    companion object {
        const val PORT = 8080
    }
}