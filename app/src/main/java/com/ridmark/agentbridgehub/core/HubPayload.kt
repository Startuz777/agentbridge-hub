package com.ridmark.agentbridgehub.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Validation for the body of `POST /messages`.
 *
 * Accepted payloads:
 *  - a JSON object carrying a non-blank string in `content` (aliases: `text`, `message`);
 *  - non-blank plain text that is not a JSON object.
 *
 * Everything else returns `null`, which the route layer turns into `400 Bad Request`.
 */
object HubPayload {

    private val lenientJson = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    private val CONTENT_KEYS = listOf("content", "text", "message")

    /** Extracts the message text, or `null` when the payload is not acceptable. */
    fun extractContent(rawBody: String?): String? {
        val body = rawBody?.trim().orEmpty()
        if (body.isEmpty()) return null
        if (!body.startsWith("{")) return body

        val obj = runCatching { lenientJson.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return null
        for (key in CONTENT_KEYS) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return null
    }

    /** Optional sender override (`sender`/`from`); falls back to the agent key. */
    fun extractSender(rawBody: String?, fallback: String): String {
        val body = rawBody?.trim().orEmpty()
        if (!body.startsWith("{")) return fallback
        val obj = runCatching { lenientJson.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return fallback
        for (key in listOf("sender", "from")) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return fallback
    }
}
