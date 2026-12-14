package com.ridmark.agentbridgehub.core.tasks

import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.data.TaskEvent
import com.ridmark.agentbridgehub.data.TaskEventDao
import com.ridmark.agentbridgehub.data.TaskDao
import com.ridmark.agentbridgehub.data.TaskLock
import com.ridmark.agentbridgehub.data.TaskLockDao
import com.ridmark.agentbridgehub.data.TaskReport
import com.ridmark.agentbridgehub.data.TaskReportDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Task service (Ф4.1): the only place that changes a task's status, owner or history.
 *
 * The board, the planner, the tools and the orchestrator all go through here, so the trail is
 * complete instead of showing only the moves that happened to leave code behind. History is
 * append-only; a rejected move is written as a rejection, which is exactly what makes the board
 * trustworthy when two agents pull the same card.
 *
 * Rights are decided by [TaskRights], transitions by [TaskStatuses]; this class only resolves the
 * actor's role from the database and applies the verdict. A lock ([TaskLockDao]) answers «кто
 * сейчас держит задачу» — a claim is a lock plus an `ACCEPTED` state, not a promise in chat.
 */
object TaskService {

    /** Claims expire on their own: an agent that vanished must not hold a card forever. */
    private val LOCK_TTL: Duration = Duration.ofHours(2)

    private val db get() = (AgentBridgeHubApplication.getInstance()
        ?: error("приложение не инициализировано")).database()
    private val tasks: TaskDao get() = db.taskDao()
    private val events: TaskEventDao get() = db.taskEventDao()
    private val locks: TaskLockDao get() = db.taskLockDao()
    private val reportDao: TaskReportDao get() = db.taskReportDao()

    /** Пределы отчёта: один отчёт не должен превращаться в файл на мегабайт. */
    const val REPORT_MAX_CHARS = 4_000
    const val REPORT_MAX_PER_HOUR = 60
    const val REPORT_MAX_ATTACHMENTS = 10

    /**
     * Удаляет задачу вместе со всем, что к ней прицеплено: отчёты, захваты, история событий и
     * переписка задачи. Запись об удалении в историю не пишем — писать её уже некуда.
     *
     * Возвращает false, если задачи не было или база отказала.
     */
    suspend fun delete(taskId: String): Boolean {
        if (taskId.isBlank()) return false
        val rows = runCatching {
            db.messageDao().clearTask(taskId)
            events.forTaskDelete(taskId)
            reportDao.forTaskDelete(taskId)
            locks.forTaskDelete(taskId)
            tasks.deleteTask(taskId)
        }.getOrElse { return false }
        return rows > 0
    }

    /** Роль актора: у человека и API её нет, у агента — из его карточки. */
    suspend fun roleOf(actor: String): String? =
        runCatching { db.agentKeyDao().getByAgentId(actor)?.roleKind }.getOrNull()

    /**
     * Every write that changes a task goes through here; the actor names who did it.
     *
     * Throws [IllegalStateException] with a human-readable reason when the move is not allowed, so
     * tools can return the text and the board can show it — a silent «нельзя» would be worse.
     */
    suspend fun move(
        task: Task,
        toStatus: String,
        actor: String,
        note: String = "",
        title: String? = null,
        assignee: String? = null,
        priority: String? = null,
        dueAt: Long? = null
    ): Task = tryMove(task, toStatus, actor, note, title, assignee, priority, dueAt).getOrThrow()

