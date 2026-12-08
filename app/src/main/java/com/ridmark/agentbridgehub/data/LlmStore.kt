package com.ridmark.agentbridgehub.data

/**
 * App-private settings of the optional in-app LLM auto-responder (Mode A).
 *
 * Everything lives in [SecretsManager] (an `EncryptedSharedPreferences` backed by the Android
 * Keystore), so the API key never reaches the Room schema, the repository or the logs. Storing
 * the non-secret fields there too keeps the whole feature out of the database — no Room schema
 * change, therefore no migration.
 *
 * Only **OpenAI-compatible** chat completions are wired: that single protocol covers OpenAI,
 * OpenRouter, DeepSeek, Groq, Mistral, NVIDIA NIM, a local Ollama/LM Studio and anything else
 * that speaks `/chat/completions`.
 */
object LlmStore {

    /** Wire protocol of the provider. Only OpenAI-compatible endpoints are supported today. */
    enum class Preset(val title: String, val baseUrl: String, val defaultModel: String) {
        // A :free model on purpose: an OpenRouter key without credits answers 402 on every paid
        // model, which is exactly the trap a fresh install would fall into.
        OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "google/gemma-4-31b-it:free"),
        OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        GROQ("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
        OLLAMA("Ollama (локально)", "http://127.0.0.1:11434/v1", "llama3.1"),
        CUSTOM("Свой (OpenAI-совместимый)", "", "");

        companion object {
            fun fromId(id: String?): Preset =
                entries.firstOrNull { it.name == id } ?: OPENROUTER
        }
    }

    /** Everything the auto-responder needs for one chat completion request. */
    data class Config(
        val baseUrl: String,
        val model: String,
        val apiKey: String,
        val systemPrompt: String
    )

    private const val K_ENABLED = "llm_enabled"
    private const val K_PRESET = "llm_preset"
    private const val K_BASE_URL = "llm_base_url"
    private const val K_MODEL = "llm_model"
    private const val K_API_KEY = "llm_api_key"
    private const val K_SYSTEM = "llm_system"

    /** Default system prompt; the user can override it in «Настройки». */
    const val DEFAULT_SYSTEM_PROMPT =
        "Ты — агент в системе AgentBridge Hub. Отвечай по-русски, кратко и по делу."

    private fun bool(key: String, fallback: Boolean): Boolean =
        SecretsManager.getString(key)?.let { it == "1" } ?: fallback

    private fun setBool(key: String, value: Boolean) = SecretsManager.putString(key, if (value) "1" else "0")

    /** True when the user switched the auto-responder on. */
    fun enabled(): Boolean = bool(K_ENABLED, false)

    fun setEnabled(value: Boolean) = setBool(K_ENABLED, value)

    fun preset(): Preset = Preset.fromId(SecretsManager.getString(K_PRESET))

    fun setPreset(value: Preset) = SecretsManager.putString(K_PRESET, value.name)

    fun baseUrl(): String = SecretsManager.getString(K_BASE_URL).orEmpty()

    fun setBaseUrl(value: String) = SecretsManager.putString(K_BASE_URL, value.trim())

    fun model(): String = SecretsManager.getString(K_MODEL).orEmpty()

    fun setModel(value: String) = SecretsManager.putString(K_MODEL, value.trim())

    /** True when a key is stored. The key itself is never handed back to the UI. */
    fun hasApiKey(): Boolean = !SecretsManager.getString(K_API_KEY).isNullOrBlank()

    /** Masked form for display: `sk-…abcd`. Never exposes the whole key. */
    fun maskedApiKey(): String {
        val key = SecretsManager.getString(K_API_KEY).orEmpty()
        if (key.isBlank()) return ""
        val tail = if (key.length <= 4) key else key.takeLast(4)
        return "••••••" + tail
    }

    /** Replaces the stored key. A blank [value] means "keep the current one". */
    fun setApiKey(value: String?) {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return
        SecretsManager.putString(K_API_KEY, trimmed)
    }

    fun clearApiKey() = SecretsManager.remove(K_API_KEY)

    fun systemPrompt(): String =
        SecretsManager.getString(K_SYSTEM)?.takeIf { it.isNotBlank() } ?: DEFAULT_SYSTEM_PROMPT

    fun setSystemPrompt(value: String) =
        SecretsManager.putString(K_SYSTEM, value.trim().ifBlank { DEFAULT_SYSTEM_PROMPT })

    /** Saves the editable fields at once (used by the «Сохранить» button). */
    fun save(preset: Preset, baseUrl: String, model: String, apiKey: String?, systemPrompt: String) {
        setPreset(preset)
        setBaseUrl(baseUrl)
        setModel(model)
        setApiKey(apiKey)
        setSystemPrompt(systemPrompt)
    }

    /** Fills base URL/model from a preset, keeping anything the user already typed. */
    fun applyPreset(preset: Preset) {
        setPreset(preset)
        if (preset.baseUrl.isNotBlank()) setBaseUrl(preset.baseUrl)
        if (preset.defaultModel.isNotBlank()) setModel(preset.defaultModel)
    }

    /**
     * Base URL actually used: what the user typed, otherwise the selected preset's default.
     *
     * The fallback matters because the preset chip only fills the text fields when it is tapped:
     * a freshly installed app sits on OPENROUTER with empty fields, and without this the user
     * would have to guess the URL even though the app already knows it.
     */
    fun effectiveBaseUrl(): String = baseUrl().ifBlank { preset().baseUrl }.trim().trimEnd('/')

    /** Model actually used: what the user typed, otherwise the selected preset's default. */
    fun effectiveModel(): String = model().ifBlank { preset().defaultModel }.trim()

    /**
     * The effective configuration, or `null` when the auto-responder cannot run yet
     * (no API key at all, or a preset that provides neither URL nor model). The caller turns
     * that into a user-facing reason.
     */
    fun config(): Config? {
        val baseUrl = effectiveBaseUrl()
        val model = effectiveModel()
        val key = SecretsManager.getString(K_API_KEY).orEmpty()
        if (baseUrl.isBlank() || model.isBlank() || key.isBlank()) return null
        return Config(baseUrl = baseUrl, model = model, apiKey = key, systemPrompt = systemPrompt())
    }

    /** Human-readable reason why [config] is `null`; empty when the configuration is complete. */
    fun missingReason(): String = when {
        !hasApiKey() -> "не задан API-ключ"
        effectiveBaseUrl().isBlank() -> "не задан Base URL"
        effectiveModel().isBlank() -> "не задана модель"
        else -> ""
    }

    /**
     * Persists what the app would actually use, so the settings screen and the responder agree:
     * pressing «Сохранить» with untouched fields pins the preset defaults down.
     */
    fun persistEffective() {
        if (baseUrl().isBlank()) setBaseUrl(effectiveBaseUrl())
        if (model().isBlank()) setModel(effectiveModel())
    }
}
