package com.ridmark.agentbridgehub.core

/**
 * Decision approval logic for Commit 4.
 *
 * Statuses: APPROVED / SUPERSEDED / REJECTED
 * Records decisions in DECISIONS.md
 */

import java.time.Instant

enum class DecisionStatus {
    APPROVED, SUPERSEDED, REJECTED
}

data class Decision(
    val projectId: String,
    val taskId: String,
    val seqNum: Int,
    val status: DecisionStatus,
    val decidedBy: String,
    val decidedAt: Instant = Instant.now(),
    val comment: String? = null
)

class DecisionManager {

    private val decisions = mutableMapOf<String, Decision>()

    fun recordDecision(
        projectId: String,
        taskId: String,
        seqNum: Int,
        status: DecisionStatus,
        decidedBy: String,
        comment: String? = null
    ): Decision {
        val key = "$projectId#$taskId#$seqNum"
        val decision = Decision(
            projectId = projectId,
            taskId = taskId,
            seqNum = seqNum,
            status = status,
            decidedBy = decidedBy,
            decidedAt = Instant.now(),
            comment = comment
        )
        decisions[key] = decision
        return decision
    }

    fun getDecision(projectId: String, taskId: String, seqNum: Int): Decision? {
        val key = "$projectId#$taskId#$seqNum"
        return decisions[key]
    }

    fun getDecisionsForProject(projectId: String): List<Decision> {
        return decisions.values.filter { it.projectId == projectId }
    }
}
