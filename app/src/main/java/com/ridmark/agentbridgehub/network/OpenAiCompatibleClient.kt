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

    /**
     * A configured endpoint is usable even without a key: a model served by another app on this
     * phone (Ollama, LM Studio) normally has no auth at all, and a cloud provider without a key
     * will simply answer 401 with a readable message.
     */
    override val enabled: Boolean = config.baseUrl.isNotBlank()

    data class ModelsResponse(val data: List<ModelInfo>)

    /**
     * Model ids of the provider.
     *
     * A failure is thrown, never swallowed into an empty list: an empty list is indistinguishable
     * from "the provider answered with the wrong endpoint/key" and produces the useless
     * "провайдер вернул пустой список" in the picker instead of the real 403/429 reason.
     */
    override suspend fun listModels(): List<ModelInfo> {
        check(enabled) { "не задан адрес провайдера" }
        val response = httpClient.get(base() + "/models") {
            if (config.apiKey.isNotBlank()) header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException(describeFailure(response.status.value, body))
        }
        val parsed = runCatching {
            json.decodeFromString(ModelListResponse.serializer(), body)
        }.getOrNull() ?: throw IllegalStateException(
            "ответ не похож на список моделей: ${body.take(150)}"
        )
        return parsed.data.orEmpty()
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        check(enabled) { "не задан адрес провайдера" }
        val response = httpClient.post(base() + "/chat/completions") {
            if (config.apiKey.isNotBlank()) header("Authorization", "Bearer ${config.apiKey}")
            contentType(ContentType.Application.Json)
            // TextContent is an OutgoingContent, so ContentNegotiation passes it through
            // untouched — the body is exactly the JSON this class produced.
            setBody(TextContent(json.encodeToString(ChatRequest.serializer(), request), ContentType.Application.Json))
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException(describeFailure(response.status.value, body))
        }
        val parsed = json.decodeFromString(ChatResponse.serializer(), body)
        parsed.error?.let { throw IllegalStateException(describeError(it)) }
        return parsed
    }

    /**
     * Turns a provider error into one short, readable line.
     *
     * A raw body is hundreds of characters of nested JSON (OpenRouter wraps the upstream reason
     * inside `error.metadata.raw`), which is unreadable in a phone-sized status line. The two
     * statuses a user actually has to act on get an explicit hint: 429 on a `:free` model means
     * the shared free pool is busy (retry or pick another model), 402 means the account has no
     * credit for that model.
     */
    private fun describeFailure(status: Int, body: String): String {
        val error = runCatching {
            json.decodeFromString(ApiErrorEnvelope.serializer(), body).error
        }.getOrNull()
        val reason = error?.metadata?.raw ?: error?.message ?: body.take(200)
        val hint = when {
            status == 429 -> " — лимит запросов: у бесплатных моделей это либо суточный лимит " +
                "аккаунта OpenRouter, либо занятый общий пул — повторите позже или выберите другую"
            status == 402 -> " — модель платная: у ключа нет средств, выберите модель с «:free»"
            status == 401 || status == 403 -> " — ключ не принят: проверьте API-ключ"
            else -> ""
        }
        val provider = error?.metadata?.providerName?.let { " ($it)" }.orEmpty()
        return "HTTP $status$provider: ${reason.take(200)}$hint"
    }

    private fun describeError(error: ApiError): String {
        val reason = error.metadata?.raw ?: error.message ?: "провайдер вернул ошибку"
        return "провайдер: ${reason.take(200)}"
    }

    /** [config] base URL without a trailing slash, so `base + "/chat/completions"` is correct. */
    private fun base(): String = config.baseUrl.trim().trimEnd('/')
}
