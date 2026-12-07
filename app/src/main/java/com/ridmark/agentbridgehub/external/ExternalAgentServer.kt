package com.ridmark.agentbridgehub.external

import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.request.parameters
import io.ktor.server.response.respond
import io.ktor.server.plugins.websockets.ws
import io.ktor.server.plugins.websockets.execute
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable
import java.net.InetAddress

class ExternalAgentServer(applicationContext: ApplicationContext) {

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    fun start(port: Int = 8080) {
        embeddedServer(Netty, port = port) {
            routing {
                route("/agent/{key}") {
                    get {
                        val key = call.parameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.parameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        call.respond(HttpStatusCode.OK, ConnectionCard(
                            agentKey = key,
                            localUrl = "http://127.0.0.1:$port/agent/$key",
                            lanUrl = "http://$lanIp:$port/agent/$key",
                            token = "AGENTBRIDGE_${key.substring(0, Math.min(8, key.length))}",
                            sampleLongPollCurl = "curl -N 'http://127.0.0.1:$port/agent/$key/poll'",
                            sampleSseCurl = "curl -N 'http://127.0.0.1:$port/agent/$key/ssevents'",
                            sampleWsCurl = "ws://127.0.0.1:$port/agent/$key/ws",
                            systemInstruction = "You are an external agent connected to AgentBridge Hub via hub key. Receive via Long-Polling / SSE / WebSocket on port $port.",
                            modeDescription = "Long-Polling / SSE / WebSocket — port $port"
                        ))
                    }
                    get("/poll") {
                        val key = call.parameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.parameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        val sessionId = java.util.UUID.randomUUID().toString()
                        call.respond(HttpStatusCode.OK, Json.encodeToString(PollResponse(sessionId)))
                    }
                    get("/ssevents") {
                        val key = call.parameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.parameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        call.respond(HttpStatusCode.OK) {
                            while (true) {
                                delay(5000L)
                            }
                        }
                    }
                    ws("/ws") {
                        val key = call.parameters["key"] ?: return@ws call.close(4001, "Missing key")
                        if (!HubKeyAuth.isValidHubKey(call.parameters["key"] ?: "")) {
                            return@ws call.close(4001, "Invalid hub key")
                        }
                        call.execute {
                            incoming.receive() {
                                println("WS incoming message from $key: $it")
                                outgoing.send("ACK: $it")
                            }
                        }
                    }
                    post("/messages") {
                        val key = call.parameters["key"] ?: return@post call.respond(400, "Missing key")
                        if (!HubKeyAuth.isValidHubKey(call.parameters["key"] ?: "")) {
                            return@post call.respond(401, "Invalid or missing hub key")
                        }
                        val body = call.receiveText()
                        call.respond(HttpStatusCode.OK, "received: $body")
                    }
                }
            }
        }.start(wait = true)
    }

    companion object {
        @Serializable
        data class PollResponse(val sessionId: String)
    }
}
