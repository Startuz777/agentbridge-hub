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
     * @param lanIp   LAN IPv4 address of the device running the hub (see `LanIpDetector`),
     *                or `null` when there is none (no Wi-Fi) — the package then says so
     *                explicitly instead of printing a loopback address as if it were LAN.
     * @param port    hub server port (see `HubServerRuntime.status.value.port`, default 8080).
     */
    fun build(agentId: String, hubKey: String, lanIp: String?, port: Int): String {
        val detectedLan = lanIp?.takeIf { it.isNotBlank() }
        val localBase = "http://127.0.0.1:$port"
        val lanBase = detectedLan?.let { "http://$it:$port" }
        // Endpoints stay reachable: they use the LAN address when it exists, otherwise the
        // only address this device really has (loopback) — plus an explicit warning below.
        val agentBase = "${lanBase ?: localBase}/agent/$agentId"
        return buildString {
            appendLine("AgentBridge Hub — подключение агента")
            appendLine("=====================================")
            appendLine()
            appendLine("Идентификатор агента (agentId): $agentId")
            appendLine("Ключ доступа (hubKey):          $hubKey")
            if (lanBase != null) {
                appendLine("Адрес хаба (LAN):               $lanBase")
            } else {
                appendLine("Адрес хаба (LAN):               НЕДОСТУПЕН")
                appendLine("  ВНИМАНИЕ: LAN-адрес недоступен: сервер запущен только на этом устройстве;")
                appendLine("  с другого устройства подключиться по этому адресу нельзя. На мобильном")
                appendLine("  интернете подключение с ноутбука невозможно — нужен Wi-Fi в одной сети.")
            }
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
            appendLine("       Отсутствующий или некорректный timeout трактуется как 25 секунд.")
            appendLine("  4) GET  $agentBase/sse?hubKey=$hubKey")
            appendLine("       SSE-поток событий. Keep-alive каждые 15 секунд.")
            appendLine("  5) GET  $agentBase/messages?hubKey=$hubKey&limit=20")
            appendLine("       История сообщений (limit 1..100).")
            appendLine("  6) POST $agentBase/messages?hubKey=$hubKey")
            appendLine("       Отправка сообщения агентом. Тело: {\"content\":\"текст\"}")
            appendLine("       Ответ: 202 {\"accepted\":true,\"seq\":N,\"queued\":true}")
            appendLine("  7) GET  $agentBase/memory?hubKey=$hubKey&limit=10")
            appendLine("       Тетрадь агента («единая нить»): записи от старых к новым (limit 1..100,")
            appendLine("       по умолчанию 10). Ответ: returned/total/truncated, список groups и")
            appendLine("       массив records; у каждой записи есть scope (private/shared) и groupId.")
            appendLine("  8) POST $agentBase/memory?hubKey=$hubKey")
            appendLine("       Дописать запись. Тело: {\"kind\":\"note|summary|handoff\",\"content\":\"текст\"}")
            appendLine("       Общая тетрадь группы: добавьте {\"scope\":\"shared\",\"group\":\"grp-…\"} —")
            appendLine("       писать может только участник группы с правом слова (не READ_ONLY).")
            appendLine("       Ответ: 202 {\"accepted\":true,\"seq\":N,\"scope\":\"private\",\"total\":M}")
            appendLine("       Записи только добавляются и не перезаписываются; хранится до 500 штук.")
            appendLine("  9) GET  ${lanBase ?: localBase}/health")
            appendLine("       Проверка доступности хаба и счётчиков.")
            appendLine()
            appendLine("Порядок работы:")
            appendLine("  1. Вызовите GET /card с вашим hubKey — агент зарегистрируется и привяжет ключ.")
            appendLine("  2. Прочитайте тетрадь: GET /memory — что уже сделано и что осталось.")
            appendLine("  3. Получайте задачи: держите GET /sse или циклически вызывайте GET /poll?timeout=25.")
            appendLine("  4. Отвечайте через POST /messages с телом {\"content\":\"...\"}.")
            appendLine("  5. В конце работы допишите сводку: POST /memory с {\"kind\":\"summary\",...}.")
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
