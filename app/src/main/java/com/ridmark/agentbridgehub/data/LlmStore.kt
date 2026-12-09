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
 * address, model and key. [Preset.kind] separates the two situations the user meets — a cloud
 * service that needs a key (OpenRouter, OpenAI, DeepSeek, Groq) and a model served by another app
 * **on this phone** (Ollama, LM Studio), which normally has no auth at all.
 *
 * Only **OpenAI-compatible** chat completions are wired: that single protocol covers all of the
 * above and anything else that speaks `/chat/completions`.
 */
object LlmStore {

    /** Where the model actually runs — decides the wording and whether a key is required. */
    enum class Kind { CLOUD, LOCAL }

    /** Wire protocol of the provider. Only OpenAI-compatible endpoints are supported today. */
    enum class Preset(
        val title: String,
        val kind: Kind,
        val baseUrl: String,
        val defaultModel: String,
        val hint: String
    ) {
        // A :free model on purpose: an OpenRouter key without credits answers 402 on every paid
        // model, which is exactly the trap a fresh install would fall into.
        OPENROUTER(
            "OpenRouter", Kind.CLOUD, "https://openrouter.ai/api/v1",
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            "Ключ из личного кабинета OpenRouter. Без кредитов работают только модели с «:free»."
        ),
        OPENAI("OpenAI", Kind.CLOUD, "https://api.openai.com/v1", "gpt-4o-mini", "Ключ платный."),
        DEEPSEEK(
            "DeepSeek", Kind.CLOUD, "https://api.deepseek.com/v1", "deepseek-chat",
            "OpenAI-совместимый API."
        ),
        GROQ(
            "Groq", Kind.CLOUD, "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile",
            "Быстрые модели, часть — бесплатно."
        ),
        OLLAMA(
            "Ollama на телефоне", Kind.LOCAL, "http://127.0.0.1:11434/v1", "llama3.1",
            "Модель запущена в другом приложении на этом же телефоне. Ключ обычно не нужен."
        ),
        LM_STUDIO(
            "LM Studio / другое приложение", Kind.LOCAL, "http://127.0.0.1:1234/v1", "",
            "Любое приложение на этом телефоне, отдающее OpenAI-совместимый /chat/completions."
        ),
        CUSTOM(
            "Свой адрес", Kind.CLOUD, "", "",
            "Любой OpenAI-совместимый сервер: адрес, модель и ключ вводятся вручную."
        );

        companion object {
            /** Unknown ids fall back to [CUSTOM] instead of silently becoming a cloud preset. */
            fun fromId(id: String?): Preset = entries.firstOrNull { it.name == id } ?: CUSTOM
        }
    }

    /** One configured provider. [apiKey] is stored encrypted and only ever shown as a mask. */
    data class Provider(
        val id: String,
        val title: String,
        val preset: Preset,
        val baseUrl: String,
        val model: String,
        val apiKey: String = ""
    ) {
        val kind: Kind get() = preset.kind
        val isLocal: Boolean get() = kind == Kind.LOCAL
    }

    /** Everything the auto-responder needs for one chat completion request. */
    data class Config(
        val baseUrl: String,
        val model: String,
        val apiKey: String,
        val systemPrompt: String
    )

    private const val K_ENABLED = "llm_enabled"
    private const val K_SYSTEM = "llm_system"
    private const val K_PROVIDERS = "llm_providers_json"
    private const val K_ACTIVE = "llm_active_provider"

    // The single-provider layout used before Commit 34; read once and migrated, never written.
    private const val K_LEGACY_PRESET = "llm_preset"
    private const val K_LEGACY_BASE_URL = "llm_base_url"
    private const val K_LEGACY_MODEL = "llm_model"
    private const val K_LEGACY_API_KEY = "llm_api_key"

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
                    apiKey = o.optString("apiKey")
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
            systemPrompt = systemPrompt()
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
