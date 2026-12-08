package com.ridmark.agentbridgehub.core

import java.util.UUID

/**
 * Groups («комната») — one entity for two features: the shared notebook of several agents and, in
 * the next block, the shared chat. They are deliberately the same thing: the member list decides
 * both who reads a shared notebook and who may speak in the room, so the project has **one**
 * permission system instead of two that can disagree.
 *
 * The moderator is always the human operator: agents cannot create groups, invite each other or
 * hand out the right to speak.
 */
object AgentGroups {

    /** Answers to any remark in the room; the loudest mode. */
    const val MODE_ACTIVE = "ACTIVE"

    /** Answers only when the human addresses the agent directly (`@имя`). Default for a newcomer. */
    const val MODE_MENTION_ONLY = "MENTION_ONLY"

    /** Reads everything, answers nothing — the human speaks for the group. */
    const val MODE_READ_ONLY = "READ_ONLY"

    /** Every accepted mode; an unknown one is rejected instead of guessed. */
    val MODES = setOf(MODE_ACTIVE, MODE_MENTION_ONLY, MODE_READ_ONLY)

    /** [MODES] in the order the UI offers them: from the widest right to the narrowest. */
    val MODE_ORDER = listOf(MODE_ACTIVE, MODE_MENTION_ONLY, MODE_READ_ONLY)

    /**
     * A new member may read but not speak up on its own: the safest default, and the human can
     * widen it at any moment.
     */
    const val DEFAULT_MODE = MODE_MENTION_ONLY

    const val ID_PREFIX = "grp-"

    /** Longest group name accepted by the UI; a longer one is trimmed. */
    const val MAX_NAME = 60

    private const val ID_SUFFIX_LENGTH = 8

    /** How many ids to try before giving up on finding an unused one. */
    const val MAX_ID_ATTEMPTS = 8

    /** A short URL-safe group id. */
    fun newGroupId(): String =
        ID_PREFIX + UUID.randomUUID().toString().replace("-", "").take(ID_SUFFIX_LENGTH)

    /** Normalises a mode coming from the UI; `null` when it is not one of [MODES]. */
    fun normalizeMode(raw: String?): String? =
        raw?.trim()?.uppercase()?.takeIf { it in MODES }

    /**
     * The right to write into a group notebook **is** the right to speak: whoever may answer in the
     * room may append to its notebook, and a `READ_ONLY` member writes nothing. One permission
     * system, so the two features cannot drift apart.
     */
    fun canWrite(mode: String): Boolean = mode != MODE_READ_ONLY

    /** Human-readable mode for the UI. */
    fun describe(mode: String): String = when (mode) {
        MODE_ACTIVE -> "отвечает на любую реплику"
        MODE_MENTION_ONLY -> "отвечает, только если обратиться лично"
        MODE_READ_ONLY -> "только читает"
        else -> mode
    }
}

/**
 * Outcome of a group operation performed from the UI: a flag plus a reason the screen can show
 * verbatim (including the failure case — "уже в группе", "группа не найдена").
 */
data class GroupResult(val ok: Boolean, val message: String) {
    companion object {
        fun ok(message: String): GroupResult = GroupResult(true, message)
        fun fail(message: String): GroupResult = GroupResult(false, message)
    }
}
