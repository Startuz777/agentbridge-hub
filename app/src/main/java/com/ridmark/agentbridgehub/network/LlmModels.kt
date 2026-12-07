package com.ridmark.agentbridgehub.network

import kotlinx.serialization.Serializable as kotlinxSerializable

@kotlinSerializable
data class ChatMessage(val role: String, val content: String)

@kotlinSerializable
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.0,
    val maxTokens: Int? = null
)

@kotlinSerializable
data class ChatChoice(val index: Int, val message: ChatMessage, val finishReason: String? = null)

@kotlinSerializable
data class ChatResponse(
    val id: String?,
    val model: String?,
    val choices: List<ChatChoice>?,
    val usage: Usage? = null
)

@kotlinSerializable
data class Usage(val promptTokens: Int? = null, val completionTokens: Int? = null, val totalTokens: Int? = null)

@kotlinSerializable
data class ModelInfo(val id: String, val provider: String, val contextWindow: Int? = null)

@kotlinSerializable
data class ModelListResponse(val data: List<ModelInfo>?)