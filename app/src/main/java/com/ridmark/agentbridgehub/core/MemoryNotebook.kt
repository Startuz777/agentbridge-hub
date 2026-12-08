package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.SecretRedactor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Validation and limits of an agent notebook («единая нить») — the memory an agent reachable by its
 * hub key keeps between sessions.
 *
 * The hub is only the *store*: it hands a notebook back and appends to it. Continuity is the
 * agent's own protocol (read the notebook before working, append a summary after), and nothing
 * here can force a foreign agent to follow it — that is a limit of the design, not of the code.
 */
object MemoryNotebook {

    /** How many records a read returns when the caller does not ask for a size. */
    const val DEFAULT_LIMIT = 10

    /** Hard cap for one read, so a client cannot pull a whole notebook by accident. */
    const val MAX_LIMIT = 100

    /** Per-notebook retention: once it is exceeded the oldest records are dropped (DROP_OLDEST). */
    const val KEEP = 500

    /** Longest single record accepted; a longer body is rejected, not silently truncated. */
    const val MAX_CONTENT = 4000

    /** Personal notebook: readable and writable only with the owner's hub key. */
    const val SCOPE_PRIVATE = "private"

    /** Record kinds the protocol recognises; an unknown kind is rejected instead of guessed. */
    val KINDS = setOf("note", "summary", "handoff")

    /**
     * Stated in every read so the store documents itself. The human-or-agent summary is deliberate:
     * the hub cannot summarise, only the caller can.
     */
    const val PROTOCOL_NOTE =
        "Тетрадь только хранится хабом: прочитайте её перед работой и допишите сводку " +
            "(kind=summary) после. Секреты в тетрадь не пишутся."

    private const val DEFAULT_KIND = "note"

    private val lenientJson = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    /** A validated, already redacted record, ready to be stored. */
    data class Draft(val kind: String, val content: String)

    /**
     * Parses the body of `POST /agent/{key}/memory`.
     *
     * Accepts a JSON object carrying a non-blank `content` (aliases `text`/`note`) plus an optional
     * `kind`, or non-blank plain text, which is stored as a plain `note`. Returns `null` for
     * anything the route layer must answer with `400 invalid_payload`.
     */
    fun parse(rawBody: String?): Draft? {
        val body = rawBody?.trim().orEmpty()
        if (body.isEmpty()) return null
        if (!body.startsWith("{")) return validate(DEFAULT_KIND, body)

        val obj = runCatching { lenientJson.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return null

        var content = ""
        for (key in listOf("content", "text", "note")) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrEmpty()) {
                content = value
                break
            }
        }
        val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            .ifEmpty { DEFAULT_KIND }
        return validate(kind, content)
    }

    /** Normalises a requested `limit`; a missing or malformed value falls back to [DEFAULT_LIMIT]. */
    fun limit(raw: String?): Int = raw?.toIntOrNull()?.coerceIn(1, MAX_LIMIT) ?: DEFAULT_LIMIT

    private fun validate(kind: String, content: String): Draft? {
        if (kind !in KINDS) return null
        if (content.isEmpty() || content.length > MAX_CONTENT) return null
        // Secrets never reach a notebook in the clear, not even as a masked tail of themselves.
        return Draft(kind, SecretRedactor.redactIn(content).orEmpty())
    }
}
