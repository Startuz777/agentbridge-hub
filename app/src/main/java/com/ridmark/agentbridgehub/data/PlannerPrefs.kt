package com.ridmark.agentbridgehub.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Внутренний планировщик агента (Ф3) — не системные будильники.
 *
 * Каждое расписание раз в N минут ставит агенту задачу на доску. Храним одной JSON-строкой:
 * записей мало, миграция Room ради них не оправдана.
 */
object PlannerPrefs {

    private const val FILE = "hub_planner"
    private const val KEY = "schedules"
    private const val MIN_EVERY = 5

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    data class Schedule(
        val id: String,
        val agentId: String,
        val prompt: String,
        val everyMinutes: Int,
        val nextRunAt: Long,
        val lastRunAt: Long,
        val lastStatus: String,
        val enabled: Boolean
    )

    private fun load(): JSONArray {
        val raw = appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.getString(KEY, null)
        return runCatching { JSONArray(raw ?: "[]") }.getOrDefault(JSONArray())
    }

    private fun save(array: JSONArray) {
        appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY, array.toString())?.apply()
    }

    fun all(): List<Schedule> {
        val array = load()
        return (0 until array.length()).mapNotNull { index -> toSchedule(array.optJSONObject(index)) }
    }

    /** Добавляет расписание и сразу считает первый запуск от текущего момента. */
    fun add(agentId: String, prompt: String, everyMinutes: Int): Schedule {
        val every = everyMinutes.coerceAtLeast(MIN_EVERY)
        val schedule = Schedule(
            id = "sch-" + UUID.randomUUID().toString().take(8),
            agentId = agentId,
            prompt = prompt,
            everyMinutes = every,
            nextRunAt = System.currentTimeMillis() + every * 60_000L,
            lastRunAt = 0L,
            lastStatus = "",
            enabled = true
        )
        val array = load()
        array.put(toJson(schedule))
        save(array)
        return schedule
    }

    fun remove(id: String): Boolean {
        val array = load()
        val kept = JSONArray()
        var removed = false
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            if (o.optString("id") == id) {
                removed = true
            } else {
                kept.put(o)
            }
        }
        if (removed) save(kept)
        return removed
    }

    private fun toJson(s: Schedule): JSONObject = JSONObject()
        .put("id", s.id)
        .put("agentId", s.agentId)
        .put("prompt", s.prompt)
        .put("everyMinutes", s.everyMinutes)
        .put("nextRunAt", s.nextRunAt)
        .put("lastRunAt", s.lastRunAt)
        .put("lastStatus", s.lastStatus)
        .put("enabled", s.enabled)

    private fun toSchedule(o: JSONObject?): Schedule? {
        if (o == null) return null
        return Schedule(
            id = o.optString("id"),
            agentId = o.optString("agentId"),
            prompt = o.optString("prompt"),
            everyMinutes = o.optInt("everyMinutes", 30),
            nextRunAt = o.optLong("nextRunAt", 0L),
            lastRunAt = o.optLong("lastRunAt", 0L),
            lastStatus = o.optString("lastStatus"),
            enabled = o.optBoolean("enabled", true)
        )
    }

    /** Расписания, срок которых наступил (просроченные тоже срабатывают один раз). */
    fun due(now: Long = System.currentTimeMillis()): List<Schedule> =
        all().filter { it.enabled && it.nextRunAt > 0L && it.nextRunAt <= now }

    /** Включает или выключает расписание, не теряя его настройки. */
    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val array = load()
        var changed = false
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            if (o.optString("id") != id) continue
            o.put("enabled", enabled)
            changed = true
        }
        if (changed) save(array)
        return changed
    }

    /** Ставит срок «сейчас», чтобы «Выполнить сейчас» не ждало следующего тика. */
    fun runNow(id: String): Boolean {
        val array = load()
        var changed = false
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            if (o.optString("id") != id) continue
            o.put("nextRunAt", System.currentTimeMillis())
            o.put("enabled", true)
            changed = true
        }
        if (changed) save(array)
        return changed
    }

    /** Отмечает запуск и переносит следующий срок вперёд от «сейчас», без догоняющих серий. */
    fun markRun(id: String, status: String, now: Long = System.currentTimeMillis()): Schedule? {
        val array = load()
        var updated: Schedule? = null
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            if (o.optString("id") != id) continue
            val every = o.optInt("everyMinutes", 30).coerceAtLeast(MIN_EVERY)
            o.put("lastRunAt", now)
            o.put("nextRunAt", now + every * 60_000L)
            o.put("lastStatus", status)
            updated = toSchedule(o)
        }
        if (updated != null) save(array)
        return updated
    }
}
