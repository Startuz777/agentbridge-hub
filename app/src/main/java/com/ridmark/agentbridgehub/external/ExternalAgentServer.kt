package com.ridmark.agentbridgehub.external

import android.util.Log
import io.ktor.application.*
import io.ktor.http.*
import io.ktor.server.engine.netty.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.sse.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*

/** Default port for the embedded external-agent server. */
const val DEFAULT_PORT = 8080

/** Server instance reference (started once). */
private var serverInstance: io.ktor.server.netty.NettyServer? = null

/**
 * Starts the embedded Ktor server on the configured port (default 8080).
 * Binds to 127.0.0.1 (local) or 0.0.0.0 (LAN) depending on mode.
 * Routes: Long-Polling / SSE / WebSocket per agent key.
 */
fun startServer(mode: String = "local", port: Int = DEFAULT_PORT) {
    val bindAddress = when (mode) {
        "local" -> "127.0.0.1"
        "lan" -> "0.0.0.0"
        else -> "127.0.0.1"
    }

    serverInstance = NettyServer(
        builder = bindApplication {
            install(Routing) {
                /** Long-Polling endpoint: GET /agent/{key}/poll */
                route("/agent/{key}/poll") {
                    get {
                        val key = call.pathParameters["key"]
                        if (key == null) {
                            call.respond(HttpStatusCode.BadRequest)
                            return@get
                        }
                        if (!HubKeyAuth.isValidHubKey(call.queryParameters["key"] ?: "")) {
                            call.respond(HttpStatusCode.Unauthorized, "Invalid or missing hub key")
                            return@get
                        }
                        Log.d("ExternalAgentServer", "Long-poll: $key")
                        call.respondText(
                            "{\"type\":\"poll_ready\",\"agent\":\"$key\"}",
                            ContentType.Application.Json
                        )
                    }
                }

                /** SSE endpoint: GET /agent/{key}/ssevents */
                route("/agent/{key}/ssevents") {
                    get {
                        val key = call.pathParameters["key"]
                        if (key == null) {
                            call.respond(HttpStatusCode.BadRequest)
                            return@get
                        }
                        if (!HubKeyAuth.isValidHubKey(call.queryParameters["key"] ?: "")) {
                            call.respond(HttpStatusCode.Unauthorized, "Invalid or missing hub key")
                            return@get
                        }
                        Log.d("ExternalAgentServer", "SSE: $key")
                        call.respondSse {
                            sendEvent("init", "{\"type\":\"connected\",\"agent\":\"$key\"}")
                        }
                    }
                }

                /** WebSocket endpoint: GET /agent/{key}/ws */
                route("/agent/{key}/ws") {
                    webSocket {
                        val key = call.pathParameters["key"]
                        if (key == null) {
                            close(CloseReason(CloseReason.Codes.UnexpectedCondition, "Missing key"))
                            return@webSocket
                        }
                        if (!HubKeyAuth.isValidHubKey(call.queryParameters["key"] ?: "")) {
                            close(CloseReason(CloseReason.Codes.PolicyViolation, "Invalid hub key"))
                            return@webSocket
                        }
                        Log.d("ExternalAgentServer", "WS connected: $key")
                        incoming.forEach { frame ->
                            when (frame) {
                                is Frame.Text -> {
                                    val msg = frame.readText()
                                    Log.d("ExternalAgentServer", "WS msg from $key: $msg")
                                    send(Frame.Text("ACK: $msg"))
                                }
                                else -> Unit
                            }
                        }
                        Log.d("ExternalAgentServer", "WS closed: $key")
                    }
                }
            }
        }
    ).apply {
        port = port
        host = bindAddress
    })
}

/**
 * Stops the embedded server.
 */
fun stopServer() {
    serverInstance?.stop(wait = true)
    serverInstance = null
}

/**
 * Checks if server is running.
 */
fun isServerRunning(): Boolean = serverInstance != null

/**
 * Generates a ConnectionCard for a given agent key, with auto-detected LAN IP.
 */
fun generateConnectionCard(agentKey: String, mode: String = "local"): ConnectionCard {
    val localIp = "127.0.0.1"
    val lanIp = LanIpDetector.getLanIp() ?: "127.0.0.1"
    val port = DEFAULT_PORT
    val localUrl = "http://$localIp:$port/agent/$agentKey"
    val lanUrl = "http://$lanIp:$port/agent/$agentKey"
    val token = "AGENTBRIDGE_${agentKey.substring(0, Math.min(8, agentKey.length))}"

    return ConnectionCard(
        agentKey = agentKey,
        localUrl = localUrl,
        lanUrl = lanUrl,
        token = token,
        sampleLongPollCurl = "curl -N 'http://127.0.0.1:8080/agent/${agentKey}/poll'",
        sampleSseCurl = "curl -N 'http://127.0.0.1:8080/agent/${agentKey}/ssevents'",
        sampleWsCurl = "ws 'ws://127.0.0.1:8080/agent/${agentKey}/ws'",
        systemInstruction = "You are an external agent connected to AgentBridge Hub via hub key. " +
            "Receive messages via Long-Polling / SSE / WebSocket on port 8080. " +
            "Send responses POST http://127.0.0.1:8080/agent/$agentKey/messages",
        modeDescription = "Long-Polling / SSE / WebSocket — port $DEFAULT_PORT, mode: $mode"
    )
}

/**
 * Generates watcher scripts (Python, Shell, cURL) for connecting an external agent.
 */
fun generateWatcherScripts(agentKey: String, mode: String = "long-poll"): Map<String, String> {
    val base = "http://127.0.0.1:$DEFAULT_PORT/agent/$agentKey"
    val token = "AGENTBRIDGE_${agentKey.substring(0, Math.min(8, agentKey.length))}"
    return mapOf(
        "shell" -> """#!/bin/bash
set -e
while true; do
  resp=\$(curl -s -o /dev/null -w "%{http_code}" "$base/poll?key=$token")
  if [ "\$resp" = "200" ]; then
    curl -s "$base/poll?key=$token"
  fi
  sleep 2
done
""",
        "python" -> """#!/usr/bin/env python3
import time
import requests
import sys

BASE = "$base"
TOKEN = "$token"

while True:
    try:
        resp = requests.get(f"{BASE}/poll?key={TOKEN}", timeout=10)
        if resp.status_code == 200:
            print(resp.text)
        time.sleep(2)
    except KeyboardInterrupt:
        sys.exit(0)
    except Exception as e:
        print(f"Error: {e}")
        time.sleep(3)
""",
        "curl" -> """#!/bin/bash
# One-shot watcher: print first available message, then exit
resp=\$(curl -s "$base/poll?key=$token")
echo "Agent message: \$resp"
"""
    )
}