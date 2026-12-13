package com.ridmark.agentbridgehub.core

import android.content.Context
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.ToolCallLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * The single writer of the tool invocation journal (Ф0 roadmap item).
 *
 * Every tool call — today that is a dispatch through `POST /bridges/execute`, after Ф1 every
 * `tool_call` of the agent loop — goes through [record], so the table has one shape and one
 * set of limits regardless of which part of the app made the call. Nothing else inserts into
 * `tool_calls`.
 *
 * Two rules are enforced here and not in the callers:
 *  - **truncation** — arguments and the result summary are cut to a fixed length, so the journal
 *    can never become a second copy of a payload (and never an unexpected place where a secret
 *    survives);
 *  - **honesty** — a call is stored as `success = false` together with the real error text when
 *    the tool reported a failure; there is no «unknown» state and no invented success.
 *
 * The object is cheap and dependency-free: it holds the already-open Room instance, so callers
 * (Ktor handlers, UI, later the runtime) do not have to thread a database through.
 */
object ToolCallJournal {

    /** Longest argument blob stored; the tail is replaced by an ellipsis marker. */
    const val MAX_ARGS_CHARS = 400

    /** Longest result summary stored. */
    const val MAX_SUMMARY_CHARS = 300

    /** How many rows the journal screen keeps in memory. */
    const val UI_LIMIT = 200

    @Volatile
    private var db: AppDatabase? = null

    /** Last [limit] calls as JSON — `GET /api/v1/tools/journal`, newest first. */
    suspend fun recentJson(limit: Int = 50): String {
        val handle = db ?: return "[]"
        val rows = handle.toolCallDao().recent(limit)
        return rows.joinToString(", ", "[", "]") { row ->
            buildJsonObject {
                put("id", row.id)
                put("tool", row.tool)
                put("actor", row.actor)
                put("ok", row.success)
                put("durationMs", row.durationMs)
                put("createdAt", row.createdAt.toString())
                put("project", row.projectId)
                put("args", row.argsJson)
                put("result", row.resultSummary)
                row.error?.let { put("error", it) }
            }.toString()
        }
    }

    /** Called once from `Application.onCreate` — the same instance every other component uses. */
    fun init(context: Context) {
        db = AppDatabase.getInstance(context)
    }

    /** True once the database is attached; a false answer means the journal cannot be written. */
    fun available(): Boolean = db != null

    /**
     * Appends one invocation.
     *
     * @return the row id, or 0 when the journal is not available or the write failed. A failed
     *         journal write never fails the tool call itself: the call already happened.
     */
    suspend fun record(
        tool: String,
        actor: String,
        projectId: String = "",
        args: String = "",
        success: Boolean,
        summary: String = "",
        error: String? = null,
        durationMs: Long = 0L,
        at: Instant = Instant.now()
    ): Long {
        val dao = db?.toolCallDao() ?: return 0L
        val entry = ToolCallLog(
            tool = tool.trim(),
            actor = actor.trim(),
            projectId = projectId.trim(),
            argsJson = truncate(args, MAX_ARGS_CHARS),
            success = success,
            resultSummary = truncate(summary, MAX_SUMMARY_CHARS),
            error = error?.let { truncate(it, MAX_ARGS_CHARS) },
            durationMs = durationMs.coerceAtLeast(0L),
            createdAt = at
        )
        return runCatching { dao.insert(entry) }.getOrDefault(0L)
    }

    /** Newest-first live list for the journal screen. */
    fun recentFlow(limit: Int = UI_LIMIT): Flow<List<ToolCallLog>> =
        db?.toolCallDao()?.recentFlow(limit) ?: emptyFlow()

    suspend fun recent(limit: Int = UI_LIMIT): List<ToolCallLog> =
        runCatching { db?.toolCallDao()?.recent(limit) }.getOrNull().orEmpty()

    suspend fun count(): Int = runCatching { db?.toolCallDao()?.count() }.getOrNull() ?: 0

    /** Full reset — the same «Сбросить всё» path every other table follows. */
    suspend fun clear(): Int = runCatching { db?.toolCallDao()?.clearAll() }.getOrNull() ?: 0

    private fun truncate(value: String, max: Int): String {
        val flat = value.replace("\r", "").trim()
        return if (flat.length <= max) flat else flat.take(max - 1) + "…"
    }
}
