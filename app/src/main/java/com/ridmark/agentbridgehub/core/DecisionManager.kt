package com.ridmark.agentbridgehub.core

/**
 * Approvals of the brief's §15: a human (or, explicitly, the hub itself) marks a message as
 * APPROVED / REJECTED, and the trail lives in a plain Markdown file `DECISIONS.md` next to the
 * hub's other state, so it can be read with `cat`, copied out, or committed with a project.
 *
 * The in-memory map is only a session cache: the file is the source of truth, and it is
 * append-only, so a decision can never be lost by a restart — only new lines are added.
 */

import android.content.Context
import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class DecisionStatus {
    APPROVED, APPROVED_WITH_COMMENT, SUPERSEDED, REJECTED;

    companion object {
        /** Anything the caller sent that is not one of the names above is rejected, not guessed. */
        fun parse(raw: String?): DecisionStatus? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class Decision(
    val projectId: String,
    val taskId: String,
    val seqNum: Int,
    val status: DecisionStatus,
    val decidedBy: String,
    val decidedAt: Instant = Instant.now(),
    val comment: String? = null
) {
    /** One Markdown line — the format the file keeps and the API shows. */
    fun toMarkdown(): String {
        val whenText = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault())
            .format(decidedAt)
        val commentPart = comment?.takeIf { it.isNotBlank() }?.let { " · «${it.trim()}»" } ?: ""
        return "- $whenText · **${status.name}** · $projectId/$taskId #$seqNum · $decidedBy$commentPart"
    }

    fun key(): String = "$projectId#$taskId#$seqNum"
}

class DecisionManager {

    private val decisions = mutableMapOf<String, Decision>()

    private fun context(): Context? = appContext ?: AgentBridgeHubApplication.getInstance()

    /** `filesDir/memory/DECISIONS.md` — created on the first decision. */
    fun file(): File? {
        val ctx = context() ?: return null
        val dir = File(ctx.filesDir, "memory")
        if (!dir.exists() && !dir.mkdirs()) return null
        return File(dir, FILE_NAME)
    }

    /**
     * Records a decision and appends it to [file].
     *
     * A comment makes the status [DecisionStatus.APPROVED_WITH_COMMENT]; that keeps the
     * distinction between "approved" and "approved, but do it differently" visible in the trail.
     */
    fun recordDecision(
        projectId: String,
        taskId: String,
        seqNum: Int,
        status: DecisionStatus,
        decidedBy: String,
        comment: String? = null,
        /** False for machine-made marks (one per incoming agent message), which would flood the file. */
        persist: Boolean = true
    ): Decision {
        val effective = if (status == DecisionStatus.APPROVED && !comment.isNullOrBlank()) {
            DecisionStatus.APPROVED_WITH_COMMENT
        } else {
            status
        }
        val decision = Decision(
            projectId = projectId,
            taskId = taskId,
            seqNum = seqNum,
            status = effective,
            decidedBy = decidedBy,
            decidedAt = Instant.now(),
            comment = comment
        )
        decisions[decision.key()] = decision
        if (!persist) return decision
        runCatching {
            val target = file() ?: return@runCatching
            if (!target.exists()) {
                target.writeText(
                    "# DECISIONS.md — журнал решений AgentBridge Hub\n\n" +
                        "Формат: время · статус · проект/задача #номер · кто решил · комментарий.\n" +
                        "Файл только дописывается: старое решение не переписывается, новое — новая строка.\n\n"
                )
            }
            target.appendText(decision.toMarkdown() + "\n")
        }
        return decision
    }

    fun getDecision(projectId: String, taskId: String, seqNum: Int): Decision? =
        decisions["$projectId#$taskId#$seqNum"]

    fun getDecisionsForProject(projectId: String): List<Decision> =
        decisions.values.filter { it.projectId == projectId }

    /** Newest first — what the API and the chat screen show. */
    fun recent(limit: Int = 50): List<Decision> =
        decisions.values.sortedByDescending { it.decidedAt }.take(limit)

    /** The whole file, so a human can read the trail even after a restart. */
    fun readTrail(): String = runCatching { file()?.readText() }.getOrNull().orEmpty()

    companion object {
        const val FILE_NAME = "DECISIONS.md"

        /** Set once at startup (`Application.onCreate`) so every instance writes the same file. */
        @Volatile
        private var appContext: Context? = null

        fun init(context: Context) {
            appContext = context.applicationContext
        }
    }
}
