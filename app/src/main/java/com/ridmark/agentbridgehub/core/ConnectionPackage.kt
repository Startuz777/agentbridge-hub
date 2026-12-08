package com.ridmark.agentbridgehub.core

/**
 * Builds the ready-to-paste "connection package" for one external agent.
 *
 * The output is a plain human-readable text (NOT JSON) that a user can drop straight into any
 * agent application. Every line mirrors the real server contract implemented by
 * [com.ridmark.agentbridgehub.external.ExternalAgentServer] — the same paths, the same
 * `hubKey` query parameter, the same status codes — so the pasted instructions cannot make an
 * agent talk to an endpoint that does not exist. There is no WebSocket endpoint and none is
 * advertised.
 *
 * The plaintext [hubKey] is passed in by the caller (read from
 * [com.ridmark.agentbridgehub.data.HubKeyStore]); this object never stores, logs or persists it.
 */
object ConnectionPackage {

    /**
     * @param agentId identity of the agent (the `/agent/{id}` path segment).
     * @param hubKey  plaintext hub key the agent must present as `?hubKey=`.
     * @param lanIp   LAN IPv4 address of the device running the hub (see `LanIpDetector`).
     * @param port    hub server port (see `HubServerRuntime.status.value.port`, default 8080).
     */
    fun build(agentId: String, hubKey: String, lanIp: String, port: Int): String {
        val lanBase = "http://$lanIp:$port"
        val localBase = "http://127.0.0.1:$port"
        val agentBase = "$lanBase/agent/$agentId"
        return buildString {
            appendLine("AgentBridge Hub — подключение агента")
            appendLine("=====================================")
            appendLine()
            appendLine("Идентификатор агента (agentId): $agentId")
            appendLine("Ключ доступа (hubKey):          $hubKey")
            appendLine("Адрес хаба (LAN):               $lanBase")
            appendLine("Адрес хаба (локально):          $localBase")
            appendLine("Порт: $port · режим: long-polling и SSE. WebSocket не поддерживается.")
            appendLine()
            appendLine("Перед подключением убедитесь, что сервер хаба запущен (раздел «Хаб» в приложении).")
            appendLine()
            appendLine("Эндпоинты (ключ всегда передаётся query-параметром hubKey):")
            appendLine("  1) GET  $agentBase/card?hubKey=$hubKey")
            appendLine("       Карточка агента. Первый вызов регистрирует агента.")
            appendLine("  2) POST $agentBase/register?hubKey=$hubKey")
            appendLine("       Явная регистрация (необязательна, если уже вызван /card).")
            appendLine("  3) GET  $agentBase/poll?hubKey=$hubKey&timeout=25")
            appendLine("       Long-polling: ожидание событий. timeout — 1..55 секунд (по умолчанию 25).")
            appendLine("  4) GET  $agentBase/sse?hubKey=$hubKey")
            appendLine("       SSE-поток событий. Keep-alive каждые 15 секунд.")
            appendLine("  5) GET  $agentBase/messages?hubKey=$hubKey&limit=20")
            appendLine("       История сообщений (limit 1..100).")
            appendLine("  6) POST $agentBase/messages?hubKey=$hubKey")
            appendLine("       Отправка сообщения агентом. Тело: {\"content\":\"текст\"}")
            appendLine("       Ответ: 202 {\"accepted\":true,\"seq\":N,\"queued\":true}")
            appendLine("  7) GET  $lanBase/health")
            appendLine("       Проверка доступности хаба и счётчиков.")
            appendLine()
            appendLine("Порядок работы:")
            appendLine("  1. Вызовите GET /card с вашим hubKey — агент зарегистрируется и привяжет ключ.")
            appendLine("  2. Получайте задачи: держите GET /sse или циклически вызывайте GET /poll?timeout=25.")
            appendLine("  3. Отвечайте через POST /messages с телом {\"content\":\"...\"}.")
            appendLine()
            appendLine("Коды ответов:")
            appendLine("  400 — отсутствует или испорчен параметр key.")
            appendLine("  401 — невалидный hubKey или ключ не совпадает с привязанным к агенту.")
            appendLine("  403 — агент заблокирован оператором хаба.")
            appendLine("  404 — агент не зарегистрирован: сначала вызовите GET /card.")
            appendLine("  503 — база недоступна или хаб останавливается.")
            appendLine()
            appendLine("Важно: WebSocket не поддерживается — только long-polling (/poll) и SSE (/sse).")
            appendLine("Инструкция агенту (EN): Poll GET $agentBase/poll?hubKey=$hubKey for tasks, stream")
            append("GET $agentBase/sse?hubKey=$hubKey, and POST messages to $agentBase/messages?hubKey=$hubKey. ")
            append("Always send the hubKey query parameter. WebSocket is not supported.")
        }
    }
}
