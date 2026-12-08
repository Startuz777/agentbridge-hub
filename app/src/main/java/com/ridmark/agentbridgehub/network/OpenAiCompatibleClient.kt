package com.ridmark.agentbridgehub.network

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.Json

/**
 * Client for OpenAI-compatible endpoints (OpenAI, OpenRouter, DeepSeek, Groq, Mistral,
 * NVIDIA NIM, a local Ollama/LM Studio, or any custom `/chat/completions` server).
 *
 * Unlike a naive `Json.decodeFromString`, the parser is lenient: providers freely add
 * `object`, `created`, `system_fingerprint`, `finish_reason`, `prompt_tokens`… and a strict
 * decoder would throw on the very first real response. A non-2xx status, or an `error` object
 * inside a 200 body, is turned into an [IllegalStateException] carrying the provider message so
 * the UI can show something useful instead of a serialization stack trace.
 */
class OpenAiCompatibleClient(
    private val config: ProviderConfig,
    private val httpClient: HttpClient
) : ProviderClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = false
    }

    override val enabled: Boolean = config.apiKey.isNotBlank()

    data class ModelsResponse(val data: List<ModelInfo>)

    override suspend fun listModels(): List<ModelInfo> {
        if (!enabled) return emptyList()
        val body = httpClient.get(base() + "/models") {
            header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
        }.bodyAsText()
        return runCatching {
            json.decodeFromString(ModelListResponse.serializer(), body).data
        }.getOrNull().orEmpty()
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        check(enabled) { "не задан API-ключ провайдера" }
        val response = httpClient.post(base() + "/chat/completions") {
            header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
            // TextContent is an OutgoingContent, so ContentNegotiation passes it through
            // untouched — the body is exactly the JSON this class produced.
            setBody(TextContent(json.encodeToString(ChatRequest.serializer(), request), ContentType.Application.Json))
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("HTTP ${response.status.value}: ${body.take(400)}")
        }
        val parsed = json.decodeFromString(ChatResponse.serializer(), body)
        parsed.error?.message?.let { throw IllegalStateException(it) }
        return parsed
    }

    /** [config] base URL without a trailing slash, so `base + "/chat/completions"` is correct. */
    private fun base(): String = config.baseUrl.trim().trimEnd('/')
}
