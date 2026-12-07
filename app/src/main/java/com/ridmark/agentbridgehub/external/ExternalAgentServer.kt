package com.ridmark.agentbridgehub.external

import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.plugins.websockets.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

class ExternalAgentServer {

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    fun start(port: Int = 8080) {
        embeddedServer(Netty, port = port) {
            routing {
                route("/agent/{key}") {
                    get {
                        val key = call.parameters["key"]?.value ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        call.respond(ConnectionCard(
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
                        val key = call.parameters["key"]?.value ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        val sessionId = java.util.UUID.randomUUID().toString()
                        call.respond(Json.encodeToString(PollResponse(sessionId)))
                    }
                    get("/ssevents") {
                        val key = call.parameters["key"]?.value ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing hub key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        call.respond {
                            while (true) {
                                delay(5000L)
                            }
                        }
                    }
                    ws("/ws") {
                        val key = call.parameters["key"]?.value ?: return@ws
                        val queryKey = call.queryParameters["key"] ?: return@ws
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@ws
                        }
                        // keep connection open
                    }
                    post("/messages") {
                        val key = call.parameters["key"]?.value ?: return@post call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@post call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@post call.respond(401, "Invalid or missing hub key")
                        }
                        val body = call.receiveText()
                        call.respond("received: $body")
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
