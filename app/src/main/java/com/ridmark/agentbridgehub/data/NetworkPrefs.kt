package com.ridmark.agentbridgehub.data

import android.content.Context

/**
 * Where the hub server listens.
 *
 * The original brief asked for two bind modes: local only (`127.0.0.1`) and LAN (`0.0.0.0`).
 * The value is a plain, non-secret preference: it only decides which interface Netty opens.
 *
 * The mode is read when the server starts, so a change applies on the next hub start (the app
 * says so instead of pretending the toggle took effect immediately).
 */
object NetworkPrefs {

    private const val PREFS = "hub_network"
    private const val KEY_LAN = "lan_enabled"

    /** Default is LAN, the behaviour every earlier build had. */
    private const val DEFAULT_LAN = true

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** True: the hub is reachable from the local network. False: loopback only. */
    fun lanEnabled(): Boolean = prefs()?.getBoolean(KEY_LAN, DEFAULT_LAN) ?: DEFAULT_LAN

    fun setLanEnabled(value: Boolean) {
        prefs()?.edit()?.putBoolean(KEY_LAN, value)?.apply()
    }

    /** Host Netty must bind: all interfaces for LAN, loopback otherwise. */
    fun bindHost(): String = if (lanEnabled()) "0.0.0.0" else "127.0.0.1"
}
