package com.ridmark.agentbridgehub.network

import com.ridmark.agentbridgehub.data.LlmStore
import io.ktor.client.HttpClient

/**
 * Picks the client for a provider from its **declared protocol**.
 *
 * Four call sites used to construct [OpenAiCompatibleClient] directly, which made a provider's
 * protocol an implicit assumption. Now the choice happens here once: the same [ChatRequest] goes
 * in and the same [ChatResponse] comes out, so the runtime loop, token accounting and the chat
 * screen never learn which wire was used.
 */
object LlmClient {

    fun create(provider: ProviderConfig, httpClient: HttpClient, protocol: String): ProviderClient =
        when (LlmProtocol.fromId(protocol)) {
            LlmProtocol.ANTHROPIC -> AnthropicClient(provider, httpClient)
            LlmProtocol.GOOGLE -> GeminiClient(provider, httpClient)
            LlmProtocol.OPENAI -> OpenAiCompatibleClient(provider, httpClient)
        }

    /** Same, for a saved [LlmStore.Config] — the shape the auto-responder and the chat use. */
    fun create(config: LlmStore.Config, httpClient: HttpClient): ProviderClient {
        val protocol = LlmProtocol.fromId(config.protocol)
        return create(
            providerId = "hub-" + protocol.id,
            baseUrl = config.baseUrl,
            apiKey = config.apiKey,
            authType = if (protocol == LlmProtocol.OPENAI) "bearer" else "api_key",
            httpClient = httpClient,
            protocol = protocol.id
        )
    }

    /** Explicit variant without a `Config`, for the «Проверить» probe on an unsaved provider. */
    fun create(
        providerId: String,
        baseUrl: String,
        apiKey: String,
        authType: String,
        httpClient: HttpClient,
        protocol: String
    ): ProviderClient = create(
        ProviderConfig(providerId = providerId, baseUrl = baseUrl, apiKey = apiKey, authType = authType),
        httpClient,
        protocol
    )
}
