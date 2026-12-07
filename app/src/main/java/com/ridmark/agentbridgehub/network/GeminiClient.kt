package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.http.*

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
            val resp = httpClient.get(config.baseUrl + "/models") {
                header("x-goog-api-key", config.apiKey)
                contentType(ContentType.Application.Json)
            }.body<ModelListResponse>()
            resp?.data ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (!enabled) return ChatResponse(null, null, null, null, null)
        val resp = httpClient.post(config.baseUrl + "/models/" + request.model + ":generateContent") {
            header("x-goog-api-key", config.apiKey)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body<ChatResponse>() ?: ChatResponse(null, null, null, null, null)
        return resp
    }
}
