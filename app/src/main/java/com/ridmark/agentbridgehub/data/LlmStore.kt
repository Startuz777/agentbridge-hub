package com.ridmark.agentbridgehub.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * App-private settings of the optional in-app LLM auto-responder (Mode A).
 *
 * Everything lives in [SecretsManager] (an `EncryptedSharedPreferences` backed by the Android
 * Keystore), so API keys never reach the Room schema, the repository or the logs.
 *
 * Commit 34 replaced the single hard-coded configuration with a **list** of providers, the way a
 * model manager is normally organised: several entries, one of them active, each with its own
 * address, model, key and model settings. Commit 35 removed the second, confusing way of adding a
 * provider (a separate "model from another app" list) — the list below is the only place providers
 * are created, and whether a key is required follows from the address: a model on this phone is
 * reached at `127.0.0.1` and normally has no auth at all.
 *
 * Only **OpenAI-compatible** chat completions are wired: that single protocol covers every type
 * offered here and anything else that speaks `/chat/completions`. Types that need a different
 * protocol (Anthropic, Gemini) are deliberately absent rather than present and broken.
 */
object LlmStore {

    /** Endpoint family of the provider; every entry speaks the OpenAI-compatible protocol. */
    enum class Preset(
        val title: String,
        val baseUrl: String,
        val defaultModel: String,
        val hint: String
    ) {
        // A :free model on purpose: an OpenRouter key without credits answers 402 on every paid
        // model, which is exactly the trap a fresh install would fall into.
        OPENROUTER(
            "OpenRouter", "https://openrouter.ai/api/v1",
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            "Ключ из личного кабинета OpenRouter. Без кредитов работают только модели с «:free»."
        ),
        OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", "Ключ платный."),
        DEEPSEEK(
            "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat",
            "OpenAI-совместимый API."
        ),
        GROQ(
            "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile",
            "Быстрые модели, часть — бесплатно."
        ),
        CUSTOM(
            "Свой адрес", "", "",
            "Любой OpenAI-совместимый сервер: облако, ноутбук в той же сети или модель, " +
                "запущенная на этом телефоне (например http://127.0.0.1:11434/v1)."
        );

        companion object {
            /** Unknown ids fall back to [CUSTOM] instead of silently becoming a cloud preset. */
            fun fromId(id: String?): Preset = entries.firstOrNull { it.name == id } ?: CUSTOM
        }
    }

    /**
     * True when [baseUrl] points at this device. Such a provider needs no API key — a model served
     * by another app on the phone normally has no auth at all — and it is also the only case where
     * plain `http://` is allowed by the app's network security config.
     */
    fun isLoopback(baseUrl: String): Boolean {
        val url = baseUrl.trim().lowercase()
        return url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost") ||
            url.startsWith("https://127.0.0.1") || url.startsWith("https://localhost")
    }

    /**
     * One configured provider — the shape Minis uses for a provider instance: a label, a type, a
     * credential and the model settings the request is built from.
     *
     * [apiKey] is stored encrypted and only ever shown as a mask. The three model fields are what
     * the OpenAI-compatible request carries beyond the model id: the output budget, the sampling
     * temperature and the optional reasoning effort. They live on the provider (not globally)
     * because the useful values differ per model — a reasoning model needs a much larger budget
     * than a chat model, and that was a real failure before this commit.
     */
    data class Provider(
        val id: String,
        val title: String,
        val preset: Preset,
        val baseUrl: String,
        val model: String,
        val apiKey: String = "",
        val maxTokens: Int = DEFAULT_MAX_TOKENS,
        val temperature: Double = DEFAULT_TEMPERATURE,
        /** `""` = whatever the model does by default; otherwise `low`/`medium`/`high`. */
        val reasoning: String = ""
    ) {
        /** True when the address points at this device, so no key is required. */
        val isLocal: Boolean get() = isLoopback(baseUrl.trim().ifBlank { preset.baseUrl })
    }

    /** Everything the auto-responder needs for one chat completion request. */
    data class Config(
        val baseUrl: String,
        val model: String,
        val apiKey: String,
        val systemPrompt: String,
        val maxTokens: Int,
        val temperature: Double,
        val reasoning: String
    )

    /**
     * Who is supposed to answer an agent in this hub.
     *
     * [BUILTIN] is the in-app responder (Mode A): the phone itself calls the provider.
     * [APP] and [LAPTOP] mean an external agent answers — one running in another app on this
     * phone, or on a computer reached over Wi-Fi. In those two modes the app must **not** answer
     * on its own, otherwise a human message would get two different replies.
     */
    enum class ResponderMode { BUILTIN, APP, LAPTOP;
        companion object {
            fun fromId(id: String?): ResponderMode =
                entries.firstOrNull { it.name == id } ?: BUILTIN
        }
    }

