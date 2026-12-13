package com.ridmark.agentbridgehub.core.tasks

import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.data.TaskEvent
import com.ridmark.agentbridgehub.data.TaskEventDao
import com.ridmark.agentbridgehub.data.TaskDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.util.UUID

/**
 * Task service (Ф4.1): the only place that changes a task's status or records its history.
 *
 * The board, the planner and the tools all go through here, so the trail is complete instead of
 * showing only the moves that happened to leave code behind. History is append-only; a rejected
 * or reversed move still shows up, which is what makes the board trustworthy.
 */
object TaskService {

    private val db get() = (AgentBridgeHubApplication.getInstance()
        ?: error("приложение не инициализировано")).database()
    private val tasks: TaskDao get() = db.taskDao()
    private val events: TaskEventDao get() = db.taskEventDao()

    /** Every write that changes a task goes through here; the actor names who did it. */
    suspend fun move(
        task: Task,
        toStatus: String,
        actor: String,
        note: String = "",
        title: String? = null,
        assignee: String? = null,
        priority: String? = null,
        dueAt: Long? = null
    ): Task {
        val target = toStatus.uppercase()
        val from = task.status
        val updated = task.copy(
            status = target,
            updatedAt = Instant.now(),
            title = title ?: task.title,
            assignee = assignee ?: task.assignee,
            priority = priority ?: task.priority,
            dueAt = dueAt ?: task.dueAt
        )
        tasks.upsert(updated)
        if (from.uppercase() != target) {
            events.insert(
                TaskEvent(
                    taskId = task.taskId,
                    at = Instant.now(),
                    actor = actor,
                    fromStatus = from,
                    toStatus = target,
                    note = note
                )
            )
        }
        return updated
    }

    /**
     * Create a task from the board, a tool or the planner.
     *
     * [taskId] is overridable so the planner can build a stable id per schedule slot and stay
     * idempotent across ticks; otherwise a random suffix is used.
     */
    suspend fun create(
        projectId: String,
        title: String,
        assignee: String,
        priority: String,
        dueAt: Long?,
        actor: String,
        status: String = "PENDING",
        taskId: String = "task-" + UUID.randomUUID().toString().replace("-", "").take(8)
    ): Task {
        val clean = title.trim().ifBlank { "Задача" }
        val existing = tasks.getByTaskId(taskId, 1).firstOrNull()
        val row = Task(
            id = existing?.id ?: 0L,
            taskId = taskId,
            projectId = projectId,
            status = status.uppercase(),
            createdAt = Instant.now(),
            updatedAt = Instant.now(),
            title = clean,
            assignee = assignee,
            priority = priority,
            dueAt = dueAt
        )
        tasks.upsert(row)
        events.insert(
            TaskEvent(
                taskId = taskId,
                at = Instant.now(),
                actor = actor,
                fromStatus = null,
                toStatus = row.status,
                note = "создана: $clean"
            )
        )
        return row
    }

    suspend fun history(taskId: String, limit: Int = 30): List<TaskEvent> = events.forTask(taskId, limit)

    suspend fun recentHistory(limit: Int = 60): List<TaskEvent> = events.recent(limit)

    fun boardFlow(limit: Int = 200): Flow<List<Task>> = tasks.getRecentTasksFlow(limit)


    /** One task by its id (the newest row wins — the orchestrator may reuse an id). */
    suspend fun byId(taskId: String): Task? = tasks.getByTaskId(taskId, 1).firstOrNull()

    /** All tasks for the agent view; newest first, bounded. */
    suspend fun all(limit: Int = 100): List<Task> = tasks.getRecentTasksFlow(limit).first()

    /** Human readable title used by board, planner prompt and the agent tools. */
    fun titleOf(task: Task): String = task.title.ifBlank { task.taskId }
}
