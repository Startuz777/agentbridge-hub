package com.ridmark.agentbridgehub.core

/**
 * The rules of the word («слово») in a room.
 *
 * A room is a group of agents plus the human. Everyone **reads** everything, but only one voice
 * answers at a time and only when it is that voice's turn — the human decides who may speak by
 * choosing the member's mode ([AgentGroups]), and this object holds the small, deterministic part
 * of the rule set that turns a mode plus the last room message into a yes/no answer.
 *
 * The decision is deliberately pure: it takes what is already known (mode, whether the agent is
 * addressed, whether the room is waiting for the human) and returns a verdict. Everything that
 * needs the database or the clock lives in `OrchestratorBridge`, so the rule can be reasoned about
 * on its own and the same verdict is used both for the delivery event and for the write gate —
 * an agent is never told "you may answer" and then refused.
 */
object Floor {

    /**
     * How many agent messages in a row a room allows before it waits for the human.
     *
     * `PROJECT_SPEC.md` §8 proposed two. The counter is per **room**, not per agent: two agents
     * that both hold a permanent word would otherwise ping-pong forever (A, B, A, B — never twice
     * in a row each), which is exactly the loop the limit exists to stop.
     */
    /** Default of the turn cap; the live value comes from [com.ridmark.agentbridgehub.data.TurnPrefs]. */
    const val MAX_AGENT_REPLIES = 2

    /** The agent may speak. */
    const val WHY_NONE = ""

    /** `READ_ONLY`: reads everything, answers nothing. */
    const val WHY_READ_ONLY = "read_only"

    /** `MENTION_ONLY` and the last room message does not address this agent. */
    const val WHY_MENTION_REQUIRED = "mention_required"

    /** Another agent holds the word — FIFO among the members with a permanent word. */
    const val WHY_NOT_YOUR_TURN = "not_your_turn"

    /** Two agent replies in a row without the human: the room waits for the human. */
    const val WHY_AWAITING_HUMAN = "awaiting_human"

    /** «СТОП ВСЁ»: the human stopped every agent in the hub. */
    const val WHY_STOPPED = "stopped"

    /** Пауза комнаты или отдельного агента: человек выключил именно эту часть работы. */
    const val WHY_PAUSED = "paused"

    /**
     * One `@name` mention: a run of letters, digits, `_`, `-` and `.` after the `@`.
     *
     * A single token is the unambiguous form, and it is the only form the agent id needs. A name
     * containing spaces is handled separately in [mentions] — as a phrase, not as a token.
     */
    private val MENTION = Regex("@([\\p{L}\\p{N}_.\\-]{1,64})")

    /**
     * True when [content] addresses one of [names] with `@`. Case-insensitive.
     *
     * A name without spaces is addressed as one token. A name **with** spaces — an operator may
     * well call an agent «minis 13» — can never be a token, so it is matched as a phrase right
     * after the `@`; otherwise «@minis 13» was read as the token «minis» and addressed nobody.
     */
    fun mentions(content: String, names: List<String>): Boolean {
        val wanted = names.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return false
        val lowered = content.lowercase()
        val tokens = MENTION.findAll(lowered).map { it.groupValues[1] }.toList()
        return wanted.any { name ->
            if (name.any { it.isWhitespace() }) {
                lowered.contains("@$name")
            } else {
                name in tokens
            }
        }
    }

    /**
     * The verdict for one agent: may it speak right now, and if not, why.
     *
     * [turnHolder] is the agent that currently holds the word among the members with a permanent
     * one (empty when nobody does); it is only consulted for `ACTIVE` members, because an agent
     * the human addressed by `@name` answers immediately instead of waiting in the queue.
     */
    fun verdict(
        mode: String,
        mentioned: Boolean,
        waitingForHuman: Boolean,
        stopped: Boolean,
        turnHolder: String,
        agentId: String,
        paused: Boolean = false
    ): Verdict {
        if (stopped) return Verdict(false, WHY_STOPPED)
        if (paused) return Verdict(false, WHY_PAUSED)
        if (waitingForHuman) return Verdict(false, WHY_AWAITING_HUMAN, turnHolder)
        if (mode == AgentGroups.MODE_READ_ONLY) return Verdict(false, WHY_READ_ONLY)
        if (mode == AgentGroups.MODE_MENTION_ONLY) {
            return if (mentioned) Verdict(true, WHY_NONE)
            else Verdict(false, WHY_MENTION_REQUIRED)
        }
        if (turnHolder.isNotEmpty() && turnHolder != agentId) {
            return Verdict(false, WHY_NOT_YOUR_TURN, turnHolder)
        }
        return Verdict(true, WHY_NONE)
    }

    /** May this agent speak, and if not, why — see [verdict]. */
    data class Verdict(val speak: Boolean, val why: String, val turn: String = "")

    /** Human-readable reason, for the UI and for error messages. */
    fun describe(why: String): String = when (why) {
        WHY_NONE -> "может говорить"
        WHY_READ_ONLY -> "только читает — писать нельзя"
        WHY_MENTION_REQUIRED -> "нужно обращение по @имени"
        WHY_NOT_YOUR_TURN -> "слово у другого участника (очередь FIFO)"
        WHY_AWAITING_HUMAN -> "два ответа агентов подряд — ждёт ответа человека"
        WHY_STOPPED -> "агенты остановлены оператором (СТОП ВСЁ)"
        WHY_PAUSED -> "пауза: человек приостановил комнату или агента"
        else -> why
    }
}