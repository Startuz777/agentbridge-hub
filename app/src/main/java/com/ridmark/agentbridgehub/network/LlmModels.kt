package com.ridmark.agentbridgehub.network

import kotlinx.serialization.Serializable as kotlinxSerializable

@kotlinxSerializable
data class ChatMessage(val role: String, val content: String)

@kotlinxSerializable
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.0,
    val maxTokens: Int? = null
)

@kotlinxSerializable
data class ChatChoice(val index: Int, val message: ChatMessage, val finishReason: String? = null)

@kotlinxSerializable
data class ChatResponse(
    val id: String?,
    val model: String?,
    val choices: List<ChatChoice>?,
    val usage: Usage? = null
)

@kotlinxSerializable
data class Usage(val promptTokens: Int? = null, val completionTokens: Int? = null, val totalTokens: Int? = null)

@kotlinxSerializable
data class ModelInfo(val id: String, val provider: String, val contextWindow: Int? = null)

@kotlinxSerializable
data class ModelListResponse(val data: List<ModelInfo>?)