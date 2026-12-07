package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.response.bodyAsString
import io.ktor.http.*
import kotlinx.serialization.json.Json

/**
 * Client for OpenAI-compatible endpoints (OpenRouter, Groq, NVIDIA NIM, OpenAI, DeepSeek, Mistral, custom).
 */
class OpenAiCompatibleClient(
    private val config: ProviderConfig,
    private val httpClient: HttpClient
) : ProviderClient {

    override val enabled: Boolean = config.apiKey.isNotBlank()

    data class ModelsResponse(val data: List<ModelInfo>)

    override suspend fun listModels(): List<ModelInfo> {
        if (!enabled) return emptyList()
        val body = httpClient.get(config.baseUrl + "/models") {
            header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
        }.bodyAsString()
        val response = Json.decodeFromString<ModelsResponse>(body)
        return response.data ?: emptyList()
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (!enabled) return ChatResponse(null, null, null, null)
        val body = httpClient.post(config.baseUrl + "/chat/completions") {
            header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
            setBody(request)
        }.bodyAsString()
        return Json.decodeFromString<ChatResponse>(body) ?: ChatResponse(null, null, null, null)
    }
}