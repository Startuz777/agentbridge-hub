package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Client for OpenAI-compatible endpoints (OpenRouter, Groq, NVIDIA NIM, OpenAI, DeepSeek, Mistral, custom).
 */
class OpenAiCompatibleClient(
    private val config: ProviderConfig,
    private val httpClient: HttpClient
) : ProviderClient {

    override val enabled: Boolean = config.apiKey.isNotBlank()

    @Serializable
    data class ModelsResponse(val data: List<ModelInfo>)

    override suspend fun listModels(): List<ModelInfo> {
        if (!enabled) return emptyList()
        val response = httpClient.get(config.baseUrl + "/models") {
            header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
        }.body<ModelsResponse>()
        return response?.data ?: emptyList()
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (!enabled) return ChatResponse(null, null, null, null, null)
        val response = httpClient.post(config.baseUrl + "/chat/completions") {
            header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body<ChatResponse>()
        return response ?: ChatResponse(null, null, null, null, null)
    }
}
