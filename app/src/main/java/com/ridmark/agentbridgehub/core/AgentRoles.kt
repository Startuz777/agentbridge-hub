package com.ridmark.agentbridgehub.core

/**
 * Team roles of an agent — the user's «старший агент / исполнитель 1 / исполнитель 2».
 *
 * A role is not decoration: it carries rights. The hub already had one permission axis (a member's
 * speak mode inside a room); the role adds the second one — who may hand out work when the human
 * is away:
 *
 *  - [LEAD]     координатор: may give another member the floor with `@name`, so it can assign
 *               tasks without the human; may speak; may write the shared notebook.
 *  - [MEMBER]   исполнитель: speaks by its own mode; its `@name` only addresses someone — it does
 *               not open the floor for them.
 *  - [OBSERVER] наблюдатель: never writes (forced read-only in every room), only reads.
 *
 * The human keeps every right regardless of the roles.
 */
object AgentRoles {

    const val LEAD = "LEAD"
    const val MEMBER = "MEMBER"
    const val OBSERVER = "OBSERVER"

    /** Picker order; the first entry is also the default for a new agent. */
    val ORDER = listOf(MEMBER, LEAD, OBSERVER)

    /** Unknown or empty ids fall back to [MEMBER] rather than granting a coordinator's rights. */
    fun fromId(id: String?): String = if (id != null && ORDER.contains(id)) id else MEMBER

    /** Short label for the UI picker. */
    fun label(kind: String): String = when (fromId(kind)) {
        LEAD -> "координатор"
        OBSERVER -> "наблюдатель"
        else -> "исполнитель"
    }

    /** Default free-text title used when the operator does not type one. */
    fun defaultTitle(kind: String): String = when (fromId(kind)) {
        LEAD -> "Координатор"
        OBSERVER -> "Наблюдатель"
        else -> "Исполнитель"
    }

    /** One line describing what the role may do — shown next to the picker. */
    fun hint(kind: String): String = when (fromId(kind)) {
        LEAD -> "может давать задания другим агентам («@имя») и писать в общую тетрадь"
        OBSERVER -> "только читает: писать в чат и в общую тетрадь не может"
        else -> "выполняет задания; «@имя» адресует, но слово не выдаёт"
    }

    /** Only a coordinator may hand out the floor; the human always may (checked by the caller). */
    fun canAssign(kind: String): Boolean = fromId(kind) == LEAD

    /** An observer is read-only everywhere, whatever its speak mode says. */
    fun canSpeak(kind: String): Boolean = fromId(kind) != OBSERVER
}
