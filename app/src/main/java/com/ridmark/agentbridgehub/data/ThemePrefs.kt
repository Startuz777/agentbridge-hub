package com.ridmark.agentbridgehub.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Which palette the app paints with.
 *
 * Not a secret, so a plain SharedPreferences file is enough — no EncryptedSharedPreferences and no
 * DataStore machinery for one string. [Mode.SYSTEM] means «follow the device setting», which is what
 * people expect; before this the app was dark-only and ignored the system entirely.
 */
object ThemePrefs {

    enum class Mode { SYSTEM, DARK, LIGHT }

    private const val FILE = "hub_theme"
    private const val KEY = "mode"

    private var appContext: Context? = null
    private val _mode = MutableStateFlow(Mode.SYSTEM)
    val mode: StateFlow<Mode> = _mode

    fun init(context: Context) {
        appContext = context.applicationContext
        val stored = appContext!!
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY, null)
        _mode.value = runCatching { Mode.valueOf(stored.orEmpty()) }.getOrDefault(Mode.SYSTEM)
    }

    fun set(mode: Mode) {
        _mode.value = mode
        appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY, mode.name)?.apply()
    }

    /** Human label used by the settings row and the picker. */
    fun title(mode: Mode): String = when (mode) {
        Mode.SYSTEM -> "Как в системе"
        Mode.DARK -> "Тёмная"
        Mode.LIGHT -> "Светлая"
    }
}