    private const val K_ENABLED = "llm_enabled"
    private const val K_SYSTEM = "llm_system"
    private const val K_PROVIDERS = "llm_providers_json"
    private const val K_ACTIVE = "llm_active_provider"
    private const val K_RESPONDER = "llm_responder_mode"

    // The single-provider layout used before Commit 34; read once and migrated, never written.
    private const val K_LEGACY_PRESET = "llm_preset"
    private const val K_LEGACY_BASE_URL = "llm_base_url"
    private const val K_LEGACY_MODEL = "llm_model"
    private const val K_LEGACY_API_KEY = "llm_api_key"

    /** Output budget of a reply when the provider does not say otherwise. */
    const val DEFAULT_MAX_TOKENS = 800

    /** Sampling temperature when the provider does not say otherwise (the API's own default). */
    const val DEFAULT_TEMPERATURE = 0.7

    /** Effort levels offered for `reasoning_effort`; `""` (first) means "do not send it". */
    val REASONING_LEVELS = listOf("", "low", "medium", "high")

    /** Default system prompt; the user can override it in the auto-reply screen. */
    const val DEFAULT_SYSTEM_PROMPT =
        "Ты — агент в системе AgentBridge Hub. Отвечай по-русски, кратко и по делу."

    private fun bool(key: String, fallback: Boolean): Boolean =
        SecretsManager.getString(key)?.let { it == "1" } ?: fallback

    private fun setBool(key: String, value: Boolean) =
        SecretsManager.putString(key, if (value) "1" else "0")

    /** True when the user switched the auto-responder on. */
    fun enabled(): Boolean = bool(K_ENABLED, false)

    fun setEnabled(value: Boolean) = setBool(K_ENABLED, value)

    /** Which responder the user chose (built-in model, another app on the phone, a laptop). */
    fun responderMode(): ResponderMode =
        ResponderMode.fromId(SecretsManager.getString(K_RESPONDER))

    fun setResponderMode(mode: ResponderMode) =
        SecretsManager.putString(K_RESPONDER, mode.name)

    /**
     * True only when the in-app responder should actually run: switched on, set to [BUILTIN] and
     * pointed at a complete provider. The chat screens gate on this, so choosing an external
     * agent cannot produce a second, competing answer.
     */
    fun autoReplyActive(): Boolean =
        enabled() && responderMode() == ResponderMode.BUILTIN && config() != null

    fun systemPrompt(): String =
        SecretsManager.getString(K_SYSTEM)?.takeIf { it.isNotBlank() } ?: DEFAULT_SYSTEM_PROMPT

    fun setSystemPrompt(value: String) =
        SecretsManager.putString(K_SYSTEM, value.trim().ifBlank { DEFAULT_SYSTEM_PROMPT })

    // -------------------------------------------------------------- providers

    private fun newId(): String = "prov-" + UUID.randomUUID().toString().replace("-", "").take(8)

    /** Masked form of a key: `••••••abcd`. Empty string when no key is stored. */
    fun masked(apiKey: String): String {
        val key = apiKey.trim()
        if (key.isBlank()) return ""
        return "••••••" + if (key.length <= 4) key else key.takeLast(4)
    }

