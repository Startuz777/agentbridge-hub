package com.ridmark.agentbridgehub.network

/**
 * Provider types supported by AgentBridge Hub.
 */
enum class ProviderType(val displayName: String) {
    OPENROUTER("OpenRouter"),
    GEMINI("Gemini"),
    GROQ("Groq"),
    NVIDIA_NIM("NVIDIA NIM"),
    OPENAI("OpenAI"),
    ANTHROPIC("Anthropic"),
    DEEPSEEK("DeepSeek"),
    MISTRAL("Mistral"),
    CUSTOM("Custom")
}