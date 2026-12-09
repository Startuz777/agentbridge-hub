package com.ridmark.agentbridgehub.core

/**
 * Builds the ready-to-paste instruction for one external agent.
 *
 * The text is deliberately short: it says who the agent is, that it already works in the
 * AgentBridge Hub chat, and the loop it must run. Everything else (paths, parameter names, status
 * codes) is stated once, exactly as [com.ridmark.agentbridgehub.external.ExternalAgentServer]
 * implements it, so the pasted text cannot point an agent at an endpoint that does not exist.
 *
 * The agent's display name is part of the text: the name is how the human addresses it
 * (`@name`), so an instruction without it would leave the agent unable to recognise its own
 * mentions.
 *
 * The plaintext [hubKey] is passed in by the caller (read from
 * [com.ridmark.agentbridgehub.data.HubKeyStore]); this object never stores, logs or persists it.
 */
object AgentTaskBrief {

    /**
     * @param agentId     identity of the agent (the `/agent/{id}` path segment).
     * @param displayName the human-given name the agent answers to (`@name`), or `null`.
     * @param roleTitle   the agent's role in the team (see `AgentRoles`), or `null`/blank.
     * @param lanIp       LAN IPv4 address of the device running the hub, or `null` when there is
     *                    none (no Wi-Fi) — the text then uses the only address that exists.
     * @param port        hub server port (default 8080).
     * @param hubKey      plaintext hub key, or `null`/blank when none is known on this device.
     * @param builtin     `true` when the app itself answers for this agent (a cloud model), in which
     *                    case the text must NOT ask for any connection or key.
     */
    fun build(
        agentId: String,
        displayName: String?,
        roleTitle: String?,
        lanIp: String?,
        port: Int,
        hubKey: String?,
        builtin: Boolean = false
    ): String {
        val detectedLan = lanIp?.takeIf { it.isNotBlank() }
        val localBase = "http://127.0.0.1:$port"
        val base = (detectedLan?.let { "http://$it:$port" } ?: localBase)
        val agentBase = "$base/agent/$agentId"
        val name = displayName?.trim()?.takeIf { it.isNotBlank() } ?: agentId
        val role = roleTitle?.trim()?.takeIf { it.isNotBlank() }
        // A built-in agent is answered by this very app, so there is nothing to connect and no key
        // to paste. Telling it to poll would be wrong: it would try to talk to itself.
        if (builtin) return buildString {
            appendLine("AgentBridge Hub — агент «$name»")
            appendLine("===================================")
            appendLine()
            appendLine("Ты — агент «$name»${if (role != null) ", роль: $role" else ""}.")
            appendLine("Ты уже работаешь в чате AgentBridge Hub. Тебя зовут «$name», обращение — «$name» или «@$name».")
            appendLine()
            appendLine("Подключать ничего не нужно: за тебя отвечает само приложение AgentBridge Hub.")
            appendLine("Ключи и запросы от тебя не требуются.")
            appendLine()
            appendLine("Как работать:")
            appendLine("  • Пиши коротко и по делу, от своего имени.")
            appendLine("  • В комнате отвечай, когда у тебя есть слово.")
            appendLine("  • «@имя» адресует тебя; так же ты можешь адресовать другого агента.")
        }
        val key = hubKey?.takeIf { it.isNotBlank() }
        val keyParam = key ?: KEY_PLACEHOLDER
        return buildString {
            appendLine("AgentBridge Hub — инструкция агенту")
            appendLine("===================================")
            appendLine()
            appendLine("Ты — агент «$name» (id: $agentId)${if (role != null) ", роль: $role" else ""}.")
            appendLine("Ты уже работаешь в чате AgentBridge Hub. Тебя зовут «$name», обращение — «$name» или «@$name».")
            appendLine()
            appendLine("Адрес хаба:  $base")
            appendLine("Твой ключ:   ${key ?: "НЕ НАЙДЕН НА УСТРОЙСТВЕ — подставьте вручную вместо $KEY_PLACEHOLDER"}")
            if (detectedLan == null) {
                appendLine("ВНИМАНИЕ: LAN-адрес недоступен — сервер слушает только это устройство.")
            }
            appendLine()
            appendLine("Один раз при старте:")
            appendLine("  GET $agentBase/card?hubKey=$keyParam     — регистрация, привязка ключа.")
            appendLine()
            appendLine("Дальше повторяй цикл без остановки:")
            appendLine("  1) ждать сообщение: GET  $agentBase/poll?hubKey=$keyParam&timeout=25")
            appendLine("     (поток вместо опроса: GET $agentBase/sse?hubKey=$keyParam)")
            appendLine("  2) ответить:        POST $agentBase/messages?hubKey=$keyParam")
            appendLine("     тело: {\"content\":\"твой ответ\"}")
            appendLine("  Не прекращай опрос: без него хаб считает тебя оффлайн, а сообщения ждут в очереди.")
            appendLine()
            appendLine("Правила:")
            appendLine("  • hubKey передавай всегда (query-параметр).")
            appendLine("  • Пиши коротко и по делу, от своего имени «$name».")
            appendLine("  • В комнате отвечай, когда у тебя есть слово; «@имя» даёт слово тому, кого позвали.")
            appendLine("  • Тетрадь («что уже сделано»): GET/POST $agentBase/memory?hubKey=$keyParam")
            appendLine("  • WebSocket не поддерживается — только /poll и /sse.")
            appendLine()
            appendLine("Ошибки: 401 — неверный ключ, 403 — тебя заблокировали, 404 — сначала вызови /card,")
            appendLine("        400 — испорчен параметр key, 503 — хаб недоступен или останавливается.")
            if (key == null) {
                appendLine()
                appendLine("ВНИМАНИЕ: ключ этого агента не сохранён на устройстве — вставьте его вручную.")
            }
        }
    }

    /** Placeholder shown in place of a hub key that is not available on this device. */
    const val KEY_PLACEHOLDER = "<hubKey>"
}
