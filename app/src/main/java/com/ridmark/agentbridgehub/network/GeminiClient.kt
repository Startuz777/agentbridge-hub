package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.json.Json

/**
 * Google Gemini API client (/v1beta/models, x-goog-api-key header).
 */
class GeminiClient(
    private val config: ProviderConfig,
    private val httpClient: HttpClient
) : ProviderClient {

    override val enabled: Boolean = config.apiKey.isNotBlank()

    override suspend fun listModels(): List<ModelInfo> {
        if (!enabled) return emptyList()
        return try {
            val body = httpClient.get(config.baseUrl + "/models") {
                header("x-goog-api-key", config.apiKey)
                contentType(ContentType.Application.Json)
            }.bodyAsText()
            val resp = Json.decodeFromString<ModelListResponse>(body)
            resp.data ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (!enabled) return ChatResponse(null, null, null, null)
        val body = httpClient.post(config.baseUrl + "/models/" + request.model + ":generateContent") {
            header("x-goog-api-key", config.apiKey)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.bodyAsText()
        return Json.decodeFromString<ChatResponse>(body) ?: ChatResponse(null, null, null, null)
    }
}