    private fun readRaw(): List<Provider> {
        val raw = SecretsManager.getString(K_PROVIDERS)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val o = array.optJSONObject(index) ?: return@mapNotNull null
                Provider(
                    id = o.optString("id").ifBlank { newId() },
                    title = o.optString("title"),
                    preset = Preset.fromId(o.optString("preset")),
                    baseUrl = o.optString("baseUrl"),
                    model = o.optString("model"),
                    apiKey = o.optString("apiKey"),
                    maxTokens = o.optInt("maxTokens", DEFAULT_MAX_TOKENS)
                        .takeIf { it > 0 } ?: DEFAULT_MAX_TOKENS,
                    temperature = o.optDouble("temperature", DEFAULT_TEMPERATURE)
                        .takeIf { !it.isNaN() } ?: DEFAULT_TEMPERATURE,
                    reasoning = o.optString("reasoning").takeIf { REASONING_LEVELS.contains(it) }
                        .orEmpty()
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeRaw(list: List<Provider>) {
        val array = JSONArray()
        list.forEach { provider ->
            array.put(
                JSONObject()
                    .put("id", provider.id)
                    .put("title", provider.title)
                    .put("preset", provider.preset.name)
                    .put("baseUrl", provider.baseUrl)
                    .put("model", provider.model)
                    .put("apiKey", provider.apiKey)
                    .put("maxTokens", provider.maxTokens)
                    .put("temperature", provider.temperature)
                    .put("reasoning", provider.reasoning)
            )
        }
        SecretsManager.putString(K_PROVIDERS, array.toString())
    }

    /**
     * The provider list.
     *
     * On the first read after the upgrade the pre-Commit-34 single configuration is turned into
     * one provider and stored, so an existing install keeps its key and model instead of silently
     * losing them.
     */
    fun providers(): List<Provider> {
        val stored = readRaw()
        if (stored.isNotEmpty()) return stored
        val legacy = legacyProvider() ?: return emptyList()
        writeRaw(listOf(legacy))
        setActive(legacy.id)
        return listOf(legacy)
    }

    private fun legacyProvider(): Provider? {
        val base = SecretsManager.getString(K_LEGACY_BASE_URL).orEmpty()
        val model = SecretsManager.getString(K_LEGACY_MODEL).orEmpty()
        val key = SecretsManager.getString(K_LEGACY_API_KEY).orEmpty()
        if (base.isBlank() && model.isBlank() && key.isBlank()) return null
        val preset = Preset.fromId(SecretsManager.getString(K_LEGACY_PRESET))
        return Provider(
            id = newId(),
            title = preset.title,
            preset = preset,
            baseUrl = base.ifBlank { preset.baseUrl },
            model = model.ifBlank { preset.defaultModel },
            apiKey = key
        )
    }

    fun provider(id: String?): Provider? =
        id?.let { wanted -> providers().firstOrNull { it.id == wanted } }

    fun activeId(): String? = SecretsManager.getString(K_ACTIVE)?.takeIf { it.isNotBlank() }

    fun setActive(id: String) = SecretsManager.putString(K_ACTIVE, id)

    /** The provider the responder uses: the selected one, or the first configured. */
    fun activeProvider(): Provider? {
        val all = providers()
        return all.firstOrNull { it.id == activeId() } ?: all.firstOrNull()
    }

    /** Adds a provider from a preset and returns it, so the caller can open its screen. */
    fun addProvider(preset: Preset, title: String? = null): Provider {
        val provider = Provider(
            id = newId(),
            title = title?.trim()?.takeIf { it.isNotBlank() } ?: preset.title,
            preset = preset,
            baseUrl = preset.baseUrl,
            model = preset.defaultModel,
            apiKey = ""
        )
        val all = providers().toMutableList()
        all.add(provider)
        writeRaw(all)
        if (activeId() == null) setActive(provider.id)
        return provider
    }

    /** Inserts or replaces [provider]; an existing entry keeps its position in the list. */
    fun saveProvider(provider: Provider) {
        val all = providers().toMutableList()
        val index = all.indexOfFirst { it.id == provider.id }
        if (index >= 0) all[index] = provider else all.add(provider)
        writeRaw(all)
    }

    fun removeProvider(id: String) {
        val rest = providers().filterNot { it.id == id }
        writeRaw(rest)
        if (activeId() == id) {
            SecretsManager.remove(K_ACTIVE)
            rest.firstOrNull()?.let { setActive(it.id) }
        }
    }

    /** Base URL actually used for [provider] (falls back to the preset's default). */
    fun effectiveBaseUrl(provider: Provider): String =
        provider.baseUrl.trim().ifBlank { provider.preset.baseUrl }.trim().trimEnd('/')

    /** Model actually used for [provider] (falls back to the preset's default). */
    fun effectiveModel(provider: Provider): String =
        provider.model.trim().ifBlank { provider.preset.defaultModel }.trim()

    /**
     * True when [provider] has everything a request needs.
     *
     * A local provider may have no key — a model served by another app on this phone normally has
     * no auth at all — while a cloud provider without a key would only answer 401.
     */
    fun isComplete(provider: Provider): Boolean =
        effectiveBaseUrl(provider).isNotBlank() && effectiveModel(provider).isNotBlank() &&
            (provider.isLocal || provider.apiKey.isNotBlank())

    /**
     * The effective configuration, or `null` when the responder cannot run yet. The caller turns
     * that into a user-facing reason with [missingReason].
     */
    fun config(): Config? {
        val provider = activeProvider() ?: return null
        if (!isComplete(provider)) return null
        return Config(
            baseUrl = effectiveBaseUrl(provider),
            model = effectiveModel(provider),
            apiKey = provider.apiKey.trim(),
            systemPrompt = systemPrompt(),
            maxTokens = provider.maxTokens,
            temperature = provider.temperature,
            reasoning = provider.reasoning
        )
    }

    /** Human-readable reason why [config] is `null`; empty when the configuration is complete. */
    fun missingReason(): String {
        if (providers().isEmpty()) return "не добавлен ни один провайдер"
        val provider = activeProvider() ?: return "не выбран активный провайдер"
        return when {
            effectiveBaseUrl(provider).isBlank() -> "не задан адрес провайдера"
            effectiveModel(provider).isBlank() -> "не задана модель"
            !provider.isLocal && provider.apiKey.isBlank() -> "не задан API-ключ"
            else -> ""
        }
    }
}
