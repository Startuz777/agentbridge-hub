package com.ridmark.agentbridgehub

import android.app.Application
import android.content.Context
import android.util.Log
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.external.ExternalAgentServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AgentBridgeHubApplication : Application() {

    companion object {
        @Volatile
        private var INSTANCE: AgentBridgeHubApplication? = null

        fun getInstance(): AgentBridgeHubApplication? = INSTANCE

        val db: AppDatabase by lazy { AppDatabase.getInstance(getInstance()!!) }
    }

    override fun onCreate() {
        super.onCreate()
        INSTANCE = this
        Log.d("AgentBridgeHub", "Application onCreate")

        // Start external agent server
        CoroutineScope(Dispatchers.IO).launch {
            val bridge = OrchestratorBridge(db)
            val server = ExternalAgentServer.getInstance(bridge)
            server.start()
            Log.d("AgentBridgeHub", "ExternalAgentServer started on port 8080")
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // MultiDex.install(this) // if needed
    }
}
