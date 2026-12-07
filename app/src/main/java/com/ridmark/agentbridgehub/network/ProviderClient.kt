package com.ridmark.agentbridgehub.network

import kotlinx.coroutines.flow.Flow

interface ProviderClient {
    /** List available models for this provider. */
    suspend fun listModels(): List<ModelInfo>

    /** Send a chat completion request. */
    suspend fun chat(request: ChatRequest): ChatResponse

    /** Whether this provider is enabled. */
    val enabled: Boolean
}

/**
 * Provider configuration used to construct a client.
 */
data class ProviderConfig(
    val providerId: String,
    val baseUrl: String,
    val apiKey: String,
    val authType: String // "bearer" | "api_key" | "query"
)
