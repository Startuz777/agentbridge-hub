package com.ridmark.agentbridgehub.data

import android.content.Context
import org.json.JSONObject

/**
 * Какие навыки подключены к какому агенту (Ф3).
 *
 * Хранится одной JSON-строкой в SharedPreferences: список маленький, а отдельная таблица в Room
 * потребовала бы миграцию ради пары строк.
 */
object SkillsPrefs {

    private const val FILE = "hub_skills"
    private const val KEY = "attach"

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun read(): JSONObject {
        val raw = appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.getString(KEY, null)
        return runCatching { JSONObject(raw ?: "{}") }.getOrDefault(JSONObject())
    }

    fun attached(agentId: String): List<String> {
        val array = read().optJSONArray(agentId) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }

    fun all(): Map<String, List<String>> {
        val root = read()
        return root.keys().asSequence().associateWith { key ->
            (0 until (root.optJSONArray(key)?.length() ?: 0))
                .mapNotNull { root.optJSONArray(key)?.optString(it)?.takeIf(String::isNotBlank) }
        }.filterValues { it.isNotEmpty() }
    }

    fun attach(agentId: String, skillId: String) = set(agentId, attached(agentId) + skillId)

    fun detach(agentId: String, skillId: String) = set(agentId, attached(agentId) - skillId)

    fun set(agentId: String, ids: List<String>) {
        val root = read()
        val unique = ids.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (unique.isEmpty()) root.remove(agentId)
        else root.put(agentId, org.json.JSONArray(unique))
        appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY, root.toString())?.apply()
    }
}
