package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * TaskLockManager — manages task/lock state.
 *
 * Features:
 * - Acquire lock for a task (and optionally file) by owner, expires at given time.
 * - Release lock only if still held by same owner and not expired.
 * - Checks ownership and expiration before granting.
 */
object TaskLockManager {
    data class TaskLock(
        val id: Long = 0L,
        val taskId: String,
        val owner: String,
        val lockType: String = "task",
        val acquiredAt: Instant = Instant.now(),
        val expiresAt: Instant,
        val isActive: Boolean = true
    )

    private val _locks = MutableStateFlow(MutableMap<String, TaskLock>()) // keyed by taskId
    val locks: StateFlow<MutableMap<String, TaskLock>> = _locks.asStateFlow()

    /** Try to acquire the lock. Returns false if already held or expired or wrong owner. */
    fun tryAcquire(taskId: String, owner: String, expiresAt: Instant): Boolean {
        val current = locks.value.getOrPut(taskId) { emptyMap() } as? MutableMap<String, TaskLock> ?: return false
        val existing = current[owner]
        if (existing != null) {
            if (!existing.isActive || !existing.acquiredAt?.after(expiresAt)) {
                // expired or not active → release it first?
                // For simplicity: check if currently held by this owner and not expired
                if (existing.owner == owner && existing.acquiredAt?.let { it < expiresAt }) {
                    // still held → we need to release? The method returns bool; let's just mark released
                    // Actually TaskLockManager.releaseLock handles release. Here we just check availability.
                    // Return false because it's held.
                    return false
                }
            }
        }
        // Not held by this owner or expired → grant
        val newLock = TaskLock(
            id = System.currentTimeMillis(), // placeholder
            taskId = taskId,
            owner = owner,
            lockType = lockType,
            acquiredAt = Instant.now(),
            expiresAt = expiresAt,
            isActive = true
        )
        locks.value[taskId] = newLock
        return true
    }

    suspend fun releaseLock(taskId: String, owner: String): Long {
        val current = locks.value.getOrPut(taskId) { emptyMap() } as? MutableMap<String, TaskLock> ?: return 0L
        val entry = current[owner]
        if (entry != null && entry.isActive && entry.acquiredAt?.let { it >= expiresAt } == false) {
            // expired or not active → remove
            current.remove(owner)
            return entry.id
        }
        // not held by this owner or expired → nothing to release
        return 0L
    }

    suspend fun getLocksForOwner(owner: String): Flow<List<TaskLock>> = flow { ... } // placeholder
    suspend fun getActiveLocksForOwner(owner: String): Flow<List<TaskLock>> = flow { ... } // placeholder
    suspend fun cleanupExpiredLocks(now: Instant): Int = 0L // placeholder
}
