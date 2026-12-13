package com.ridmark.agentbridgehub.network

/**
 * Wire protocol a provider speaks.
 *
 * The hub used to support one protocol only (OpenAI-compatible). Ф1 adds the two other families
 * that clients expect from a real agent workspace, and keeps the choice **explicit**: a provider
 * carries its protocol, and the client is picked from it — never guessed from the address.
 */
enum class LlmProtocol(val id: String, val title: String) {
    OPENAI("openai", "OpenAI-совместимый"),
    ANTHROPIC("anthropic", "Anthropic Messages"),
    GOOGLE("google", "Google Gemini");

    companion object {
        /** Unknown or empty ids fall back to the OpenAI-compatible wire. */
        fun fromId(id: String?): LlmProtocol =
            entries.firstOrNull { it.id == id?.trim() } ?: OPENAI
    }
}
