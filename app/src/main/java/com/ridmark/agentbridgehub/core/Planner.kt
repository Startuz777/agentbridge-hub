package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.PlannerPrefs
import com.ridmark.agentbridgehub.data.Task
import java.time.Instant

/**
 * Внутренний планировщик (Ф3): просроченное расписание ставит агенту задачу на доску.
 * Живёт на тике foreground-службы хаба, без системных будильников.
 */
object Planner {

    suspend fun tick(db: AppDatabase) {
        val now = System.currentTimeMillis()
        PlannerPrefs.due(now).forEach { schedule ->
            val taskId = "task-sch-" + schedule.id.takeLast(8) + "-" + (now / 60_000L)
            val created = runCatching {
                db.taskDao().upsert(
                    Task(
                        projectId = "default",
                        taskId = taskId,
                        status = "PENDING",
                        title = schedule.prompt.take(120),
                        assignee = schedule.agentId,
                        priority = "normal",
                        dueAt = now,
                        createdAt = Instant.ofEpochMilli(now),
                        updatedAt = Instant.ofEpochMilli(now)
                    )
                )
            }.isSuccess
            PlannerPrefs.markRun(schedule.id, if (created) "задача $taskId" else "ошибка записи", now)
            HubLog.info(
                "planner",
                "расписание ${schedule.id}: " + (if (created) "задача $taskId" else "задача не создана")
            )
        }
    }
}
