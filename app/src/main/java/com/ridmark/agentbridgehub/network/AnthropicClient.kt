package com.ridmark.agentbridgehub.network

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Client for the Anthropic **Messages** API (`POST /v1/messages`).
 *
 * The hub protocol is OpenAI-shaped internally ([ChatRequest]/[ChatResponse]); this class is the
 * adapter: it maps the common messages to Anthropic's content blocks (including `tool_use` /
 * `tool_result`) and maps the answer back into the same [ChatResponse] the rest of the app reads.
 * That way the runtime loop is written once and every protocol goes through it.
 *
 * The key is sent in `x-api-key`, never in the URL, and the version header is fixed — Anthropic
 * rejects requests without it.
 */
class AnthropicClient(
    private val config: ProviderConfig,
    private val httpClient: HttpClient
) : ProviderClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = false
    }

    private val base: String get() = config.baseUrl.trim().trimEnd('/')

    override val enabled: Boolean get() = base.isNotBlank() && config.apiKey.isNotBlank()

    override suspend fun listModels(): List<ModelInfo> {
        if (!enabled) return emptyList()
        val response = httpClient.get("$base/models") {
            header("x-api-key", config.apiKey)
            header("anthropic-version", API_VERSION)
        }
        if (!response.status.isSuccess()) return emptyList()
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()).jsonObject }
            .getOrDefault(JsonObject(emptyMap()))
        return root["data"]?.jsonArray?.mapNotNull { item ->
            val id = item.jsonObject["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            ModelInfo(id = id, provider = "anthropic")
        } ?: emptyList()
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (base.isBlank()) throw IllegalStateException("не задан адрес провайдера")
        if (config.apiKey.isBlank()) throw IllegalStateException("не задан ключ Anthropic")
        val body = buildJsonObject {
            put("model", request.model)
            put("max_tokens", request.maxTokens ?: DEFAULT_MAX_TOKENS)
            request.temperature?.let { if (it > 0.0) put("temperature", it) }
            val system = request.messages
                .filter { it.role == "system" }
                .mapNotNull { it.content?.takeIf { text -> text.isNotBlank() } }
                .joinToString("\n\n")
            if (system.isNotBlank()) put("system", system)
            put("messages", anthropicMessages(request.messages))
            request.tools?.takeIf { it.isNotEmpty() }?.let { tools ->
                put("tools", buildJsonArray {
                    tools.forEach { tool ->
                        add(buildJsonObject {
                            put("name", tool.function.name)
                            put("description", tool.function.description)
                            put("input_schema", tool.function.parameters)
                        })
                    }
                })
                put("tool_choice", buildJsonObject { put("type", "auto") })
            }
        }
        val response = httpClient.post("$base/messages") {
            header("x-api-key", config.apiKey)
            header("anthropic-version", API_VERSION)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Anthropic ${response.status.value}: ${errorText(text)}")
        }
        return parseResponse(text)
    }

    /**
     * Common messages → Anthropic content blocks.
     *
     * Consecutive messages with the same role are merged: Anthropic requires alternating turns,
     * while the hub happily appends two user lines in a row (a room can do that), and a `tool`
     * result always travels as a *user* message with a `tool_result` block.
     */
    private fun anthropicMessages(messages: List<ChatMessage>): JsonArray {
        val merged = mutableListOf<Pair<String, MutableList<JsonElement>>>()
        fun push(role: String, block: JsonElement) {
            val last = merged.lastOrNull()
            if (last != null && last.first == role) last.second.add(block)
            else merged.add(role to mutableListOf(block))
        }
        messages.filter { it.role != "system" }.forEach { message ->
            when (message.role) {
                "tool" -> push("user", buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", message.toolCallId.orEmpty())
                    put("content", message.content.orEmpty())
                })
                "assistant" -> {
                    message.content?.takeIf { it.isNotBlank() }?.let { text ->
                        push("assistant", buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        })
                    }
                    message.toolCalls?.forEach { call ->
                        push("assistant", buildJsonObject {
                            put("type", "tool_use")
                            put("id", call.id)
                            put("name", call.function.name)
                            put("input", arguments(call.function.arguments))
                        })
                    }
                }
                else -> push("user", buildJsonObject {
                    put("type", "text")
                    put("text", message.content.orEmpty())
                })
            }
        }
        val out = mutableListOf<JsonElement>()
        merged.forEach { (role, blocks) ->
            out.add(buildJsonObject {
                put("role", role)
                put("content", JsonArray(blocks.toList()))
            })
        }
        return JsonArray(out)
    }

    /** Arguments arrive as text; Anthropic wants an object, so a broken payload is wrapped, not dropped. */
    private fun arguments(raw: String): JsonElement =
        runCatching { json.parseToJsonElement(raw.ifBlank { "{}" }) }.getOrNull()
            ?: buildJsonObject { put("raw", raw.take(400)) }

    private fun parseResponse(text: String): ChatResponse {
        val root = json.parseToJsonElement(text).jsonObject
        root["error"]?.let { error ->
            val message = error.jsonObject["message"]?.jsonPrimitive?.contentOrNull
            throw IllegalStateException("Anthropic: ${message ?: error.toString()}")
        }
        val blocks = root["content"]?.jsonArray ?: JsonArray(emptyList())
        val textOut = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        blocks.forEach { block ->
            val obj = block.jsonObject
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> textOut.append(obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                "tool_use" -> calls.add(
                    ToolCall(
                        id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        type = "function",
                        function = FunctionCall(
                            name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            arguments = (obj["input"] ?: JsonObject(emptyMap())).toString()
                        )
                    )
                )
            }
        }
        val usage = root["usage"]?.jsonObject
        val prompt = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: 0
        val completion = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull ?: 0
        return ChatResponse(
            choices = listOf(
                ChatChoice(
                    index = 0,
                    message = ChatMessage(
                        role = "assistant",
                        content = textOut.toString().ifBlank { null },
                        toolCalls = calls.ifEmpty { null }
                    ),
                    finishReason = root["stop_reason"]?.jsonPrimitive?.contentOrNull
                )
            ),
            usage = Usage(
                promptTokens = prompt,
                completionTokens = completion,
                totalTokens = prompt + completion
            )
        )
    }

    private fun errorText(body: String): String =
        runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject }
            .getOrNull()
            ?.get("message")?.jsonPrimitive?.contentOrNull
            ?: body.take(300)

    private companion object {
        const val API_VERSION = "2023-06-01"
        /** Anthropic requires a budget; 1 024 is the documented minimum for a usable answer. */
        const val DEFAULT_MAX_TOKENS = 1024
    }
}
