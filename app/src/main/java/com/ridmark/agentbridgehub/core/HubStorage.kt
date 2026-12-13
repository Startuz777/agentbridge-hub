package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.SecretsManager

/**
 * Housekeeping of everything the hub stores on the device.
 *
 * The app keeps no separate cache: messages, tasks, the key journal and the notebooks are data,
 * and the provider settings, hub keys and model groups live in [SecretsManager]. This object is
 * therefore the one place that can drop that data — a single agent's leftovers go with the agent
 * ([OrchestratorBridge.deleteAgent]), while the storage screen in the settings offers the
 * user-level actions below.
 *
 * Every method returns a plain number of removed rows so the UI can report a real result instead
 * of a generic "done".
 */
object HubStorage {

    /** «Очистить историю сообщений» — drops every conversation of every agent and room. */
    suspend fun clearMessages(db: AppDatabase): Int = db.messageDao().clearAll()

    /**
     * «Очистить задачи и журнал» — drops the internal per-agent task rows and the key journal.
     *
     * Neither is user-facing: tasks are bookkeeping and the journal is a diagnostic trail. A
     * deleted agent leaves both behind only until this (or the full reset) removes them.
     */
    suspend fun clearTasksAndJournal(db: AppDatabase): Int =
        db.taskDao().clearAll() + db.keyEventDao().clearAll()

    /**
     * «Сбросить всё» — the in-app equivalent of clearing the app's data.
     *
     * Empties every table and drops every stored preference and secret (hub keys, providers,
     * model groups, responder settings), so the app comes back as a fresh install. The Room file
     * itself stays; only its rows go.
     */
    suspend fun wipeEverything(db: AppDatabase): Int {
        var removed = 0
        removed += db.messageDao().clearAll()
        removed += db.taskDao().clearAll()
        removed += db.keyEventDao().clearAll()
        removed += db.memoryNoteDao().clearAll()
        removed += db.agentGroupDao().clearAllMembers()
        removed += db.agentGroupDao().clearAll()
        removed += FileVault.clearAll(db)
        removed += db.taskLockDao().clearAll()
        removed += db.toolCallDao().clearAll()
        removed += db.taskReportDao().clearAll()
        // `TaskEventDao.clearAll()` returns Unit, so it is called for its effect, not added.
        db.taskEventDao().clearAll()
        removed += db.agentKeyDao().clearAll()
        // Hub keys (hubkey_<agentId>), providers, model groups and responder settings all live in
        // the same encrypted preferences store, so one clear drops them together.
        SecretsManager.clear()
        // Паузы комнат и агентов — тоже настройки оператора: после сброса их быть не должно.
        com.ridmark.agentbridgehub.data.RoomPrefs.clear()
        return removed
    }
}
