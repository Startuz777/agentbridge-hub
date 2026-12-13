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
 * Client for Google **Gemini** (`POST /v1beta/models/{model}:generateContent`).
 *
 * Gemini has no message ids for function calls and no `tools`/`tool_calls` shape; the adapter
 * converts the common hub messages to `contents` with `functionCall`/`functionResponse` parts and
 * back. Ids are generated locally (`call_1`, `call_2`) so the runtime loop can pair a result with
 * its call exactly as it does for the other protocols.
 *
 * The key travels in `x-goog-api-key`, not in the URL, so it cannot end up in a log line that
 * prints the request address.
 */
class GeminiClient(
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
            header("x-goog-api-key", config.apiKey)
        }
        if (!response.status.isSuccess()) return emptyList()
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()).jsonObject }
            .getOrDefault(JsonObject(emptyMap()))
        return root["models"]?.jsonArray?.mapNotNull { item ->
            val name = item.jsonObject["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            ModelInfo(id = name.removePrefix("models/"), provider = "google")
        } ?: emptyList()
    }

    override suspend fun chat(request: ChatRequest): ChatResponse {
        if (base.isBlank()) throw IllegalStateException("не задан адрес провайдера")
        if (config.apiKey.isBlank()) throw IllegalStateException("не задан ключ Gemini")
        if (request.model.isBlank()) throw IllegalStateException("не задана модель")
        val body = buildJsonObject {
            val system = request.messages
                .filter { it.role == "system" }
                .mapNotNull { it.content?.takeIf { text -> text.isNotBlank() } }
                .joinToString("\n\n")
            if (system.isNotBlank()) {
                put("system_instruction", buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) })
                })
            }
            put("contents", geminiContents(request.messages))
            request.tools?.takeIf { it.isNotEmpty() }?.let { tools ->
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            tools.forEach { tool ->
                                add(buildJsonObject {
                                    put("name", tool.function.name)
                                    put("description", tool.function.description)
                                    put("parameters", tool.function.parameters)
                                })
                            }
                        })
                    })
                })
            }
            put("generationConfig", buildJsonObject {
                request.temperature?.let { put("temperature", it) }
                request.maxTokens?.let { put("maxOutputTokens", it) }
            })
        }
        val response = httpClient.post("$base/models/${request.model}:generateContent") {
            header("x-goog-api-key", config.apiKey)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Gemini ${response.status.value}: ${errorText(text)}")
        }
        return parseResponse(text)
    }

    /**
     * Common messages → Gemini `contents`.
     *
     * A `tool` message becomes a `functionResponse` part on a *user* turn, an assistant turn with
     * calls becomes a `model` turn with `functionCall` parts, and consecutive turns with the same
     * role are merged (Gemini is stricter about turn shape than an OpenAI endpoint).
     */
    private fun geminiContents(messages: List<ChatMessage>): JsonArray {
        val merged = mutableListOf<Pair<String, MutableList<JsonElement>>>()
        fun push(role: String, part: JsonElement) {
            val last = merged.lastOrNull()
            if (last != null && last.first == role) last.second.add(part)
            else merged.add(role to mutableListOf(part))
        }
        messages.filter { it.role != "system" }.forEach { message ->
            when (message.role) {
                "tool" -> push("user", buildJsonObject {
                    put("functionResponse", buildJsonObject {
                        put("name", message.name.orEmpty().ifBlank { "tool" })
                        put("response", buildJsonObject {
                            put("result", message.content.orEmpty())
                        })
                    })
                })
                "assistant" -> {
                    message.content?.takeIf { it.isNotBlank() }?.let { text ->
                        push("model", buildJsonObject { put("text", text) })
                    }
                    message.toolCalls?.forEach { call ->
                        push("model", buildJsonObject {
                            put("functionCall", buildJsonObject {
                                put("name", call.function.name)
                                put("args", arguments(call.function.arguments))
                            })
                        })
                    }
                }
                else -> push("user", buildJsonObject {
                    put("text", message.content.orEmpty())
                })
            }
        }
        val out = mutableListOf<JsonElement>()
        merged.forEach { (role, parts) ->
            out.add(buildJsonObject {
                put("role", role)
                put("parts", JsonArray(parts.toList()))
            })
        }
        return JsonArray(out)
    }

    private fun arguments(raw: String): JsonElement =
        runCatching { json.parseToJsonElement(raw.ifBlank { "{}" }) }.getOrNull()
            ?: buildJsonObject { put("raw", raw.take(400)) }

    private fun parseResponse(text: String): ChatResponse {
        val root = json.parseToJsonElement(text).jsonObject
        root["error"]?.let { error ->
            val message = error.jsonObject["message"]?.jsonPrimitive?.contentOrNull
            throw IllegalStateException("Gemini: ${message ?: error.toString()}")
        }
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
        val parts = candidate?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?: JsonArray(emptyList())
        val textOut = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        parts.forEachIndexed { index, part ->
            val obj = part.jsonObject
            obj["text"]?.jsonPrimitive?.contentOrNull?.let { textOut.append(it) }
            val functionCall = obj["functionCall"]?.jsonObject
            if (functionCall != null) {
                calls.add(
                    ToolCall(
                        id = "call_${index + 1}",
                        type = "function",
                        function = FunctionCall(
                            name = functionCall["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            arguments = (functionCall["args"] ?: JsonObject(emptyMap())).toString()
                        )
                    )
                )
            }
        }
        val usage = root["usageMetadata"]?.jsonObject
        val prompt = usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull ?: 0
        val completion = usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull ?: 0
        val total = usage?.get("totalTokenCount")?.jsonPrimitive?.intOrNull ?: (prompt + completion)
        return ChatResponse(
            choices = listOf(
                ChatChoice(
                    index = 0,
                    message = ChatMessage(
                        role = "assistant",
                        content = textOut.toString().ifBlank { null },
                        toolCalls = calls.ifEmpty { null }
                    ),
                    finishReason = candidate?.get("finishReason")?.jsonPrimitive?.contentOrNull
                )
            ),
            usage = Usage(
                promptTokens = prompt,
                completionTokens = completion,
                totalTokens = total
            )
        )
    }

    private fun errorText(body: String): String =
        runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject }
            .getOrNull()
            ?.get("message")?.jsonPrimitive?.contentOrNull
            ?: body.take(300)
}
