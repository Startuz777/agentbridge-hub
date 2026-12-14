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
 * Ф1 wired all three protocol families the app promises: OpenAI-compatible `/chat/completions`,
 * Anthropic `/v1/messages` and Google `:generateContent` (see [com.ridmark.agentbridgehub.network.LlmProtocol]).
 * The wire is chosen from the preset, never guessed from the address.
 */
object LlmStore {

    /** Endpoint family of the provider; every entry speaks the OpenAI-compatible protocol. */
    enum class Preset(
        val title: String,
        val baseUrl: String,
        val defaultModel: String,
        val hint: String,
        val protocol: com.ridmark.agentbridgehub.network.LlmProtocol
    ) {
        // A :free model on purpose: an OpenRouter key without credits answers 402 on every paid
        // model, which is exactly the trap a fresh install would fall into.
        OPENROUTER(
            "OpenRouter", "https://openrouter.ai/api/v1",
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            "Ключ из личного кабинета OpenRouter. Без кредитов работают только модели с «:free».",
            com.ridmark.agentbridgehub.network.LlmProtocol.OPENAI
        ),
        OPENAI(
            "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", "Ключ платный.",
            com.ridmark.agentbridgehub.network.LlmProtocol.OPENAI
        ),
        DEEPSEEK(
            "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat",
            "OpenAI-совместимый API.",
            com.ridmark.agentbridgehub.network.LlmProtocol.OPENAI
        ),
        GROQ(
            "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile",
            "Быстрые модели, часть — бесплатно.",
            com.ridmark.agentbridgehub.network.LlmProtocol.OPENAI
        ),
        CUSTOM(
            "Свой адрес", "", "",
            "Любой OpenAI-совместимый сервер: облако, ноутбук в той же сети или модель, " +
                "запущенная на этом телефоне (например http://127.0.0.1:11434/v1).",
            com.ridmark.agentbridgehub.network.LlmProtocol.OPENAI
        ),
        ANTHROPIC(
            "Anthropic", "https://api.anthropic.com/v1", "claude-3-5-haiku-latest",
            "Ключ Anthropic. Протокол Messages: инструменты, история и роли — нативно.",
            com.ridmark.agentbridgehub.network.LlmProtocol.ANTHROPIC
        ),
        GOOGLE(
            "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.0-flash",
            "Ключ Google AI Studio. Протокол Gemini: functionCall/functionResponse.",
            com.ridmark.agentbridgehub.network.LlmProtocol.GOOGLE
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
        /** Wire protocol of the provider, derived from its preset — never stored separately. */
        val protocol: com.ridmark.agentbridgehub.network.LlmProtocol get() = preset.protocol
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
        val reasoning: String,
        /** Wire protocol id (`openai` / `anthropic` / `google`); absent means `openai`. */
        val protocol: String = "openai",
        /** Which provider record produced this config — used by per-key counters. */
        val providerId: String = ""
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
    /** Set once the pre-Commit-34 single configuration has been imported into the list. */
    private const val K_MIGRATED = "llm_providers_migrated"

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
        enabled() && responderMode() == ResponderMode.BUILTIN && responderConfigs().isNotEmpty()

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
        if (stored.isNotEmpty()) {
            // The list is already the source of truth, so the one-time legacy import can never
            // apply. Record that and drop the old keys — otherwise, once the user deletes every
            // provider, the empty list would fall through and re-import them.
            if (!bool(K_MIGRATED, false)) {
                setBool(K_MIGRATED, true)
                clearLegacy()
            }
            return stored
        }
        // The pre-Commit-34 single configuration is imported exactly once. Without this guard an
        // empty list — which is the normal state right after the user deletes the last provider —
        // would re-import the old keys and the deleted entry would come back from the dead.
        if (bool(K_MIGRATED, false)) return emptyList()
        setBool(K_MIGRATED, true)
        val legacy = legacyProvider() ?: return emptyList()
        writeRaw(listOf(legacy))
        setActive(legacy.id)
        clearLegacy()
        return listOf(legacy)
    }

    /**
     * Drops the pre-Commit-34 keys after they have been imported.
     *
     * They are only ever read for that one-time migration, so keeping them around serves no
     * purpose and is precisely what let a deleted provider reappear.
     */
    private fun clearLegacy() {
        SecretsManager.remove(K_LEGACY_PRESET)
        SecretsManager.remove(K_LEGACY_BASE_URL)
        SecretsManager.remove(K_LEGACY_MODEL)
        SecretsManager.remove(K_LEGACY_API_KEY)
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
        // A deleted account must not linger inside a group: a dangling id would make the group
        // count an entry that can never answer.
        val groups = readGroups()
        val cleaned = groups.map { group ->
            if (group.entryIds.contains(id)) group.copy(entryIds = group.entryIds - id) else group
        }
        if (cleaned != groups) writeGroups(cleaned)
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
     * The effective configuration of one provider, or `null` when it cannot run yet. The caller
     * turns that into a user-facing reason with [missingReason].
     */
    fun configOf(provider: Provider): Config? {
        if (!isComplete(provider)) return null
        return Config(
            baseUrl = effectiveBaseUrl(provider),
            model = effectiveModel(provider),
            apiKey = provider.apiKey.trim(),
            systemPrompt = systemPrompt(),
            maxTokens = provider.maxTokens,
            temperature = provider.temperature,
            reasoning = provider.reasoning,
            protocol = provider.preset.protocol.id,
            providerId = provider.id
        )
    }

    /**
     * Configuration of one provider by id — used by a `BUILTIN` agent bound to that provider.
     *
     * Returns `null` when the id is unknown or the provider is not complete (no key/model), which
     * makes the caller fall back to the active model instead of answering with nothing.
     */
    fun configOfId(providerId: String): Config? {
        if (providerId.isBlank()) return null
        return providers().firstOrNull { it.id == providerId }?.let { configOf(it) }
    }

    /** The single active provider's configuration; `null` when it is incomplete. */
    fun config(): Config? = activeProvider()?.let { configOf(it) }

    /** Human-readable reason why there is nothing to run; empty when the configuration is complete. */
    fun missingReason(): String {
        val group = activeGroup()
        if (group != null) {
            if (group.entryIds.isEmpty()) return "в группе «${group.name}» нет аккаунтов"
            if (groupConfigs(group).isEmpty()) return "в группе «${group.name}» нет готовых аккаунтов"
            return ""
        }
        if (providers().isEmpty()) return "не добавлен ни один провайдер"
        val provider = activeProvider() ?: return "не выбран активный провайдер"
        return when {
            effectiveBaseUrl(provider).isBlank() -> "не задан адрес провайдера"
            effectiveModel(provider).isBlank() -> "не задана модель"
            !provider.isLocal && provider.apiKey.isBlank() -> "не задан API-ключ"
            else -> ""
        }
    }

    // ------------------------------------------------------------- groups

    /**
     * How a group chooses one of its accounts for a single reply.
     *
     * [FALLBACK] keeps the order the user arranged: the first account is asked first, and the next
     * one is only tried when the previous failed. [LOAD_BALANCE] rotates, so several keys of the
     * same provider share the load, and the rest of the list still acts as a fallback.
     */
    enum class Strategy(val title: String, val hint: String) {
        FALLBACK(
            "По порядку",
            "Сначала первый аккаунт списка; следующий — только если предыдущий ответил ошибкой."
        ),
        LOAD_BALANCE(
            "По кругу",
            "Каждый следующий ответ уходит следующему аккаунту; остальные остаются запасными."
        );

        companion object {
            fun fromId(id: String?): Strategy = entries.firstOrNull { it.name == id } ?: FALLBACK
        }
    }

    /**
     * A named set of accounts that answer as one — several keys of the same provider, or accounts
     * of different providers, arranged in the order the user wants them tried.
     */
    data class ModelGroup(
        val id: String,
        val name: String,
        val entryIds: List<String>,
        val strategy: Strategy = Strategy.FALLBACK
    ) {
        /** One line for the lists: how many accounts and how they are picked. */
        fun summary(): String {
            if (entryIds.isEmpty()) return "нет аккаунтов · " + strategy.title
            val names = entryIds.mapNotNull { id ->
                provider(id)?.let { it.title.ifBlank { it.preset.title } }
            }
            return "аккаунтов: " + entryIds.size + " · " + strategy.title +
                if (names.isEmpty()) "" else " · " + names.joinToString(", ")
        }
    }

    private const val K_GROUPS = "llm_groups_json"
    private const val K_ACTIVE_GROUP = "llm_active_group"

    /** Round-robin cursor for [Strategy.LOAD_BALANCE]; lives for the process only. */
    private val rotation = java.util.concurrent.atomic.AtomicInteger(0)

    private fun newGroupId(): String =
        "grp-" + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun readGroups(): List<ModelGroup> {
        val raw = SecretsManager.getString(K_GROUPS)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val o = array.optJSONObject(index) ?: return@mapNotNull null
                val ids = o.optJSONArray("entries")?.let { entries ->
                    (0 until entries.length()).map { entries.optString(it) }
                }.orEmpty()
                ModelGroup(
                    id = o.optString("id").ifBlank { newGroupId() },
                    name = o.optString("name"),
                    entryIds = ids,
                    strategy = Strategy.fromId(o.optString("strategy"))
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeGroups(list: List<ModelGroup>) {
        val array = JSONArray()
        list.forEach { group ->
            val entries = JSONArray()
            group.entryIds.forEach { entries.put(it) }
            array.put(
                JSONObject()
                    .put("id", group.id)
                    .put("name", group.name)
                    .put("entries", entries)
                    .put("strategy", group.strategy.name)
            )
        }
        SecretsManager.putString(K_GROUPS, array.toString())
    }

    fun groups(): List<ModelGroup> = readGroups()

    /** Creates and stores an empty group, so the caller can open its screen right away. */
    fun newGroup(name: String? = null): ModelGroup {
        val group = ModelGroup(
            id = newGroupId(),
            name = name?.trim()?.ifBlank { null } ?: "Группа ${readGroups().size + 1}",
            entryIds = emptyList()
        )
        saveGroup(group)
        return group
    }

    fun group(id: String?): ModelGroup? =
        id?.let { wanted -> readGroups().firstOrNull { it.id == wanted } }

    fun saveGroup(group: ModelGroup) {
        val all = readGroups().toMutableList()
        val index = all.indexOfFirst { it.id == group.id }
        if (index >= 0) all[index] = group else all.add(group)
        writeGroups(all)
    }

    fun removeGroup(id: String) {
        writeGroups(readGroups().filterNot { it.id == id })
        if (activeGroupId() == id) SecretsManager.remove(K_ACTIVE_GROUP)
    }

    /** Group the responder answers through; `null` means "use the single active provider". */
    fun activeGroupId(): String? =
        SecretsManager.getString(K_ACTIVE_GROUP)?.takeIf { it.isNotBlank() }

    fun setActiveGroup(id: String?) {
        if (id.isNullOrBlank()) SecretsManager.remove(K_ACTIVE_GROUP)
        else SecretsManager.putString(K_ACTIVE_GROUP, id)
    }

    fun activeGroup(): ModelGroup? = group(activeGroupId())

    private fun groupConfigs(group: ModelGroup): List<Config> =
        group.entryIds.mapNotNull { provider(it) }.mapNotNull { configOf(it) }

    /**
     * Configurations to try for one reply, in order.
     *
     * No group selected -> the single active provider. A group -> its ready accounts, ordered by
     * its strategy. The caller walks the list and stops at the first answer, so a broken key in a
     * group of ten does not take the responder down with it.
     */
    fun responderConfigs(): List<Config> {
        val group = activeGroup() ?: return listOfNotNull(config())
        val ready = groupConfigs(group)
        if (ready.isEmpty() || group.strategy == Strategy.FALLBACK) return ready
        val start = (rotation.getAndIncrement() % ready.size + ready.size) % ready.size
        return listOf(ready[start]) + ready.filterIndexed { index, _ -> index != start }
    }
}
