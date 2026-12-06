package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * TurnManager — manages agent turn-taking and routing.
 *
 * Features:
 * - Limit consecutive turns per agent (default: 3)
 * - Track current turn owner and consecutive count
 * - Auto-transition to PAUSED_FOR_USER when limit exceeded
 * - Emergency STOP ALL AGENTS -> STOPPED state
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
}
