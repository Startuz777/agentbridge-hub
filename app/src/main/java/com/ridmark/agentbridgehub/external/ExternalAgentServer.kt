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

class ExternalAgentServer(applicationContext: ApplicationContext) {

    private val lanIp: String = LanIpDetector.getLanIp() ?: "127.0.0.1"

    fun start(port: Int = 8080) {
        embeddedServer(Netty, port = port) {
            routing {
                route("/agent/{key}") {
                    get {
                        val key = call.pathParameters["key"] ?: return@get call.respond(400, "Missing key")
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
                        val key = call.pathParameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid or missing hub key")
                        }
                        val sessionId = java.util.UUID.randomUUID().toString()
                        call.respond(Json.encodeToString(PollResponse(sessionId)))
                    }
                    get("/ssevents") {
                        val key = call.pathParameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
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
                        val key = call.pathParameters["key"] ?: return@ws call.close(4001, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@ws call.close(4001, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@ws call.close(4001, "Invalid hub key")
                        }
                        val incoming = this.incoming
                        val outgoing = this.outgoing
                        launch {
                            incoming.receive() {
                                println("WS incoming message from $key: $it")
                                outgoing.send("ACK: $it")
                            }
                        }
                    }
                    post("/messages") {
                        val key = call.pathParameters["key"] ?: return@post call.respond(400, "Missing key")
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
