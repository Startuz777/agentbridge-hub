package com.ridmark.agentbridgehub.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Wire models of the OpenAI-compatible chat completions API.
 *
 * Every field that the API spells differently from Kotlin carries an explicit [SerialName], and
 * every field a provider may omit is optional: real responses contain `object`, `created`,
 * `system_fingerprint`, `finish_reason`, `prompt_tokens` and friends, so the parser must be
 * lenient (see the `Json` instance in [OpenAiCompatibleClient]).
 */
@Serializable
data class ChatMessage(val role: String, val content: String)

@Serializable
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.7,
    @SerialName("max_tokens") val maxTokens: Int? = null
)

@Serializable
data class ChatChoice(
    val index: Int = 0,
    val message: ChatMessage,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
data class ChatResponse(
    val id: String? = null,
    val model: String? = null,
    val choices: List<ChatChoice>? = null,
    val usage: Usage? = null,
    /** Set instead of `choices` when the provider rejects the request (HTTP 200 + error body). */
    val error: ApiError? = null
)

@Serializable
data class ApiError(
    val message: String? = null,
    val type: String? = null,
    /** OpenRouter puts the real, human-readable reason here (and in [ApiErrorMetadata.raw]). */
    val metadata: ApiErrorMetadata? = null
)

@Serializable
data class ApiErrorMetadata(
    /** Free-text upstream reason, e.g. "… is temporarily rate-limited upstream". */
    val raw: String? = null,
    @SerialName("provider_name") val providerName: String? = null,
    @SerialName("provider_error_code") val providerErrorCode: String? = null
)

/** Envelope of a provider error body: `{"error": {…}}`. */
@Serializable
data class ApiErrorEnvelope(val error: ApiError? = null)

@Serializable
data class Usage(
    @SerialName("prompt_tokens") val promptTokens: Int? = null,
    @SerialName("completion_tokens") val completionTokens: Int? = null,
    @SerialName("total_tokens") val totalTokens: Int? = null
)

@Serializable
data class ModelInfo(
    val id: String,
    val provider: String = "",
    @SerialName("context_length") val contextWindow: Int? = null
)

@Serializable
data class ModelListResponse(val data: List<ModelInfo>? = null)