    /** [move] без исключения: отказ пишется в историю и возвращается как ошибка. */
    suspend fun tryMove(
        task: Task,
        toStatus: String,
        actor: String,
        note: String = "",
        title: String? = null,
        assignee: String? = null,
        priority: String? = null,
        dueAt: Long? = null
    ): Result<Task> {
        val target = TaskStatuses.canonical(toStatus)
        val from = task.status
        val role = roleOf(actor)
        val deny = TaskRights.denyMove(role, actor, task, target)
        if (deny != null) {
            events.insert(
                TaskEvent(
                    taskId = task.taskId,
                    at = Instant.now(),
                    actor = actor,
                    fromStatus = from,
                    toStatus = from,
                    note = "отказ: $deny"
                )
            )
            return Result.failure(IllegalStateException(deny))
        }
        val updated = task.copy(
            status = target,
            updatedAt = Instant.now(),
            title = title ?: task.title,
            assignee = assignee ?: task.assignee,
            priority = priority ?: task.priority,
            dueAt = dueAt ?: task.dueAt
        )
        tasks.upsert(updated)
        if (TaskStatuses.canonical(from) != target) {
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
        // Закрытая задача больше никому не принадлежит: снимаем захват, чтобы карточку можно
        // было переоткрыть без «задача занята другим агентом».
        if (target in listOf(TaskStatuses.DONE, TaskStatuses.FAILED, TaskStatuses.CANCELLED)) {
            releaseLock(task.taskId, actor, force = true)
        }
        return Result.success(updated)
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
            status = TaskStatuses.canonical(status),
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
        if (assignee.isNotBlank()) {
            events.insert(
                TaskEvent(
                    taskId = taskId,
                    at = Instant.now(),
                    actor = actor,
                    fromStatus = null,
                    toStatus = row.status,
                    note = "назначена: $assignee"
                )
            )
        }
        return row
    }

    /** Назначить или переназначить: право есть у координатора и человека. */
    suspend fun assign(taskId: String, assignee: String, actor: String): Result<Task> {
        val task = byId(taskId) ?: return Result.failure(IllegalStateException("нет задачи $taskId"))
        val deny = TaskRights.denyAssign(roleOf(actor), actor)
        if (deny != null) return Result.failure(IllegalStateException(deny))
        val who = assignee.trim()
        if (who.isBlank()) return Result.failure(IllegalStateException("нужен assignee"))
        val target = when (TaskStatuses.canonical(task.status)) {
            TaskStatuses.DRAFT -> TaskStatuses.ASSIGNED
            else -> task.status
        }
        return tryMove(task, target, actor, note = "назначена: $who", assignee = who)
    }

    /**
     * Взять задачу в работу: `ASSIGNED → ACCEPTED` плюс захват.
     *
     * Захват ставится до смены статуса: если карточку уже держит другой агент, отказ будет
     * честным «задача занята», а не «я принял, но работать не могу».
     */
    suspend fun claim(taskId: String, actor: String): Result<Task> {
        var task = byId(taskId) ?: return Result.failure(IllegalStateException("нет задачи $taskId"))
        val steps = when (TaskStatuses.canonical(task.status)) {
            // «Взять» ведёт до рабочего состояния: иначе исполнитель остаётся в «принята» и не
            // может ни сдать отчёт, ни начать работу без второго шага.
            TaskStatuses.DRAFT ->
                listOf(TaskStatuses.ASSIGNED, TaskStatuses.ACCEPTED, TaskStatuses.IN_PROGRESS)
            TaskStatuses.ASSIGNED ->
                listOf(TaskStatuses.ACCEPTED, TaskStatuses.IN_PROGRESS)
            TaskStatuses.ACCEPTED -> listOf(TaskStatuses.IN_PROGRESS)
            TaskStatuses.IN_PROGRESS -> emptyList()
            else -> return Result.failure(
                IllegalStateException("задача уже ${TaskStatuses.label(task.status)}")
            )
        }
        val lock = acquireLock(taskId, actor)
            ?: return Result.failure(IllegalStateException("задача занята: ${holder(taskId) ?: "другим агентом"}"))
        for (step in steps) {
            val moved = tryMove(
                task,
                step,
                actor,
                note = "взята в работу (захват до ${lock.expiresAt})",
                assignee = if (task.assignee.isBlank()) actor else null
            )
            if (moved.isFailure) {
                releaseLock(taskId, actor, force = true)
                return moved
            }
            task = moved.getOrThrow()
        }
        if (steps.isEmpty()) {
            events.insert(
                TaskEvent(
                    taskId = task.taskId,
                    at = Instant.now(),
                    actor = actor,
                    fromStatus = task.status,
                    toStatus = task.status,
                    note = "захват продлён до ${lock.expiresAt}"
                )
            )
        }
        return Result.success(task)
    }

    /** Взять задачу в работу и отметить, что она уже выполняется. */
    suspend fun start(taskId: String, actor: String): Result<Task> {
        val task = byId(taskId) ?: return Result.failure(IllegalStateException("нет задачи $taskId"))
        acquireLock(taskId, actor)
            ?: return Result.failure(IllegalStateException("задача занята: ${holder(taskId) ?: "другим агентом"}"))
        val moved = tryMove(task, TaskStatuses.IN_PROGRESS, actor, note = "начата")
        if (moved.isFailure) releaseLock(taskId, actor, force = true)
        return moved
    }

    /**
     * Сдать отчёт: задача уходит в `REPORT`, отчёт становится объектом с версией (Ф4.3).
     *
     * Права проверяет [tryMove]; здесь добавляются пределы размера и частоты, чтобы внешний
     * агент не мог завалить карточку сотней отчётов в минуту.
     */
    suspend fun report(
        taskId: String,
        actor: String,
        note: String,
        attachments: List<String> = emptyList()
    ): Result<Task> = submitReport(taskId, actor, note, attachments).map { it.task }

    /** Отчёт как объект: строка в `task_reports` плюс переход задачи в `REPORT`. */
    suspend fun submitReport(
        taskId: String,
        actor: String,
        note: String,
        attachments: List<String> = emptyList()
    ): Result<SubmittedReport> {
        val task = byId(taskId) ?: return Result.failure(IllegalStateException("нет задачи $taskId"))
        val text = note.trim()
        if (text.length > REPORT_MAX_CHARS) {
            return Result.failure(
                IllegalStateException("отчёт длиннее $REPORT_MAX_CHARS символов (${text.length})")
            )
        }
        val since = Instant.now().minus(Duration.ofHours(1))
        val burst = runCatching { reportDao.countSince(actor, since) }.getOrDefault(0)
        if (burst >= REPORT_MAX_PER_HOUR) {
            return Result.failure(
                IllegalStateException("слишком много отчётов: $burst за час, предел $REPORT_MAX_PER_HOUR")
            )
        }
        val files = attachments.map { it.trim() }.filter { it.isNotBlank() }
        if (files.size > REPORT_MAX_ATTACHMENTS) {
            return Result.failure(
                IllegalStateException("вложений больше $REPORT_MAX_ATTACHMENTS")
            )
        }
        val moved = tryMove(
            task,
            TaskStatuses.REPORT,
            actor,
            note = "отчёт: " + (text.ifBlank { "без текста" }).take(200)
        )
        if (moved.isFailure) return Result.failure(moved.exceptionOrNull() ?: IllegalStateException("отказ"))
        val version = (runCatching { reportDao.maxVersion(taskId) }.getOrNull() ?: 0) + 1
        val row = TaskReport(
            reportId = "rep-" + UUID.randomUUID().toString().replace("-", "").take(8),
            taskId = taskId,
            agentId = actor,
            text = text.ifBlank { "(без текста)" },
            attachments = files.joinToString(","),
            version = version,
            status = "SUBMITTED"
        )
        val id = reportDao.insert(row)
        return Result.success(SubmittedReport(task = moved.getOrThrow(), report = row.copy(id = id)))
    }

    /** Сданный отчёт вместе с задачей после перехода — чтобы инструмент ответил и тем, и тем. */
    data class SubmittedReport(val task: Task, val report: TaskReport)

    /** Отчёты задачи, новые версии первыми. */
    suspend fun reports(taskId: String, limit: Int = 20): List<TaskReport> =
        runCatching { reportDao.forTask(taskId, limit) }.getOrDefault(emptyList())

    /** Один отчёт по публичному id — приёмка приходит именно на него. */
    suspend fun reportById(reportId: String): TaskReport? =
        runCatching { reportDao.byReportId(reportId) }.getOrNull()

    /** Последний отчёт — его показывает карточка на доске. */
    suspend fun latestReport(taskId: String): TaskReport? =
        runCatching { reportDao.latest(taskId) }.getOrNull()

    /** Принять отчёт (`DONE`) или вернуть на правки (`IN_PROGRESS`) — право у координатора. */
    suspend fun review(taskId: String, actor: String, accept: Boolean, note: String = ""): Result<Task> {
        val task = byId(taskId) ?: return Result.failure(IllegalStateException("нет задачи $taskId"))
        val deny = TaskRights.denyReview(roleOf(actor), actor)
        if (deny != null) return Result.failure(IllegalStateException(deny))
        val target = if (accept) TaskStatuses.DONE else TaskStatuses.IN_PROGRESS
        val verdict = note.ifBlank { if (accept) "отчёт принят" else "нужны правки" }
        val moved = tryMove(task, target, actor, note = verdict)
        if (moved.isSuccess) {
            // Проверка отмечается на последнем отчёте, а не отдельной записью: карточка и
            // история показывают один и тот же факт.
            val latest = latestReport(taskId)
            if (latest != null) {
                runCatching {
                    reportDao.markReviewed(
                        latest.reportId,
                        if (accept) "ACCEPTED" else "CHANGES",
                        Instant.now(),
                        actor,
                        note.ifBlank { if (accept) "принят" else "нужны правки" }
                    )
                }
            }
        }
        return moved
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

    // --- захват задачи -------------------------------------------------------

    /**
     * Поставить захват на задачу. `null` — задача уже у другого живого агента.
     *
     * Свой просроченный или собственный захват перезаписывается: повторный `claim` того же
     * агента не должен упираться в самого себя.
     */
    suspend fun acquireLock(taskId: String, owner: String): TaskLock? {
        val now = Instant.now()
        val existing = runCatching { locks.getActiveLock(taskId) }.getOrNull()
        if (existing != null && existing.isActive && existing.owner != owner && existing.expiresAt > now) {
            return null
        }
        val row = TaskLock(
            id = existing?.id ?: 0L,
            taskId = taskId,
            owner = owner,
            lockType = "task",
            acquiredAt = now,
            expiresAt = now.plus(LOCK_TTL),
            isActive = true
        )
        val id = locks.upsert(row)
        return row.copy(id = if (row.id == 0L) id else row.id)
    }

    /** Снять захват: владелец всегда, чужой — при `force` (координатор, человек, закрытие). */
    suspend fun releaseLock(taskId: String, owner: String, force: Boolean = false): Boolean {
        val lock = runCatching { locks.getActiveLock(taskId) }.getOrNull() ?: return false
        if (!force && lock.owner != owner) return false
        return locks.deleteLock(taskId, lock.owner) > 0
    }

    /** Кто сейчас держит задачу; просроченный захват не считается. */
    suspend fun holder(taskId: String): String? {
        val lock = runCatching { locks.getActiveLock(taskId) }.getOrNull() ?: return null
        if (lock.expiresAt <= Instant.now()) return null
        return lock.owner
    }

    /** Все живые захваты одной картой `taskId → owner` — для доски и списка задач. */
    suspend fun activeHolders(limit: Int = 200): Map<String, String> = runCatching {
        locks.active(limit)
            .filter { it.isActive && it.expiresAt > Instant.now() }
            .associate { it.taskId to it.owner }
    }.getOrDefault(emptyMap())
}
