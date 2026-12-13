package com.ridmark.agentbridgehub.data

import android.content.Context

/**
 * Пауза комнаты и отдельного участника (Ф4.2).
 *
 * «СТОП ВСЁ» останавливает **всех** агентов хаба и живёт в `TurnManager` (память процесса).
 * Оператору же часто нужно другое: одна шумная комната или один разошедшийся агент должны
 * замолчать, пока остальные работают. Такая пауза обязана пережить перезапуск приложения —
 * иначе «я его выключил» перестаёт быть правдой после каждого обновления, — поэтому она лежит
 * в SharedPreferences, а не в памяти.
 *
 * Пауза — это запрет **агентам** писать: человек продолжает писать и в комнату, и агенту.
 */
object RoomPrefs {

    private const val FILE = "hub_rooms"
    private const val KEY_ROOMS = "paused_rooms"
    private const val KEY_AGENTS = "paused_agents"

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun read(key: String): Set<String> =
        appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            ?.getStringSet(key, emptySet())
            ?.toSet()
            ?: emptySet()

    private fun write(key: String, values: Set<String>) {
        appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            ?.edit()
            ?.putStringSet(key, values)
            ?.apply()
    }

    /** Комнаты, в которых агентам запрещено отвечать. */
    fun pausedRooms(): Set<String> = read(KEY_ROOMS)

    /** Агенты, которым запрещено отвечать в любой комнате и в личном чате. */
    fun pausedAgents(): Set<String> = read(KEY_AGENTS)

    fun isRoomPaused(groupId: String): Boolean = groupId.isNotBlank() && groupId in pausedRooms()

    fun isAgentPaused(agentId: String): Boolean = agentId.isNotBlank() && agentId in pausedAgents()

    fun setRoomPaused(groupId: String, paused: Boolean) {
        if (groupId.isBlank()) return
        val rooms = pausedRooms().toMutableSet()
        if (paused) rooms.add(groupId) else rooms.remove(groupId)
        write(KEY_ROOMS, rooms)
    }

    fun setAgentPaused(agentId: String, paused: Boolean) {
        if (agentId.isBlank()) return
        val agents = pausedAgents().toMutableSet()
        if (paused) agents.add(agentId) else agents.remove(agentId)
        write(KEY_AGENTS, agents)
    }

    /** Переключить паузу комнаты и вернуть новое состояние — так кнопка и экран не разойдутся. */
    fun toggleRoom(groupId: String): Boolean {
        val next = !isRoomPaused(groupId)
        setRoomPaused(groupId, next)
        return next
    }

    fun toggleAgent(agentId: String): Boolean {
        val next = !isAgentPaused(agentId)
        setAgentPaused(agentId, next)
        return next
    }

    /** Полный сброс — часть «Сбросить всё» на экране хранилища. */
    fun clear() {
        write(KEY_ROOMS, emptySet())
        write(KEY_AGENTS, emptySet())
    }
}
