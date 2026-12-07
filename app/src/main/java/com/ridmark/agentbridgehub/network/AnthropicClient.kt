package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.json.Json

/**
 * Anthropic Messages API client (/v1/messages, x-api-key header).
 */
class AnthropicClient(
    private val config: ProviderConfig,
    private val httpClient: HttpClient
) : ProviderClient {

    override val enabled: Boolean = config.apiKey.isNotBlank()

    override suspend fun listModels(): List<ModelInfo> = emptyList() // Anthropic has no public list endpoint

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (!enabled) return ChatResponse(null, null, null, null)
        val body = httpClient.post(config.baseUrl + "/v1/messages") {
            header("x-api-key", config.apiKey)
            header("anthropic-version", "2023-06-01")
            contentType(ContentType.Application.Json)
            setBody(request)
        }.bodyAsText()
        return Json.decodeFromString<ChatResponse>(body) ?: ChatResponse(null, null, null, null)
    }
}