package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.TurnPrefs
import java.util.concurrent.ConcurrentHashMap

/**
 * Ожидание внешних участников комнаты (Ф4.2).
 *
 * Раунд комнаты не может «ждать» внешнего агента блокирующим циклом: тот отвечает, когда его
 * клиент заберёт сообщение. Поэтому ожидание живёт здесь — маленькой картой «кому и до когда мы
 * должны ответ», которую наполняет запись сообщения в комнату, опустошает ответ агента и
 * проверяет тик службы. По истечении срока комната получает сообщение от хаба: человеку пора
 * вмешаться. Это и есть эскалация — без неё молчащий внешний агент выглядит как зависший раунд.
 */
object RoomWatch {

    /** Кто ещё должен ответить в комнате и когда это перестаёт быть ожиданием. */
    data class Expect(val roomId: String, val agents: Set<String>, val deadline: Long, val escalated: Boolean = false)

    private val rooms = ConcurrentHashMap<String, Expect>()

    /** Срок ожидания (минуты) — из настроек ходов; 0 и меньше выключают ожидание. */
    private fun waitMinutes(): Int = runCatching { TurnPrefs.roomWaitMinutes() }.getOrDefault(5)

    /**
     * Запомнить, что комната ждёт ответа от [agents]. Повторный вызов с новым составом заменяет
     * ожидание целиком — важна последняя реплика, а не история.
     */
    fun expect(roomId: String, agents: Collection<String>) {
        val minutes = waitMinutes()
        if (minutes <= 0 || agents.isEmpty()) {
            rooms.remove(roomId)
            return
        }
        rooms[roomId] = Expect(
            roomId = roomId,
            agents = agents.toSet(),
            deadline = System.currentTimeMillis() + minutes * 60_000L
        )
    }

    /** Агент ответил: снимаем его из ожидания; когда ждать некого — запись уходит. */
    fun satisfied(roomId: String, agentId: String) {
        rooms.computeIfPresent(roomId) { _, current ->
            val rest = current.agents - agentId
            when {
                rest.isEmpty() -> null
                else -> current.copy(agents = rest)
            }
        }
    }

    /** Текущее ожидание комнаты — для панели и для проверки. */
    fun pending(roomId: String): Expect? = rooms[roomId]

    /** Ожидания, у которых истёк срок и о которых ещё не сказали человеку. */
    private fun expired(now: Long): List<Expect> =
        rooms.values.filter { !it.escalated && it.deadline <= now }

    /**
     * Тик службы: просроченные ожидания превращаются в сообщение комнаты от хаба. Просьба к
     * человеку одна на ожидание — повторять каждую минуту значит превратить эскалацию в шум.
     */
    suspend fun tick(bridge: OrchestratorBridge) {
        val due = expired(System.currentTimeMillis())
        if (due.isEmpty()) return
        due.forEach { expect ->
            val names = expect.agents.joinToString(", ")
            val text = "⏳ Внешние участники не ответили за ${waitMinutes()} мин: $names. " +
                "Нужен человек: проверьте клиента агента или снимите его с комнаты."
            val posted = runCatching { bridge.postToRoom(expect.roomId, text) }
            posted.fold(
                onSuccess = {
                    rooms[expect.roomId] = expect.copy(escalated = true)
                    HubLog.warn("room", "эскалация в комнате ${expect.roomId}: не ответили $names")
                },
                onFailure = {
                    HubLog.warn("room", "эскалация не записана (${expect.roomId}): ${it.message}")
                }
            )
        }
    }

    /** Тестовый/сервисный сброс: комната исчезла или её закрыли. */
    fun forget(roomId: String) {
        rooms.remove(roomId)
    }

    /** Снимок для диагностики в тестах и в журнале. */
    fun all(): List<Expect> = rooms.values.toList()
}
