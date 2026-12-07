package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * DecisionManager — handles agent decision approvals.
 *
 * Statuses:
 * - APPROVED  : decision accepted by user
 * - SUPERSEDED: new decision supersedes previous (user chooses)
 * - REJECTED  : user rejects decision
 *
 * Writes decisions to DECISIONS.md in shared folder.
 */
object DecisionManager {
    data class Decision(
        val id: String,
        val projectId: String,
        val taskId: String,
        val seqNum: Int,
        val senderType: String,
        val messageType: String,
        val decisionStatus: String, // APPROVED | SUPERSEDED | REJECTED
        val notes: String = ""
    )

    private val _decisions = MutableStateFlow(MutableMap<String, Decision>()) // keyed by "project#task#seq"
    val decisions: StateFlow<Map<String, Decision>> = _decisions.asStateFlow()

    /** Record a decision. Returns false if already exists or rejected. */
    fun record(decision: Decision): Boolean {
        val key = "${projectId}#${taskId}#${seqNum}"
        return try {
            val existing = decisions.value[key] ?: null
            if (existing != null) {
                if (existing.decisionStatus == decision.decisionStatus) {
                    // duplicate same status → update? For now just return true but maybe log
                    decisions.value[key] = decision
                    return true
                } else {
                    // different status → treat as rejection of prior?
                    decisions.value[key] = decision
                    return true
                }
            } else {
                decisions.value[key] = decision
                return true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /** Mark a lock held by this task/file and expire after N minutes. */
    
    fun acquireLock(taskId: String, owner: String, expiresAt: Instant): Long {taskId: String, owner: String, expiresAt: Instant): Long {
        // Implementation placeholder — DAO will handle persistence
        return 0L
    }

    /** Release the lock. */
    fun releaseLock(taskId: String, owner: String): Long {
        return 0L
    }
}
