package com.ridmark.agentbridgehub.data

/**
 * Redacts secrets (API keys, tokens) before logging or UI display.
 * Shows only the last 4 characters; everything else masked with X.
 * Never exposes raw secret material to logs or the UI.
 */
object SecretRedactor {
    fun redact(value: String?): String? = if (value == null || value.isEmpty()) value else {
        val len = value.length
        if (len <= 4) "****" else "X".repeat(len - 4) + value.substring(len - 4)
    }

    fun redactIn(text: String?): String? {
        val prefix = Regex("sk-[A-Za-z0-9]{20,}") // OpenRouter-style keys
        return text?.replace(prefix) { "X".repeat(it.value.length - 4) + it.value.substring(it.value.length - 4) }
    }
}