package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.core.tasks.TaskService
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.PlannerPrefs

/**
 * Внутренний планировщик (Ф4): просроченное расписание ставит на доску задачу и запускает
 * агента с текстом расписания.
 *
 * Живёт на тике foreground-службы хаба — без системных будильников, поэтому работает, пока
 * служба жива. Каждый запуск оставляет след в двух местах: карточку на доске (с историей
 * переходов) и сообщение в переписке агента, на которое агент отвечает обычным циклом
 * с инструментами.
 */
object Planner {

    /** Порог, чтобы служба не молотила DataStore чаще, чем раз в минуту. */
    private const val MIN_GAP_MS = 55_000L

    @Volatile
    private var lastTick = 0L

    suspend fun tick(db: AppDatabase, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastTick < MIN_GAP_MS) return
        lastTick = now

        val due = runCatching { PlannerPrefs.due(now) }.getOrDefault(emptyList())
        val bridge = runCatching {
            AgentBridgeHubApplication.getInstance()?.let { OrchestratorBridge(it.database()) }
        }.getOrNull()
        if (bridge == null) {
            HubLog.warn("planner", "оркестратор недоступен — расписания ждут")
            return
        }

        // Ожидание внешних участников комнат проверяется на том же тике (Ф4.2): иначе тикать
        // пришлось бы вторым таймером в службе.
        runCatching { RoomWatch.tick(bridge) }
            .onFailure { HubLog.warn("room", "проверка ожиданий не прошла: ${'$'}{it.message}") }

        if (due.isEmpty()) return

        due.forEach { schedule ->
            val taskId = "task-sch-" + schedule.id.takeLast(8) + "-" + (now / 60_000L)
            val task = runCatching {
                TaskService.create(
                    projectId = "default",
                    title = schedule.prompt.take(120),
                    assignee = schedule.agentId,
                    priority = "normal",
                    dueAt = now,
                    actor = "планировщик",
                    status = "ACTIVE",
                    taskId = taskId
                )
            }
            task.fold(
                onSuccess = { row ->
                    // Пост в переписку агента: дальше работает обычный auto-ответ, со всеми
                    // инструментами и журналом — расписание не имеет отдельного «тихого» пути.
                    val posted = runCatching {
                        bridge.sendFromHub(
                            agentKey = schedule.agentId,
                            content = "⏱ расписание: " + schedule.prompt
                        )
                    }
                    PlannerPrefs.markRun(
                        schedule.id,
                        if (posted.getOrNull()?.isSuccess == true) "задача ${row.taskId}" else "пост не удался",
                        now
                    )
                    if (posted.getOrNull()?.isSuccess == true) {
                        AutoResponder.reply(schedule.agentId, bridge)
                    } else {
                        HubLog.warn("planner", "расписание ${schedule.id}: сообщение агенту не отправлено")
                    }
                },
                onFailure = { e ->
                    PlannerPrefs.markRun(schedule.id, "ошибка: ${e.message}", now)
                    HubLog.warn("planner", "расписание ${schedule.id}: задача не создана (${e.message})")
                }
            )
        }
    }
}
