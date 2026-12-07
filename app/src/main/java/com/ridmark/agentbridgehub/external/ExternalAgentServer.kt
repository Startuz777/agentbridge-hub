package com.ridmark.agentbridgehub.external

import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.serialization.json.Json

class ExternalAgentServer {

    fun start(port: Int = 8080) {
        embeddedServer(Netty, port = port) {
            routing {
                get("/health") {
                    call.respondText("ok")
                }
                route("/agent/{key}") {
                    get {
                        val key = call.parameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid hub key")
                        }
                        call.respond(HttpStatusCode.OK, ConnectionCard(
                            agentKey = key,
                            localUrl = "http://127.0.0.1:$port/agent/$key",
                            lanUrl = "http://127.0.0.1:$port/agent/$key",
                            token = "AGENTBRIDGE_${key.substring(0, Math.min(8, key.length))}",
                            sampleLongPollCurl = "curl -N 'http://127.0.0.1:$port/agent/$key/poll'",
                            sampleSseCurl = "curl -N 'http://127.0.0.1:$port/agent/$key/ssevents'",
                            sampleWsCurl = "ws://127.0.0.1:$port/agent/$key/ws",
                            systemInstruction = "External agent connected via hub key on port $port",
                            modeDescription = "Long-Polling / SSE / WebSocket — port $port"
                        ))
                    }
                    get("/poll") {
                        val key = call.parameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid hub key")
                        }
                        val sessionId = java.util.UUID.randomUUID().toString()
                        call.respond(HttpStatusCode.OK, Json.encodeToString(mapOf("sessionId" to sessionId)))
                    }
                    get("/ssevents") {
                        val key = call.parameters["key"] ?: return@get call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@get call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@get call.respond(401, "Invalid hub key")
                        }
                        call.respond(HttpStatusCode.OK, "sse stream placeholder")
                    }
                    post("/messages") {
                        val key = call.parameters["key"] ?: return@post call.respond(400, "Missing key")
                        val queryKey = call.queryParameters["key"] ?: return@post call.respond(401, "Missing query key")
                        if (!HubKeyAuth.isValidHubKey(queryKey)) {
                            return@post call.respond(401, "Invalid hub key")
                        }
                        val body = call.receiveText()
                        call.respond(HttpStatusCode.OK, "received: $body")
                    }
                }
            }
        }.start(wait = true)
    }
}