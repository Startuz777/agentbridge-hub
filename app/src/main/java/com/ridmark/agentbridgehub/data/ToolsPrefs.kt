package com.ridmark.agentbridgehub.data

import android.content.Context

/**
 * Whether the in-app agent may call tools at all (Ф1).
 *
 * On by default: the whole point of the hub is an agent that can act. It is a switch and not a
 * hidden constant so an operator can turn the loop off for a provider that rejects `tools` and
 * still chat with the same key.
 */
object ToolsPrefs {

    private const val PREFS = "hub_tools"
    private const val KEY_ENABLED = "tools_enabled"

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(): Boolean = prefs()?.getBoolean(KEY_ENABLED, true) ?: true

    fun setEnabled(value: Boolean) {
        prefs()?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
    }
}
