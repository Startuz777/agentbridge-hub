package com.ridmark.agentbridgehub.core

/**
 * TaskLockManager — acquires and releases task/file locks.
 *
 * Lock types: TASK, FILE
 * Ownership: owner string, expiration Instant
 */

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class TaskLock(
    val taskId: String,
    val owner: String,
    val lockType: String = "TASK",
    val acquiredAt: Instant = Instant.now(),
    val expiresAt: Instant? = null,
    val isActive: Boolean = true
)

class TaskLockManager {

    private val locks = mutableMapOf<String, TaskLock>()

    fun acquireLock(
        taskId: String,
        owner: String,
        expiresAt: Instant? = null,
        lockType: String = "TASK"
    ): Boolean {
        val existing = locks[taskId]
        if (existing != null && existing.isActive) {
            // Check if expired
            if (existing.expiresAt != null && existing.expiresAt < Instant.now()) {
                locks.remove(taskId)
            } else {
                return false // already locked
            }
        }
        locks[taskId] = TaskLock(
            taskId = taskId,
            owner = owner,
            lockType = lockType,
            acquiredAt = Instant.now(),
            expiresAt = expiresAt,
            isActive = true
        )
        return true
    }

    fun releaseLock(taskId: String, owner: String): Boolean {
        val existing = locks[taskId] ?: return false
        if (existing.owner != owner) return false // not owner
        return locks.remove(taskId) != null
    }

    fun getLock(taskId: String): TaskLock? = locks[taskId]

    fun getLocksForOwner(owner: String): Flow<List<TaskLock>> = flow {
        emit(locks.values.filter { it.owner == owner && it.isActive })
    }

    fun cleanupExpiredLocks(now: Instant = Instant.now()): Int {
        val expired = locks.filter { (_, lock) -> lock.expiresAt != null && lock.expiresAt < now }
        expired.keys.forEach { locks.remove(it) }
        return expired.size
    }
}
