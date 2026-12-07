package com.ridmark.agentbridgehub.network

/**
 * Provider types supported by AgentBridge Hub.
 */
enum class ProviderType(val displayName: String) {
    OPENROUTER, GEMINI, GROQ, NVIDIA_NIM, OPENAI, ANTHROPIC, DEEPSEEK, MISTRAL, CUSTOM
}
