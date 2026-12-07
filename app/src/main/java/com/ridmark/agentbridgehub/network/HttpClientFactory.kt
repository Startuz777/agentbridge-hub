package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.logging.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.Json

/**
 * Factory for creating a configured Ktor HttpClient.
 * Uses OkHttp engine with default timeouts (avoids internal field access).
 * ContentNegotiation with kotlinx JSON.
 */
object HttpClientFactory {
    fun create(): HttpClient = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                isLenient = true
                encodeDefaults = true
                prettyPrint = false
            })
        }
        install(Logging) {
            level = LogLevel.INFO
            logger = Logger.ANDROID
        }
    }
}