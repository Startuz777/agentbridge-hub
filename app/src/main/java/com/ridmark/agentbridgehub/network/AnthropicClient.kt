package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.http.*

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
        if (!enabled) return ChatResponse(null, null, null, null, null)
        val resp = httpClient.post(config.baseUrl + "/v1/messages") {
            header("x-api-key", config.apiKey)
            header("anthropic-version", "2023-06-01")
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body<ChatResponse>() ?: ChatResponse(null, null, null, null, null)
        return resp
    }
}
