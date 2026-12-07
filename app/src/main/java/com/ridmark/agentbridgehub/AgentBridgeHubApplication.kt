package com.ridmark.agentbridgehub

import android.app.Application
import android.util.Log
import com.ridmark.agentbridgehub.data.AppDatabase

/**
 * Application class.
 *
 * Commit 18 moved the embedded server out of the Application: it is now owned by
 * [com.ridmark.agentbridgehub.bridges.HubForegroundService], so the hub keeps running in the
 * background (and the Application no longer blocks a coroutine on a Netty `start(wait=true)`).
 */
class AgentBridgeHubApplication : Application() {

    companion object {
        private const val TAG = "AgentBridgeHub"

        @Volatile
        private var INSTANCE: AgentBridgeHubApplication? = null

        fun getInstance(): AgentBridgeHubApplication? = INSTANCE
    }

    override fun onCreate() {
        super.onCreate()
        INSTANCE = this
        Log.d(TAG, "Application onCreate")
    }

    /** Shared Room instance used by the foreground service and the UI. */
    fun database(): AppDatabase = AppDatabase.getInstance(this)
}