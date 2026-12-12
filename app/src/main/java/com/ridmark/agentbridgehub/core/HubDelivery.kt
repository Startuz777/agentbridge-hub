package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Whether an external agent actually picked up what the hub handed it.
 *
 * The hub only ever knew that a message was *published* to the agent's queue — the screen said
 * «в очереди доставки» forever, even after the agent had long read it. The missing half of that
 * story is available in one place only: the `/poll` and `/sse` handlers, which see the moment the
 * agent takes an event. This object remembers it (per agent, in memory) so the chat can say
 * «забрал в 13:42» instead of guessing.
 *
 * In-memory by design: it is a live indicator, not an audit trail (that is `hub.log`), and it must
 * never become another source of truth that needs a migration.
 */
object HubDelivery {

    /** [polledAt] / [takenAt] are epoch millis; 0 means "never seen". */
    data class State(
        val polledAt: Long = 0L,
        val takenAt: Long = 0L,
        val lastSeq: Long = 0L,
        val eventsTaken: Int = 0
    ) {
        fun polledWithin(seconds: Long): Boolean =
            polledAt > 0L && System.currentTimeMillis() - polledAt <= seconds * 1000
    }

    private val map = MutableStateFlow<Map<String, State>>(emptyMap())

    /** Live view of every agent's delivery state; collect it in the UI with `collectAsState()`. */
    val states: StateFlow<Map<String, State>> = map

    fun of(agentId: String): State = map.value[agentId] ?: State()

    /** An agent polled and got nothing (long-poll window elapsed). */
    fun noteEmptyPoll(agentId: String) = update(agentId) { it.copy(polledAt = now()) }

    /** An agent polled and took an event; [seq] is the message sequence when it could be read. */
    fun noteTaken(agentId: String, seq: Long) =
        update(agentId) {
            it.copy(
                polledAt = now(),
                takenAt = now(),
                lastSeq = if (seq > 0L) seq else it.lastSeq,
                eventsTaken = it.eventsTaken + 1
            )
        }

    /** The hub published something; keep the record honest but do not pretend it was read. */
    fun notePublished(agentId: String) = update(agentId) { it }

    fun reset() {
        map.value = emptyMap()
    }

    private fun update(agentId: String, block: (State) -> State) {
        if (agentId.isBlank()) return
        map.update { current -> current + (agentId to block(current[agentId] ?: State())) }
    }

    private fun now(): Long = System.currentTimeMillis()

    private val hhmm = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun clock(epochMs: Long): String = hhmm.format(Date(epochMs))

    /**
     * One honest sentence for the chat: did the agent take this very message, is it still polling,
     * or has it stopped polling altogether. [sentSeq] is the sequence of the human's message (0 when
     * the hub response did not include one).
     */
    /** Same facts, worded for a per-member list inside a room («забрал в 13:42» / «на связи»). */
    fun describeShort(agentId: String, sentSeq: Long): String {
        val s = of(agentId)
        return when {
            sentSeq > 0L && s.lastSeq >= sentSeq -> "забрал в ${clock(s.takenAt)}, ждём ответ"
            s.polledWithin(45) -> "на связи, сообщение в очереди"
            s.polledAt > 0L -> "не опрашивает с ${clock(s.polledAt)}"
            else -> "ещё ни разу не опрашивал хаб"
        }
    }

    fun describe(agentId: String, sentSeq: Long): String {
        val s = of(agentId)
        val lastPoll = if (s.polledAt > 0L) "последний опрос ${clock(s.polledAt)}" else "опросов ещё не было"
        return when {
            sentSeq > 0L && s.lastSeq >= sentSeq ->
                "Забрано агентом: ${clock(s.takenAt)} — ждём его ответ."
            s.polledWithin(45) ->
                "Агент на связи ($lastPoll), сообщение ещё в очереди."
            s.polledAt > 0L ->
                "Агент не опрашивает хаб с ${clock(s.polledAt)} — сообщение лежит в очереди."
            else ->
                "Сообщение в очереди: агент ещё ни разу не опрашивал хаб."
        }
    }
}
