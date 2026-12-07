package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.AppDatabase
import java.time.Instant

class OrchestratorBridge(private val db: AppDatabase) {

    private val decisions = DecisionManager()
    private val locks = TaskLockManager()

    fun status(): String {
        val s = TurnManager.state.value
        return "{\"status\":\"${s.status.name}\",\"agent\":\"${s.currentAgent}\",\"turn\":${s.consecutiveTurns}}"
    }

    suspend fun handleMessage(agentKey: String, body: String): String {
        val accepted = TurnManager.registerTurn(agentKey)
        if (!accepted) {
            return "{\"agent\":\"$agentKey\",\"accepted\":false,\"reason\":\"turn_rejected\",\"status\":\"${TurnManager.state.value.status.name}\"}"
        }
        val taskId = "task-$agentKey"
        val ok = locks.acquireLock(taskId, agentKey, Instant.now().plusSeconds(300))
        if (!ok) {
            TurnManager.endTurn()
            return "{\"agent\":\"$agentKey\",\"accepted\":false,\"reason\":\"task_locked\"}"
        }
        try {
            val now = Instant.now()
            db.messageDao().upsert(com.ridmark.agentbridgehub.data.Message(
                projectId = "default",
                taskId = taskId,
                content = body,
                sender = agentKey,
                timestamp = now
            ))
            db.taskDao().upsert(com.ridmark.agentbridgehub.data.Task(
                projectId = "default",
                taskId = taskId,
                status = "RUNNING",
                lastRefreshAt = now,
                updatedAt = now
            ))
            db.taskLockDao().upsert(com.ridmark.agentbridgehub.data.TaskLock(
                taskId = taskId,
                owner = agentKey,
                lockType = "task",
                acquiredAt = now,
                expiresAt = now.plusSeconds(300),
                isActive = true
            ))
            val dec = decisions.recordDecision("default", taskId, (now.toEpochMilli() % 100000).toInt(), com.ridmark.agentbridgehub.core.DecisionStatus.APPROVED, agentKey)
            return "{\"agent\":\"$agentKey\",\"accepted\":true,\"taskId\":\"$taskId\",\"seq\":${dec.seqNum},\"status\":\"APPROVED\"}"
        } catch (e: Exception) {
            return "{\"agent\":\"$agentKey\",\"accepted\":false,\"error\":\"${e.message}\"}"
        } finally {
            db.taskLockDao().deleteLock(taskId, agentKey)
            locks.releaseLock(taskId, agentKey)
            TurnManager.endTurn()
        }
    }

    suspend fun pending(agentKey: String): String {
        val taskId = "task-$agentKey"
        val msgs = db.messageDao().getByTaskId(taskId, 100)
        val tasks = db.taskDao().getByTaskId(taskId, 100)
        val status = if (tasks.isNotEmpty()) tasks.first().status else "NONE"
        return "{\"agent\":\"$agentKey\",\"status\":\"$status\",\"messages\":${msgs.size},\"pending\":${msgs.count { it.sender != agentKey }}}"
    }
}
