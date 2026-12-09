package com.ridmark.agentbridgehub.core

/**
 * Builds the ready-to-paste connection package for one external agent.
 *
 * Short on purpose: it identifies the agent (name, id, role), gives the address and the key, and
 * states the loop the agent must run. Every path mirrors the real server contract implemented by
 * [com.ridmark.agentbridgehub.external.ExternalAgentServer], so the pasted text cannot point an
 * agent at an endpoint that does not exist.
 *
 * The plaintext [hubKey] is passed in by the caller (read from
 * [com.ridmark.agentbridgehub.data.HubKeyStore]); this object never stores, logs or persists it.
 */
object ConnectionPackage {

    /**
     * @param agentId     identity of the agent (the `/agent/{id}` path segment).
     * @param displayName the human-given name the agent answers to (`@name`), or `null`.
     * @param roleTitle   the agent's role in the team (see `AgentRoles`), or `null`/blank.
     * @param hubKey      plaintext hub key the agent must present as `?hubKey=`.
     * @param lanIp       LAN IPv4 address of the device running the hub, or `null` when there is
     *                    none (no Wi-Fi) — the package then uses the only address that exists.
     * @param port        hub server port (default 8080).
     * @param builtin     `true` when the app itself answers for this agent (a cloud model), in which
     *                    case the package must NOT ask for any connection or key.
     */
    fun build(
        agentId: String,
        displayName: String?,
        roleTitle: String?,
        hubKey: String,
        lanIp: String?,
        port: Int,
        builtin: Boolean = false
    ): String {
        val detectedLan = lanIp?.takeIf { it.isNotBlank() }
        val localBase = "http://127.0.0.1:$port"
        val base = detectedLan?.let { "http://$it:$port" } ?: localBase
        val agentBase = "$base/agent/$agentId"
        val name = displayName?.trim()?.takeIf { it.isNotBlank() } ?: agentId
        val role = roleTitle?.trim()?.takeIf { it.isNotBlank() }
        // Nothing to connect: this agent is answered by the app itself. Handing out a key and
        // polling instructions would only make it talk to itself.
        if (builtin) return buildString {
            appendLine("AgentBridge Hub — агент «$name»")
            appendLine("===================================")
            appendLine()
            appendLine("Ты — агент «$name»${if (role != null) ", роль: $role" else ""}.")
            appendLine("Ты уже работаешь в чате AgentBridge Hub. Тебя зовут «$name», обращение — «$name» или «@$name».")
            appendLine()
            appendLine("Подключать ничего не нужно: за тебя отвечает само приложение AgentBridge Hub.")
            appendLine("Ни ключа, ни запросов к хабу от тебя не требуется.")
            appendLine()
            appendLine("Как работать:")
            appendLine("  • Пиши коротко и по делу, от своего имени.")
            appendLine("  • В комнате отвечай, когда у тебя есть слово.")
            appendLine("  • «@имя» адресует тебя; так же ты можешь адресовать другого агента.")
        }
        return buildString {
            appendLine("AgentBridge Hub — подключение агента")
            appendLine("====================================")
            appendLine()
            appendLine("Ты — агент «$name» (id: $agentId)${if (role != null) ", роль: $role" else ""}.")
            appendLine("Ты уже работаешь в чате AgentBridge Hub. Тебя зовут «$name», обращение — «$name» или «@$name».")
            appendLine()
            appendLine("Адрес хаба:  $base")
            appendLine("Твой ключ:   $hubKey")
            if (detectedLan == null) {
                appendLine("ВНИМАНИЕ: LAN-адрес недоступен — сервер слушает только это устройство,")
                appendLine("с другого устройства подключиться нельзя (нужен Wi-Fi в одной сети).")
            }
            appendLine()
            appendLine("Один раз при старте:")
            appendLine("  GET $agentBase/card?hubKey=$hubKey     — регистрация, привязка ключа.")
            appendLine()
            appendLine("Дальше повторяй цикл без остановки:")
            appendLine("  1) ждать сообщение: GET  $agentBase/poll?hubKey=$hubKey&timeout=25")
            appendLine("     (поток вместо опроса: GET $agentBase/sse?hubKey=$hubKey)")
            appendLine("  2) ответить:        POST $agentBase/messages?hubKey=$hubKey")
            appendLine("     тело: {\"content\":\"твой ответ\"}  → 202 {\"accepted\":true,\"seq\":N}")
            appendLine("  Не прекращай опрос: без него хаб считает тебя оффлайн, а сообщения ждут в очереди.")
            appendLine()
            appendLine("Правила:")
            appendLine("  • hubKey передавай всегда (query-параметр).")
            appendLine("  • Пиши коротко и по делу, от своего имени «$name».")
            appendLine("  • В комнате отвечай, когда у тебя есть слово; «@имя» даёт слово тому, кого позвали.")
            appendLine("  • Тетрадь («что уже сделано»): GET/POST $agentBase/memory?hubKey=$hubKey")
            appendLine("  • История: GET $agentBase/messages?hubKey=$hubKey&limit=20")
            appendLine("  • WebSocket не поддерживается — только /poll и /sse.")
            appendLine()
            appendLine("Ошибки: 401 — неверный ключ, 403 — тебя заблокировали, 404 — сначала вызови /card,")
            appendLine("        400 — испорчен параметр key, 503 — хаб недоступен или останавливается.")
        }
    }
}
