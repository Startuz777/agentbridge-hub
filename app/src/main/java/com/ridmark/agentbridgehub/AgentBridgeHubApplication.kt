package com.ridmark.agentbridgehub

import android.app.Application
import android.util.Log
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.data.SecretsManager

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
        // Open the Keystore-backed secret store before anything can read a hub key from it.
        // HubKeyStore silently degrades to "no key" if this fails, so it cannot crash startup.
        SecretsManager.init(this)
        // Non-secret UI preferences (theme mode) live in plain SharedPreferences.
        com.ridmark.agentbridgehub.data.ThemePrefs.init(this)
        // Journal first of all: everything after this line can be read on the Logs screen.
        HubLog.install(filesDir)
        // The shared file vault (filesDir/attachments) must know where it lives before any
        // upload from the server or the UI can arrive.
        com.ridmark.agentbridgehub.core.FileVault.init(this)
        // Termux/Tasker/Shizuku bridges: all three are off by default until the user enables them.
        com.ridmark.agentbridgehub.bridges.SystemBridges.init(this)
        // Bind mode (LAN / loopback only) is read when the hub server starts.
        com.ridmark.agentbridgehub.data.NetworkPrefs.init(this)
        // Decisions are appended to filesDir/memory/DECISIONS.md by every DecisionManager.
        com.ridmark.agentbridgehub.core.DecisionManager.init(this)
        // Turn cap («сколько реплик агентов подряд»): default matches the old constant 2.
        com.ridmark.agentbridgehub.data.TurnPrefs.init(this)
        com.ridmark.agentbridgehub.voice.VoiceEngine.init(this)
        com.ridmark.agentbridgehub.data.VoicePrefs.init(this)
        // Workspace for the agent's fs.* tools (Ф1) must exist before any tool can run.
        com.ridmark.agentbridgehub.core.tools.Workspace.init(this)
        com.ridmark.agentbridgehub.data.ToolsPrefs.init(this)
        // Skills (Ф3) and the internal planner (Ф3) keep their state in plain preferences too.
        com.ridmark.agentbridgehub.data.SkillsPrefs.init(this)
        com.ridmark.agentbridgehub.data.PlannerPrefs.init(this)
        com.ridmark.agentbridgehub.core.tools.BackgroundShell.init(this)
        com.ridmark.agentbridgehub.data.RoomPrefs.init(this)
        // Счётчики вызовов по каждому провайдеру (ключу): запросы, токены, ошибки.
        com.ridmark.agentbridgehub.core.KeyUsageJournal.init(this)
        com.ridmark.agentbridgehub.core.Backup.init(this)
        // Восстановление из архива применяется до открытия базы — иначе Room поднимется на
        // старом файле и подмена произойдёт «на живую».
        runCatching { com.ridmark.agentbridgehub.core.Backup.applyPendingImport(this) }
            .onSuccess { if (it != null) com.ridmark.agentbridgehub.core.HubLog.info("backup", it) }
            .onFailure { com.ridmark.agentbridgehub.core.HubLog.warn("backup", "восстановление не применено: ${'$'}{it.message}") }
        com.ridmark.agentbridgehub.core.skills.SkillStore.init(this)
        // Tool invocation journal (Ф0): one helper writes every row, the settings screen reads them.
        com.ridmark.agentbridgehub.core.ToolCallJournal.init(this)
        HubLog.info("app", "запуск приложения")
        Log.d(TAG, "Application onCreate")
    }

    /** Shared Room instance used by the foreground service and the UI. */
    fun database(): AppDatabase = AppDatabase.getInstance(this)
}