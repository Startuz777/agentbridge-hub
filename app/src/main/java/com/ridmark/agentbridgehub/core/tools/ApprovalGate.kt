package com.ridmark.agentbridgehub.core.tools

import com.ridmark.agentbridgehub.core.HubLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Human approval gate for [ToolRisk.HIGH] calls.
 *
 * A high-risk call is **suspended**, not failed: the runtime waits for the person to approve or
 * reject that exact invocation on the «Журнал инструментов» screen (the pending card is shown
 * above the journal). Approval is per call — a previous «yes» never authorises the next command,
 * and timeouts count as «no».
 *
 * The queue is in memory on purpose: an approval is meaningful only while the agent is actually
 * waiting for it, so persisting it across a restart would only produce stale prompts.
 */
object ApprovalGate {

    /** How long a call waits for the human before the runtime treats it as refused. */
    const val DEFAULT_TIMEOUT_SEC = 180L

    data class Pending(
        val id: String,
        val tool: String,
        val args: String,
        val actor: String,
        val createdAt: Instant,
        val expiresAt: Instant
    )

    private class Waiter(
        val item: Pending,
        val decision: CompletableDeferred<Boolean>
    )

    private val waiters = ConcurrentHashMap<String, Waiter>()

    private val _pending = MutableStateFlow<List<Pending>>(emptyList())

    /** Live queue for the UI — the screen collects this and shows «Подтвердить»/«Отклонить». */
    val pending: StateFlow<List<Pending>> = _pending.asStateFlow()

    /**
     * Suspends until the human decides, the timeout passes, or the call is cancelled.
     *
     * @return `true` only for an explicit approval.
     */
    suspend fun request(
        tool: String,
        args: String,
        actor: String,
        timeoutSec: Long = DEFAULT_TIMEOUT_SEC
    ): Boolean {
        val now = Instant.now()
        val id = UUID.randomUUID().toString().take(8)
        val item = Pending(
            id = id,
            tool = tool,
            args = args.take(400),
            actor = actor,
            createdAt = now,
            expiresAt = now.plusSeconds(timeoutSec)
        )
        val waiter = Waiter(item, CompletableDeferred())
        waiters[id] = waiter
        publish()
        HubLog.info("tools", "запрошено подтверждение $id: $tool от $actor")
        val approved = try {
            withTimeoutOrNull(timeoutSec * 1000) { waiter.decision.await() } == true
        } finally {
            waiters.remove(id)
            publish()
        }
        if (!approved) HubLog.info("tools", "подтверждение $id не получено — вызов отклонён")
        return approved
    }

    /** Approves one pending call; returns `false` when it is already gone (timeout/другой ответ). */
    fun approve(id: String): Boolean = decide(id, true)

    /** Rejects one pending call; returns `false` when it is already gone. */
    fun deny(id: String): Boolean = decide(id, false)

    fun cancelAll() {
        waiters.keys.toList().forEach { id ->
            waiters.remove(id)?.decision?.complete(false)
        }
        waiters.clear()
        publish()
    }

    /** Drops entries whose deadline has passed but whose waiter is already gone. */
    fun prune() {
        val now = Instant.now()
        val dead = waiters.filterValues { it.item.expiresAt.isBefore(now) }
        dead.keys.forEach { waiters.remove(it) }
        if (dead.isNotEmpty()) publish()
    }

    private fun decide(id: String, approve: Boolean): Boolean {
        val waiter = waiters.remove(id) ?: return false
        waiter.decision.complete(approve)
        publish()
        return true
    }

    private fun publish() {
        _pending.value = waiters.values.map { it.item }.sortedBy { it.createdAt }
    }
}
