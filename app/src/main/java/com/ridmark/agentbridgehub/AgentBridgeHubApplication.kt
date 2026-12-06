package com.ridmark.agentbridgehub

import android.app.Application
import android.os.Build
import androidx.work.Configuration
import androidx.work.WorkManager
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.HubPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import timber.log.Timber

/**
 * AgentBridge Hub — Android multi-agent command center, API hub and orchestrator.
 *
 * Entry point for the application. Responsibilities:
 *  - Initialize logging.
 *  - Initialize the Room database ([AppDatabase]).
 *  - Initialize DataStore-backed preferences ([HubPreferences]).
 *  - Provide a shared application-scoped coroutine context for long-running
 *    hub services (Ktor server, ForegroundService, LLM orchestrators).
 */
class AgentBridgeHubApplication : Application() {

    private val applicationJob = SupervisorJob()
    val applicationScope = CoroutineScope(Dispatchers.IO + applicationJob)

    lateinit var database: AppDatabase
        private set
    lateinit var preferences: HubPreferences
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        } else {
            Timber.plant(object : Timber.Tree() {
                override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                    // In release we intentionally do not write logs to disk to avoid
                    // leaking secrets; only Android system logcat captures them.
                }
            })
        }

        database = AppDatabase.create(this)
        preferences = HubPreferences(this)

        Timber.i("AgentBridge Hub application created")
    }

    override fun onTerminate() {
        super.onTerminate()
        applicationJob.cancel()
    }
}