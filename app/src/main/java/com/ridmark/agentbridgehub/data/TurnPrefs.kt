package com.ridmark.agentbridgehub.data

import android.content.Context

/**
 * How many agent replies in a row are allowed before the room waits for the human.
 *
 * The brief called this a turn cap; it used to be the constant `Floor.MAX_AGENT_REPLIES = 2`.
 * A setting lets the operator loosen it (one autonomous round of a longer chain) or tighten it
 * (stop after every single reply) without a rebuild.
 */
object TurnPrefs {

    private const val PREFS = "hub_turn"
    private const val KEY_ROOM_WAIT = "room_wait_minutes"
    private const val DEFAULT_ROOM_WAIT = 5
    private const val KEY_REPLIES = "max_agent_replies"

    /** Same value the constant had, so an existing installation behaves identically. */
    private const val DEFAULT_REPLIES = 2
    const val MIN_REPLIES = 1
    const val MAX_REPLIES = 4

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun maxAgentReplies(): Int =
        (prefs()?.getInt(KEY_REPLIES, DEFAULT_REPLIES) ?: DEFAULT_REPLIES).coerceIn(MIN_REPLIES, MAX_REPLIES)

    fun setMaxAgentReplies(value: Int) {
        prefs()?.edit()?.putInt(KEY_REPLIES, value.coerceIn(MIN_REPLIES, MAX_REPLIES))?.apply()
    }

    /**
     * Сколько минут комната ждёт внешнего участника, прежде чем сказать человеку (Ф4.2).
     * Ноль — не ждать вовсе; верхняя граница в час, чтобы «ожидание» не превращалось в забытьё.
     */
    fun roomWaitMinutes(): Int =
        (prefs()?.getInt(KEY_ROOM_WAIT, DEFAULT_ROOM_WAIT) ?: DEFAULT_ROOM_WAIT).coerceIn(0, 60)

    fun setRoomWaitMinutes(value: Int) {
        prefs()?.edit()?.putInt(KEY_ROOM_WAIT, value.coerceIn(0, 60))?.apply()
    }
}
