package com.ridmark.agentbridgehub.core

/**
 * Builds the ready-to-paste "task brief" for one external agent.
 *
 * Where [ConnectionPackage] explains *how to connect*, this object explains *what to do*: the
 * identity of the agent/task, the current status and sequence number, the hub address, and the
 * exact loop the agent should run (poll or stream for work, post answers back). Everything is
 * plain human-readable text meant to be pasted into an agent application.
 *
 * Every line mirrors the real server contract implemented by
 * [com.ridmark.agentbridgehub.external.ExternalAgentServer] — the same `/agent/{id}` paths, the
 * same `hubKey` query parameter, the same status codes — so the pasted brief cannot make an
 * agent talk to an endpoint that does not exist. There is no WebSocket endpoint and none is
 * advertised here.
 *
 * The plaintext [hubKey] is passed in by the caller (read from
 * [com.ridmark.agentbridgehub.data.HubKeyStore]); this object never stores, logs or persists it.
 * When no key is available the brief is emitted without it and says so explicitly, instead of
 * pretending the agent is ready to connect.
 */
object AgentTaskBrief {

    /**
     * @param agentId   identity of the agent (the `/agent/{id}` path segment).
     * @param taskId    hub task id bound to the agent (see `OrchestratorBridge.taskIdFor`).
     * @param projectId project the task belongs to.
     * @param status    current status of the task row (`NONE` when nothing ran yet).
     * @param seq       last known sequence number of the task, or 0.
     * @param lanIp     LAN IPv4 address of the device running the hub, or `null` when there
     *                  is none (no Wi-Fi) — the brief then says so instead of advertising a
     *                  loopback address as if it were reachable from another device.
     * @param port      hub server port (default 8080).
     * @param hubKey    plaintext hub key, or `null`/blank when none is known on this device.
     */
    fun build(
        agentId: String,
        taskId: String,
        projectId: String,
        status: String,
        seq: Long,
        lanIp: String?,
        port: Int,
        hubKey: String?
    ): String {
        val detectedLan = lanIp?.takeIf { it.isNotBlank() }
        val lanBase = detectedLan?.let { "http://$it:$port" }
        val localBase = "http://127.0.0.1:$port"
        // LAN when it exists, otherwise the only address this device really has.
        val agentBase = "${lanBase ?: localBase}/agent/$agentId"
        val key = hubKey?.takeIf { it.isNotBlank() }
        val keyParam = key ?: KEY_PLACEHOLDER
        return buildString {
            appendLine("AgentBridge Hub — задача для агента")
            appendLine("===================================")
            appendLine()
            appendLine("Кому: агент $agentId (подключитесь к хабу и выполняйте задания ниже)")
            appendLine("agentId:  $agentId")
            appendLine("taskId:   $taskId")
            appendLine("projectId: $projectId")
            appendLine("Статус задачи: $status")
            appendLine("Последний seq: $seq")
            appendLine("Ключ доступа (hubKey): ${key ?: "НЕ НАЙДЕН НА УСТРОЙСТВЕ — подставьте вручную"}")
            appendLine()
            if (lanBase != null) {
                appendLine("Адрес хаба (LAN):      $lanBase")
            } else {
                appendLine("Адрес хаба (LAN):      НЕДОСТУПЕН")
                appendLine("  ВНИМАНИЕ: LAN-адрес недоступен: сервер запущен только на этом устройстве;")
                appendLine("  с другого устройства подключиться нельзя (нужен Wi-Fi в одной сети).")
            }
            appendLine("Адрес хаба (локально): $localBase")
            appendLine("Порт: $port · режим: long-polling и SSE. WebSocket не поддерживается.")
            appendLine()
            appendLine("Перед началом убедитесь, что сервер хаба запущен (раздел «Хаб» в приложении).")
            appendLine()
            appendLine("1. Регистрация (первый контакт):")
            appendLine("   GET $agentBase/card?hubKey=$keyParam")
            appendLine("   Первый вызов привязывает ваш ключ к agentId. Алиас параметра: hub_key.")
            appendLine()
            appendLine("2. Получение заданий:")
            appendLine("   вариант A) long-polling: GET $agentBase/poll?hubKey=$keyParam&timeout=25")
            appendLine("              timeout — 1..55 секунд (по умолчанию 25). Отсутствующий или")
            appendLine("              некорректный timeout трактуется как 25 секунд. Ответ — событие или")
            appendLine("              снимок {\"agent\",\"taskId\",\"status\",\"messages\",\"pending\"}.")
            appendLine("   вариант B) поток SSE:  GET $agentBase/sse?hubKey=$keyParam")
            appendLine("              События в формате `data: <json>`, keep-alive каждые 15 секунд.")
            appendLine()
            appendLine("3. Ответ агента:")
            appendLine("   POST $agentBase/messages?hubKey=$keyParam")
            appendLine("   Тело: {\"content\":\"текст ответа\"}")
            appendLine("   Ответ: 202 {\"accepted\":true,\"seq\":N,\"queued\":true}")
            appendLine("   История: GET $agentBase/messages?hubKey=$keyParam&limit=20")
            appendLine()
            appendLine("4. Тетрадь агента («единая нить») — что уже сделано и что осталось:")
            appendLine("   GET  $agentBase/memory?hubKey=$keyParam&limit=10")
            appendLine("   POST $agentBase/memory?hubKey=$keyParam")
            appendLine("   Тело: {\"kind\":\"note|summary|handoff\",\"content\":\"текст\"}")
            appendLine("   Записи только добавляются, хранятся до 500 штук.")
            appendLine("   Общая тетрадь группы: то же, но с {\"scope\":\"shared\",\"group\":\"grp-…\"} —")
            appendLine("   нужно состоять в группе и иметь право слова (не READ_ONLY).")
            appendLine("   Чтение отдаёт и личные записи, и записи ваших групп (поле scope/groupId).")
            appendLine()
            appendLine("Порядок работы: прочитать тетрадь (GET /memory), подключиться к /poll или /sse,")
            appendLine("выполнить полученное задание, отправить результат через POST /messages и дописать")
            appendLine("сводку (POST /memory, kind=summary), затем снова ждать событий.")
            appendLine()
            appendLine("Коды ответов:")
            appendLine("  400 — отсутствует или испорчен параметр key.")
            appendLine("  401 — невалидный hubKey или ключ не совпадает с привязанным к агенту.")
            appendLine("  403 — агент заблокирован оператором хаба.")
            appendLine("  404 — агент не зарегистрирован: сначала вызовите GET /card.")
            appendLine("  503 — база недоступна или хаб останавливается.")
            appendLine()
            appendLine("Важно: WebSocket не поддерживается — только long-polling (/poll) и SSE (/sse).")
            appendLine("Ключ всегда передаётся query-параметром hubKey.")
            if (key == null) {
                appendLine()
                appendLine("ВНИМАНИЕ: hubKey этого агента неизвестен (ключ не сохранён на устройстве).")
                appendLine("Вставьте ключ вручную вместо $KEY_PLACEHOLDER, иначе запросы получат 401.")
            }
            appendLine("Инструкция агенту (EN): Poll GET $agentBase/poll?hubKey=$keyParam for work, stream")
            append("GET $agentBase/sse?hubKey=$keyParam, and POST results to $agentBase/messages?hubKey=$keyParam ")
            append("as {\"content\":\"...\"}. Always send the hubKey query parameter. ")
            append("WebSocket is not supported.")
        }
    }

    /** Placeholder shown in place of a hub key that is not available on this device. */
    const val KEY_PLACEHOLDER = "<hubKey>"
}
