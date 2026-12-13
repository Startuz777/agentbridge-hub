package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * TurnManager — manages agent turn-taking and routing.
 *
 * Features:
 * - Limit consecutive turns per agent (default: 3)
 * - Track current turn owner and consecutive count
 * - Auto-transition to PAUSED_FOR_USER when limit exceeded
 * - Emergency STOP ALL AGENTS -> STOPPED state
 *
 * It also holds the **per-room** floor (Commit 31): how many agent replies a room has seen since
 * the last human message, who spoke last, and whether the room is now waiting for the human. The
 * rule itself is [Floor]; this object only remembers the counters, so the check is the same for the
 * delivery event and for the write gate.
 *
 * The global [state] above stays the hub-wide turn indicator (`GET /health`, the dashboard); the
 * room part is separate, because each room has its own conversation and its own queue.
 */
object TurnManager {
    data class TurnState(
        val currentAgent: String? = null,
        val consecutiveTurns: Int = 0,
        val maxConsecutive: Int = 3,
        val status: TurnStatus = TurnStatus.IDLE
    )

    enum class TurnStatus { IDLE, RUNNING, PAUSED_FOR_USER, STOPPED }

    private val _state = MutableStateFlow(TurnState())
    val state: StateFlow<TurnState> = _state.asStateFlow()

    /** Register a new turn by an agent. Returns false if turn rejected. */
    fun registerTurn(agentId: String): Boolean {
        val current = _state.value
        if (current.status == TurnStatus.STOPPED) return false
        if (current.status == TurnStatus.PAUSED_FOR_USER) return false

        val newConsecutive = if (current.currentAgent == agentId) current.consecutiveTurns + 1 else 1
        val newStatus = if (newConsecutive > current.maxConsecutive) {
            TurnStatus.PAUSED_FOR_USER
        } else {
            TurnStatus.RUNNING
        }

        _state.value = current.copy(
            currentAgent = agentId,
            consecutiveTurns = newConsecutive,
            status = newStatus
        )
        return newStatus == TurnStatus.RUNNING
    }

    /** End current turn (agent finished). */
    fun endTurn() {
        val current = _state.value
        _state.value = current.copy(consecutiveTurns = 0, status = TurnStatus.IDLE)
    }

    /** Resume from PAUSED_FOR_USER. */
    fun resume() {
        val current = _state.value
        if (current.status == TurnStatus.PAUSED_FOR_USER) {
            _state.value = current.copy(consecutiveTurns = 0, status = TurnStatus.IDLE)
        }
    }

    /** Emergency stop all agents. */
    fun stopAll() {
        _state.value = _state.value.copy(status = TurnStatus.STOPPED)
    }

    /** Reset to IDLE. */
    fun reset() {
        _state.value = TurnState()
    }

    fun isPaused(): Boolean = _state.value.status == TurnStatus.PAUSED_FOR_USER
    fun isStopped(): Boolean = _state.value.status == TurnStatus.STOPPED

    // ------------------------------------------------------------------ rooms

    /**
     * Floor state of one room.
     *
     * [agentReplies] counts agent messages since the last human message (not per agent — see
     * [Floor.MAX_AGENT_REPLIES]); [waitingForHuman] is set once that count reaches the limit and
     * stays until the human answers again.
     */
    data class RoomTurn(
        val room: String,
        val agentReplies: Int = 0,
        val lastAgent: String = "",
        val waitingForHuman: Boolean = false
    )

    private val roomTurns = ConcurrentHashMap<String, RoomTurn>()

    /** Current floor state of [roomId]; a room nobody has spoken in is idle. */
    fun room(roomId: String): RoomTurn = roomTurns[roomId] ?: RoomTurn(roomId)

    /**
     * The human spoke: the queue is theirs again, so the agent counter resets and the room leaves
     * the waiting state. Called for every message written from the app.
     */
    @Synchronized
    fun noteHumanMessage(roomId: String) {
        roomTurns[roomId] = RoomTurn(roomId)
    }

    /** An agent spoke: bump the counter and flip to `waitingForHuman` at the limit. */
    @Synchronized
    fun noteAgentMessage(roomId: String, agentId: String): RoomTurn {
        val current = room(roomId)
        val replies = current.agentReplies + 1
        val next = current.copy(
            agentReplies = replies,
            lastAgent = agentId,
            waitingForHuman = current.waitingForHuman ||
                replies >= com.ridmark.agentbridgehub.data.TurnPrefs.maxAgentReplies()
        )
        roomTurns[roomId] = next
        return next
    }

    /** Forgets the floor of [roomId] — the group was deleted, so the counters are meaningless. */
    @Synchronized
    fun resetRoom(roomId: String) {
        roomTurns.remove(roomId)
    }

    /** Snapshot of every room the hub has seen, for the UI and for diagnostics. */
    fun roomStates(): Map<String, RoomTurn> = roomTurns.toMap()
}
