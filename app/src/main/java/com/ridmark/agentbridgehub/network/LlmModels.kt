package com.ridmark.agentbridgehub.network

data class ChatMessage(val role: String, val content: String)

data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.0,
    val maxTokens: Int? = null
)

data class ChatChoice(val index: Int, val message: ChatMessage, val finishReason: String? = null)

data class ChatResponse(
    val id: String?,
    val model: String?,
    val choices: List<ChatChoice>?,
    val usage: Usage? = null
)

data class Usage(val promptTokens: Int? = null, val completionTokens: Int? = null, val totalTokens: Int? = null)

data class ModelInfo(val id: String, val provider: String, val contextWindow: Int? = null)

data class ModelListResponse(val data: List<ModelInfo>?)
