package com.ridmark.agentbridgehub.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * AgentBridge Hub — Room database with all schema entities.
 *
 * Version 3 (Commit 3): added all schema entities.
 * Version 4: the `agents` table gained registration/heartbeat metadata
 *            (displayName, hubKeyHash, hubKeyMasked, lastIp, registeredAt, lastSeenAt,
 *            isOnline). Upgraded in place by [MIGRATION_3_4] — no data is dropped.
 * Version 5: added the `key_events` journal table (hub key lifecycle history). Added in
 *            place by [MIGRATION_4_5] — no data is dropped.
 * Version 6: added the `memory_notes` agent notebook table. Added in place by [MIGRATION_5_6].
 * Version 7: added the `agent_groups` / `agent_group_members` tables and the `groupId` column of
 *            `memory_notes`, so a notebook can be personal or shared by a group. Added in place by
 *            [MIGRATION_6_7] — no data is dropped.
 * Version 8: the `messages` table gained the `groupId` column (empty = a personal 1-on-1 thread,
 *            otherwise a message of a room) plus its `(groupId, timestamp)` index. Added in place by
 *            [MIGRATION_7_8] — no data is dropped and every existing message stays personal.
 * Version 9: the `messages` table gained the provider token usage (`promptTokens`,
 *            `completionTokens`, `totalTokens`) so the chat and the storage screen can show what
 *            the in-app responder actually spent. Added in place by [MIGRATION_8_9] — no data is
 *            dropped and every existing row reads as 0 tokens (nothing was measured before).
 * Version 10: the `agents` table gained the team role (`roleKind`, `roleTitle`), which carries
 *            rights: a coordinator may hand out the floor, an observer never writes. Added in
 *            place by [MIGRATION_9_10] — every existing agent becomes a plain executor.
 * Version 11: the `agents` table gained the engine (`engine`, `providerId`), so an agent can be
 *            answered by a cloud model of this app instead of polling the hub itself. Added in
 *            place by [MIGRATION_10_11] — every existing agent stays `EXTERNAL`.
 * Version 15 (Ф0): added the `tool_calls` journal table (who, what, arguments, outcome, error,
 *            duration, time). Added in place by [MIGRATION_14_15] — no data is dropped and the
 *            journal starts empty, which is the truth: no tool had been invoked before it existed.
 * Version 16 (Ф3 board): the `tasks` table gained `title`, `assignee`, `priority`, `dueAt`.
 * Version 17 (Ф4.1): added the `task_events` history table.
 * Version 18 (Ф4.3): added the `task_reports` table — отчёт как объект с версией, вложениями и
 *            состоянием проверки. Added in place by [MIGRATION_17_18].
 */
@Database(
    entities = [
        KeyEntity::class,
        Project::class,
        Task::class,
        Message::class,
        AgentKey::class,
        KeyEvent::class,
        ProviderConfig::class,
        MemoryDoc::class,
        MemoryNote::class,
        AgentGroup::class,
        AgentGroupMember::class,
        AttachedFile::class,
        PromptTemplate::class,
        TaskLock::class,
        BridgeConfig::class,
        AppSettings::class,
        ToolCallLog::class,
        TaskEvent::class,
        TaskReport::class,
        KeyUsageEntity::class
    ],
    version = 20,
    exportSchema = false
)
@TypeConverters(InstantConverter::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun keyDao(): KeyDao
    abstract fun providerConfigDao(): ProviderConfigDao
    abstract fun taskDao(): TaskDao

    abstract fun taskEventDao(): TaskEventDao
    abstract fun taskReportDao(): TaskReportDao
    abstract fun messageDao(): MessageDao
    abstract fun agentKeyDao(): AgentKeyDao
    abstract fun keyEventDao(): KeyEventDao
    abstract fun taskLockDao(): TaskLockDao
    abstract fun projectDao(): ProjectDao
    abstract fun memoryNoteDao(): MemoryNoteDao
    abstract fun agentGroupDao(): AgentGroupDao

    abstract fun fileDao(): FileDao

    abstract fun toolCallDao(): ToolCallDao

    abstract fun keyUsageDao(): KeyUsageDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "agentbridge_hub.db"
                )
                .addMigrations(
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                    MIGRATION_16_17,
                    MIGRATION_17_18,
                    MIGRATION_18_19,
                    MIGRATION_19_20
                )
                // NOTE: no fallbackToDestructiveMigration on purpose. It silently wiped the whole
                // database once, when a migration existed but was not registered above: Room found
                // no path and recreated the file. A missing migration must now fail loudly on open
                // (and be fixed), never quietly destroy the user's data.
                .build().also { INSTANCE = it }
            }
        }

        /**
         * Schema 3 -> 4: the `agents` table gained registration/heartbeat columns.
         *
         * Existing rows are kept; the new columns fall back to empty strings and epoch 0
         * (rendered as "—" in the dashboard) until the agent talks to the hub again.
         * The column list, affinity and nullability match the [AgentKey] entity exactly.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agents ADD COLUMN displayName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agents ADD COLUMN hubKeyHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agents ADD COLUMN hubKeyMasked TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agents ADD COLUMN lastIp TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agents ADD COLUMN registeredAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agents ADD COLUMN lastSeenAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agents ADD COLUMN isOnline INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Schema 4 -> 5: new `key_events` journal table.
         *
         * Purely additive — no existing table is touched and no row is dropped. The table has
         * no foreign key on `agents` on purpose: the journal must survive the deletion of the
         * agent it describes. `IF NOT EXISTS` keeps the statement safe to re-run.
         */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Column list mirrors the KeyEvent entity (and Room's generated DDL) exactly.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `key_events` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`agentId` TEXT NOT NULL, " +
                        "`event` TEXT NOT NULL, " +
                        "`at` INTEGER NOT NULL, " +
                        "`detail` TEXT NOT NULL)"
                )
            }
        }
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Purely additive: the agent notebooks. Column list mirrors the MemoryNote entity
                // (and Room's generated DDL) exactly; `IF NOT EXISTS` keeps it safe to re-run.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_notes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`agentId` TEXT NOT NULL, " +
                        "`scope` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_memory_notes_agentId_scope` " +
                        "ON `memory_notes` (`agentId`, `scope`)"
                )
            }
        }

        /**
         * Schema 6 -> 7: groups and shared notebooks.
         *
         * Three additive changes, no data dropped: the two group tables, the `groupId` column of
         * `memory_notes` (existing rows are personal notebooks, so they default to `''`), and the
         * index the shared half of a notebook is read through. `IF NOT EXISTS` keeps every
         * statement safe to re-run; `ALTER TABLE ... ADD COLUMN` is the only way to widen a table
         * in SQLite and is a no-op for the rows already stored.
         */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `memory_notes` ADD COLUMN `groupId` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_memory_notes_groupId_scope` " +
                        "ON `memory_notes` (`groupId`, `scope`)"
                )
                // Column lists mirror the AgentGroup / AgentGroupMember entities (and Room's
                // generated DDL) exactly.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_groups` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`groupId` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`createdBy` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_group_members` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`groupId` TEXT NOT NULL, " +
                        "`agentId` TEXT NOT NULL, " +
                        "`speakMode` TEXT NOT NULL, " +
                        "`joinedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_agent_group_members_groupId_agentId` " +
                        "ON `agent_group_members` (`groupId`, `agentId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_agent_group_members_agentId` " +
                        "ON `agent_group_members` (`agentId`)"
                )
            }
        }

        /**
         * Schema 7 -> 8: the room column of `messages`.
         *
         * Purely additive: one column (every existing message is a 1-on-1 message, so it defaults
         * to the empty string) and the index rooms are read through, named exactly as Room
         * generates it for `@Entity(indices = [Index(value = ["groupId", "timestamp"])])`.
         */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `groupId` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_messages_groupId_timestamp` " +
                        "ON `messages` (`groupId`, `timestamp`)"
                )
            }
        }

        /**
         * Schema 8 -> 9: the `messages` table gained the provider token usage.
         *
         * Purely additive: three INTEGER columns default to 0, which is exactly right for every
         * row written before the app started measuring — nothing was reported for them. The
         * column names, affinity and defaults match the [Message] entity exactly, so Room's
         * schema validation accepts the result.
         */
        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN promptTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN completionTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN totalTokens INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Schema 9 -> 10: the `agents` table gained the team role.
         *
         * Purely additive. The default `MEMBER` is the safe choice: an existing agent becomes a
         * plain executor, never a coordinator, so upgrading cannot silently hand anyone the right
         * to assign work. The operator grants `LEAD` explicitly.
         */
        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agents ADD COLUMN roleKind TEXT NOT NULL DEFAULT 'MEMBER'")
                db.execSQL("ALTER TABLE agents ADD COLUMN roleTitle TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * Schema 10 -> 11: the `agents` table gained the engine.
         *
         * Purely additive, and `EXTERNAL` is the safe default: an existing agent keeps behaving
         * exactly as before (it polls the hub itself) instead of suddenly being answered by a cloud
         * model. The operator switches an agent to `BUILTIN` explicitly.
         */
        /**
         * Schema 11 -> 12: context compaction.
         *
         * `isArchived = 0` keeps every existing message visible, so an update changes nothing
         * until the operator (or `/compact`) folds old rows into a summary.
         */
        /**
         * Schema 12 -> 13: OCR columns for the file vault (§10).
         *
         * Existing rows keep `ocrDone = 0`, so an update never claims text that was never
         * recognised; the vault runs OCR lazily on the next read of an image instead.
         */
        /**
         * Schema 13 -> 14: an explicit «прочитано» timestamp per message (§7).
         *
         * NULL for every existing row: the hub never asked for an ack before, so it must not
         * pretend any old message was read.
         */
        val MIGRATION_13_14: Migration = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN readAt INTEGER")
            }
        }

        /**
         * Schema 14 -> 15 (Ф0): the tool invocation journal.
         *
         * The column list, affinity and nullability match [ToolCallLog] exactly; the index is the
         * one Room derives from the entity's `@Index`, named the way Room names it
         * (`index_<table>_<column>`), otherwise Room would fail the schema hash check on open.
         */
        /**
         * Schema 15 -> 16 (Ф3): task fields the board needs — title, assignee, priority, deadline.
         *
         * NULL-free defaults keep the existing rows valid without a data rewrite; `dueAt` stays
         * nullable because «без срока» is a real state, not a missing value.
         */
        /**
         * Schema 16 -> 17 (Ф4.1): task history. A separate table keeps the task row cheap and lets
         * the board show who moved a card and when, including transitions written by agents.
         */
        val MIGRATION_18_19: Migration = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Всем существующим агентам область «operator»: ключи уже выданы и ломать их
                // нельзя. Ограничение получают только агенты, созданные после Ф5.
                db.execSQL("ALTER TABLE `agents` ADD COLUMN `scope` TEXT NOT NULL DEFAULT 'operator'")
            }
        }

        /**
         * Schema 19 -> 20: per-key usage counters. One row per provider record; `requests` counts
         * every model call, `okCount`/`failCount` split it, token columns carry what the provider
         * reported. Column definitions match [KeyUsageEntity] exactly for the schema hash check.
         */
        val MIGRATION_19_20: Migration = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `key_usage` (" +
                        "`providerId` TEXT NOT NULL, `requests` INTEGER NOT NULL DEFAULT 0, " +
                        "`okCount` INTEGER NOT NULL DEFAULT 0, `failCount` INTEGER NOT NULL DEFAULT 0, " +
                        "`promptTokens` INTEGER NOT NULL DEFAULT 0, " +
                        "`completionTokens` INTEGER NOT NULL DEFAULT 0, " +
                        "`lastUsedAt` INTEGER NOT NULL DEFAULT 0, " +
                        "`lastError` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`providerId`))"
                )
            }
        }

        val MIGRATION_17_18: Migration = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `task_reports` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`reportId` TEXT NOT NULL, `taskId` TEXT NOT NULL, `agentId` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, `attachments` TEXT NOT NULL DEFAULT '', " +
                        "`version` INTEGER NOT NULL DEFAULT 1, " +
                        "`status` TEXT NOT NULL DEFAULT 'SUBMITTED', " +
                        "`createdAt` INTEGER NOT NULL, `reviewedAt` INTEGER, " +
                        "`reviewedBy` TEXT NOT NULL DEFAULT '', " +
                        "`reviewNote` TEXT NOT NULL DEFAULT '')"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_task_reports_taskId` ON `task_reports` (`taskId`)"
                )
            }
        }

        val MIGRATION_16_17: Migration = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `task_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`taskId` TEXT NOT NULL, `at` INTEGER NOT NULL, `actor` TEXT NOT NULL, " +
                        "`fromStatus` TEXT, `toStatus` TEXT, `note` TEXT NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_events_taskId` ON `task_events` (`taskId`)")
            }
        }

        val MIGRATION_15_16: Migration = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN title TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN assignee TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN priority TEXT NOT NULL DEFAULT 'normal'")
                db.execSQL("ALTER TABLE tasks ADD COLUMN dueAt INTEGER")
            }
        }

        val MIGRATION_14_15: Migration = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tool_calls` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`tool` TEXT NOT NULL, " +
                        "`actor` TEXT NOT NULL, " +
                        "`projectId` TEXT NOT NULL, " +
                        "`argsJson` TEXT NOT NULL, " +
                        "`success` INTEGER NOT NULL, " +
                        "`resultSummary` TEXT NOT NULL, " +
                        "`error` TEXT, " +
                        "`durationMs` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tool_calls_createdAt` " +
                        "ON `tool_calls` (`createdAt`)"
                )
            }
        }

        val MIGRATION_12_13: Migration = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE attached_files ADD COLUMN extractedText TEXT")
                db.execSQL("ALTER TABLE attached_files ADD COLUMN ocrDone INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN isArchived INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agents ADD COLUMN engine TEXT NOT NULL DEFAULT 'EXTERNAL'")
                db.execSQL("ALTER TABLE agents ADD COLUMN providerId TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}

/**
 * DAO for API key entities.
 */
@Dao
interface KeyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(key: KeyEntity): Long

    @Query("SELECT * FROM keys ORDER BY created_at DESC")
    fun getAllKeys(): Flow<List<KeyEntity>>

    @Query("SELECT * FROM keys WHERE id = :id")
    fun getKeyById(id: Long): KeyEntity?

    @Query("DELETE FROM keys WHERE id = :id")
    suspend fun deleteKey(id: Long): Int

    @Query("UPDATE keys SET label = :label, last_refresh_at = :now WHERE id = :id")
    suspend fun updateLabel(id: Long, label: String, now: Instant): Int

    @Query("UPDATE keys SET quota_used = :used, quota_limit = :limit, free_daily_requests = :fd, free_monthly_credits = :fm, used_daily_requests = :ud, used_monthly_credits = :um, balance_usd = :bal, http_code = :code, last_refresh_at = :now WHERE id = :id")
    suspend fun updateQuotaResult(
        id: Long, used: Long, limit: Long,
        fd: Int, fm: Int, ud: Int, um: Int,
        bal: Double, code: Int, now: Instant
    ): Int
}

/**
 * DAO for ProviderConfig entities.
 */
@Dao
interface ProviderConfigDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: ProviderConfig): Long

    @Query("SELECT * FROM provider_configs WHERE providerId = :providerId")
    suspend fun getByProviderId(providerId: String): ProviderConfig?

    @Query("SELECT * FROM provider_configs WHERE enabled = 1")
    fun getEnabledProviders(): Flow<List<ProviderConfig>>

    @Query("SELECT * FROM provider_configs")
    fun getAll(): Flow<List<ProviderConfig>>

    @Query("DELETE FROM provider_configs WHERE providerId = :providerId")
    suspend fun delete(providerId: String): Int
}

/**
 * DAO for Task entities.
 */

/** Task history (Ф4.1): an append-only trail of status moves that both UI and agents read. */
@Dao
interface TaskEventDao {
    @Insert
    suspend fun insert(event: TaskEvent): Long

    @Query("SELECT * FROM task_events WHERE taskId = :taskId ORDER BY at DESC LIMIT :limit")
    suspend fun forTask(taskId: String, limit: Int = 50): List<TaskEvent>

    @Query("SELECT * FROM task_events ORDER BY at DESC LIMIT :limit")
    suspend fun recent(limit: Int = 100): List<TaskEvent>

    @Query("DELETE FROM task_events")
    suspend fun clearAll()

    /** Удаление истории одной задачи — вместе с самой задачей. */
    @Query("DELETE FROM task_events WHERE taskId = :taskId")
    suspend fun forTaskDelete(taskId: String): Int
}


/**
 * DAO отчётов по задачам (Ф4.3).
 *
 * Версии не перезаписываются: новая сдача добавляет строку с `version + 1`, проверка меняет
 * только состояние уже сданной версии. Поэтому «нужны правки» и последующая приёмка видны как
 * две отметки на одном отчёте, а не как потерянный текст.
 */
@Dao
interface TaskReportDao {
    @Insert
    suspend fun insert(report: TaskReport): Long

    @Query("SELECT * FROM task_reports WHERE taskId = :taskId ORDER BY version DESC LIMIT :limit")
    suspend fun forTask(taskId: String, limit: Int = 20): List<TaskReport>

    @Query("SELECT * FROM task_reports WHERE reportId = :reportId LIMIT 1")
    suspend fun byReportId(reportId: String): TaskReport?

    @Query("SELECT * FROM task_reports WHERE taskId = :taskId ORDER BY version DESC LIMIT 1")
    suspend fun latest(taskId: String): TaskReport?

    @Query("SELECT * FROM task_reports ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int = 50): List<TaskReport>

    /** Сколько отчётов агент сдал с момента [since] — защита от спама. */
    @Query("SELECT COUNT(*) FROM task_reports WHERE agentId = :agentId AND createdAt >= :since")
    suspend fun countSince(agentId: String, since: java.time.Instant): Int

    @Query("SELECT MAX(version) FROM task_reports WHERE taskId = :taskId")
    suspend fun maxVersion(taskId: String): Int?

    /** Отчёты уходят вместе с задачей. */
    @Query("DELETE FROM task_reports WHERE taskId = :taskId")
    suspend fun forTaskDelete(taskId: String): Int

    @Query(
        "UPDATE task_reports SET status = :status, reviewedAt = :at, reviewedBy = :by, " +
            "reviewNote = :note WHERE reportId = :reportId"
    )
    suspend fun markReviewed(
        reportId: String,
        status: String,
        at: java.time.Instant,
        by: String,
        note: String
    ): Int

    @Query("DELETE FROM task_reports")
    suspend fun clearAll(): Int
}

@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: Task): Long

    @Query("SELECT * FROM tasks WHERE taskId = :taskId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getByTaskId(taskId: String, limit: Int = 100): List<Task>

    @Query("UPDATE tasks SET status = :status, updatedAt = :now WHERE taskId = :taskId")
    suspend fun updateStatus(taskId: String, status: String, now: Instant): Int

    /**
     * Board edit (Ф3): title, owner, priority and deadline, without touching status or the
     * usage counters that the orchestrator keeps in the same row.
     */
    @Query(
        "UPDATE tasks SET title = :title, assignee = :assignee, priority = :priority, " +
            "dueAt = :dueAt, updatedAt = :now WHERE taskId = :taskId"
    )
    suspend fun updateDetails(
        taskId: String,
        title: String,
        assignee: String,
        priority: String,
        dueAt: Long?,
        now: Instant
    ): Int

    @Query("SELECT * FROM tasks WHERE taskId = :taskId")
    fun getByTaskIdFlow(taskId: String): Flow<List<Task>>

    /** Tasks of one project, newest first — used by `GET /api/v1/projects/{pid}/tasks`. */
    @Query("SELECT * FROM tasks WHERE projectId = :projectId ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun getByProject(projectId: String, limit: Int = 50): List<Task>

    /** All recent tasks, newest first — used by the hub dashboard. */
    @Query("SELECT * FROM tasks ORDER BY updatedAt DESC LIMIT :limit")
    fun getRecentTasksFlow(limit: Int = 20): Flow<List<Task>>

    @Query("SELECT COUNT(*) FROM tasks")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM tasks")
    fun countFlow(): Flow<Int>

    @Query("DELETE FROM tasks WHERE taskId = :taskId")
    suspend fun deleteTask(taskId: String): Int

    /** Deletes every task row — the «Очистить задачи» action on the storage screen. */
    @Query("DELETE FROM tasks")
    suspend fun clearAll(): Int
}

/**
 * DAO for Message entities.
 */
@Dao
interface MessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: Message): Long

    @Query(
        "SELECT * FROM messages WHERE taskId = :taskId AND isArchived = 0 " +
            "ORDER BY timestamp DESC LIMIT :limit"
    )
    suspend fun getByTaskId(taskId: String, limit: Int = 100): List<Message>

    /** Folds every non-archived row of the task up to [upToId] into the archive. */
    @Query("UPDATE messages SET isArchived = 1 WHERE taskId = :taskId AND id <= :upToId AND isArchived = 0")
    suspend fun archiveUpTo(taskId: String, upToId: Long): Int

    @Query("SELECT COUNT(*) FROM messages WHERE taskId = :taskId AND isArchived = 1")
    suspend fun archivedCount(taskId: String): Int

    /** Oldest-first live rows of one task — what compaction reads before folding them. */
    @Query(
        "SELECT * FROM messages WHERE taskId = :taskId AND isArchived = 0 " +
            "ORDER BY timestamp ASC, id ASC LIMIT :limit"
    )
    suspend fun getActiveAsc(taskId: String, limit: Int): List<Message>

    @Query("DELETE FROM messages WHERE taskId = :taskId AND id < :keepFromId")
    suspend fun trimOldMessages(taskId: String, keepFromId: Long): Int

    /**
     * Deletes the whole conversation of one task (the «Очистить историю» action in the chat).
     * Returns the number of deleted rows; the task row itself is kept.
     */
    @Query("DELETE FROM messages WHERE taskId = :taskId")
    suspend fun clearTask(taskId: String): Int

    /**
     * Deletes every message of every conversation — the «Очистить историю сообщений» action on
     * the storage screen. Returns the number of deleted rows.
     */
    @Query("DELETE FROM messages")
    suspend fun clearAll(): Int

    /** Live messages of one project — the counter shown by `GET /api/v1/projects/{pid}`. */
    @Query("SELECT COUNT(*) FROM messages WHERE projectId = :projectId AND isArchived = 0")
    suspend fun countActiveByProject(projectId: String): Int

    /**
     * Live conversation of one agent, oldest first — feeds the chat screen.
     *
     * Room re-runs the query on every insert, so a message written by the hub (UI) or by the
     * agent (`POST /agent/{key}/messages`) shows up in the chat without any refresh call.
     */
    @Query(
        "SELECT * FROM messages WHERE taskId = :taskId AND isArchived = 0 " +
            "ORDER BY timestamp ASC, id ASC LIMIT :limit"
    )
    fun getByTaskIdFlow(taskId: String, limit: Int = 500): Flow<List<Message>>

    /** Same, but across every agent — used by the "все агенты" chat filter. */
    @Query("SELECT * FROM messages ORDER BY timestamp ASC, id ASC LIMIT :limit")
    fun getAllMessagesFlow(limit: Int = 500): Flow<List<Message>>

    /** Latest messages across all tasks — used by the hub dashboard. */
    @Query("SELECT * FROM messages ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentMessagesFlow(limit: Int = 20): Flow<List<Message>>

    // ------------------------------------------------------------------ rooms
    //
    // A room message is one row shared by every member of the group (`groupId` names the room),
    // so its `taskId` is only an identifier (`room-<groupId>`) and never a `tasks` row.

    /** Newest [limit] messages of a room, newest first. */
    @Query(
        "SELECT * FROM messages WHERE groupId = :groupId AND isArchived = 0 " +
            "ORDER BY timestamp DESC, id DESC LIMIT :limit"
    )
    suspend fun getByGroupId(groupId: String, limit: Int = 100): List<Message>

    /** Live room feed, oldest first — the shape a chat screen renders. */
    @Query(
        "SELECT * FROM messages WHERE groupId = :groupId AND isArchived = 0 " +
            "ORDER BY timestamp ASC, id ASC LIMIT :limit"
    )
    fun getByGroupIdFlow(groupId: String, limit: Int = 500): Flow<List<Message>>

    /**
     * Newest [limit] messages of an agent's personal thread **and** of every room it belongs to.
     *
     * `IN (:groupIds)` must never be called with an empty list (Room expands it to `IN ()`, which
     * SQLite rejects) — callers use [getByTaskId] when the agent is in no group.
     */
    @Query(
        "SELECT * FROM messages WHERE taskId = :taskId OR groupId IN (:groupIds) " +
            "ORDER BY timestamp DESC, id DESC LIMIT :limit"
    )
    suspend fun getByTaskIdAndGroups(taskId: String, groupIds: List<String>, limit: Int): List<Message>

    /** Agent ack: «this message was actually read at [at]». Idempotent — the first ack wins. */
    @Query("UPDATE messages SET readAt = :at WHERE id = :id AND readAt IS NULL")
    suspend fun markRead(id: Long, at: Long): Int

    /** One message by its row id — used by the decision endpoint, which approves a message. */
    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun byId(id: Long): Message?

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM messages")
    fun countFlow(): Flow<Int>

    /**
     * Total tokens the in-app responder reported across every message, or 0 when nothing was
     * measured (messages written by the human or by an external agent carry no usage).
     */
    @Query("SELECT COALESCE(SUM(totalTokens), 0) FROM messages")
    suspend fun tokensTotal(): Int
}

/**
 * DAO for AgentKey entities.
 */
@Dao
interface AgentKeyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(agentKey: AgentKey): Long

    @Query("SELECT * FROM agents WHERE agentId = :agentId")
    suspend fun getByAgentId(agentId: String): AgentKey?

    @Query("SELECT * FROM agents WHERE keyId = :keyId")
    suspend fun getByKeyId(keyId: String): AgentKey?

    /** Агент по SHA-256 предъявленного ключа — из него берётся область прав (Ф5). */
    @Query("SELECT * FROM agents WHERE hubKeyHash = :hash LIMIT 1")
    suspend fun getByHubKeyHash(hash: String): AgentKey?

    @Query("UPDATE agents SET status = :status WHERE agentId = :agentId")
    suspend fun updateStatus(agentId: String, status: String): Int

    /** Heartbeat: bumps the last-seen timestamp and the online flag. */
    @Query("UPDATE agents SET lastSeenAt = :now, isOnline = :online WHERE agentId = :agentId")
    suspend fun touch(agentId: String, now: Instant, online: Boolean): Int

    /** Called when the hub stops — nobody is connected any more. */
    @Query("UPDATE agents SET isOnline = 0")
    suspend fun markAllOffline(): Int

    /**
     * Heartbeat decay: an agent that has not been heard from for longer than [thresholdMs]
     * (i.e. its `lastSeenAt` is older than `now - thresholdMs`) stops being reported online.
     *
     * `lastSeenAt` is stored as epoch milliseconds, so the arithmetic happens in SQL and the
     * row set never has to be loaded into memory. Returns the number of rows flipped.
     */
    @Query("UPDATE agents SET isOnline = 0 WHERE isOnline = 1 AND lastSeenAt < :now - :thresholdMs")
    suspend fun markOfflineIfStale(thresholdMs: Long, now: Long): Int

    @Query("SELECT COUNT(*) FROM agents")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM agents")
    fun countFlow(): Flow<Int>

    /** Agents that belong to one project — used by `GET /api/v1/projects/{pid}`. */
    @Query("SELECT * FROM agents WHERE projectId = :projectId ORDER BY lastSeenAt DESC, agentId ASC")
    suspend fun getByProject(projectId: String): List<AgentKey>

    /** All registered agents, most recently active first — used by the hub dashboard. */
    @Query("SELECT * FROM agents ORDER BY lastSeenAt DESC, agentId ASC")
    fun getAllAgentsFlow(): Flow<List<AgentKey>>

    /** Тот же список, но одним запросом — для `GET /api/v1/agents` (Ф5). */
    @Query("SELECT * FROM agents ORDER BY lastSeenAt DESC, agentId ASC LIMIT :limit")
    suspend fun all(limit: Int = 200): List<AgentKey>

    /** Live record of one agent (0 or 1 rows) — used by the agent detail pane. */
    @Query("SELECT * FROM agents WHERE agentId = :agentId LIMIT 1")
    fun getByAgentIdFlow(agentId: String): Flow<List<AgentKey>>

    /** Removes an agent and its registration binding (the chat history stays in `messages`). */
    @Query("DELETE FROM agents WHERE agentId = :agentId")
    suspend fun deleteAgent(agentId: String): Int

    /** Every registered agent id — needed to drop the per-agent hub keys on a full reset. */
    @Query("SELECT agentId FROM agents")
    suspend fun allAgentIds(): List<String>

    /** Deletes every agent row — the «Сбросить всё» action on the storage screen. */
    @Query("DELETE FROM agents")
    suspend fun clearAll(): Int
}

/**
 * DAO for the hub key lifecycle journal ([KeyEvent]).
 *
 * Entries are append-only and keyed by `agentId`, so the journal of a deleted agent is still
 * readable (that is exactly why the table has no foreign key).
 */
@Dao
interface KeyEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: KeyEvent): Long

    /** Newest events of one agent, newest first. */
    @Query("SELECT * FROM key_events WHERE agentId = :agentId ORDER BY at DESC, id DESC LIMIT :limit")
    suspend fun getByAgentId(agentId: String, limit: Int = 5): List<KeyEvent>

    /** Live version of [getByAgentId] — the agent card refreshes itself after every event. */
    @Query("SELECT * FROM key_events WHERE agentId = :agentId ORDER BY at DESC, id DESC LIMIT :limit")
    fun getByAgentIdFlow(agentId: String, limit: Int = 5): Flow<List<KeyEvent>>

    /** Drops the journal of one agent — called when the agent itself is deleted. */
    @Query("DELETE FROM key_events WHERE agentId = :agentId")
    suspend fun deleteByAgentId(agentId: String): Int

    /** Deletes the whole key journal — «Очистить задачи и журнал» on the storage screen. */
    @Query("DELETE FROM key_events")
    suspend fun clearAll(): Int

    @Query("SELECT COUNT(*) FROM key_events")
    suspend fun count(): Int
}

/**
 * DAO for TaskLock entities.
 */
@Dao
interface TaskLockDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lock: TaskLock): Long

    @Query("SELECT * FROM task_locks WHERE taskId = :taskId AND isActive = 1")
    suspend fun getActiveLock(taskId: String): TaskLock?

    /** Захваты задачи снимаются вместе с задачей, иначе останутся висеть вечные локи. */
    @Query("DELETE FROM task_locks WHERE taskId = :taskId")
    suspend fun forTaskDelete(taskId: String): Int

    @Query("DELETE FROM task_locks WHERE taskId = :taskId AND owner = :owner")
    suspend fun deleteLock(taskId: String, owner: String): Int

    /** One lock by its numeric id — `DELETE /locks/{id}` releases exactly this row. */
    @Query("SELECT * FROM task_locks WHERE id = :id")
    suspend fun byId(id: Long): TaskLock?

    /** Every lock that is still held, newest first — the «кто держит задачу» view. */
    @Query("SELECT * FROM task_locks WHERE isActive = 1 ORDER BY acquiredAt DESC LIMIT :limit")
    suspend fun active(limit: Int = 100): List<TaskLock>

    /** Releases a lock without deleting the row, so the history of who held it survives. */
    @Query("UPDATE task_locks SET isActive = 0 WHERE id = :id")
    suspend fun deactivate(id: Long): Int

    /** Drops every lock — part of the full reset on the storage screen. */
    @Query("DELETE FROM task_locks")
    suspend fun clearAll(): Int
}

/**
 * DAO for the tool invocation journal (Ф0).
 *
 * Append-only from the app's side: rows are written by [com.ridmark.agentbridgehub.core.ToolCallJournal]
 * and the only bulk operation is the full reset, matching every other table on the storage screen.
 */
@Dao
interface ToolCallDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ToolCallLog): Long

    /** Newest first — the order the journal screen shows. */
    @Query("SELECT * FROM tool_calls ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ToolCallLog>

    /** Live list for the UI; Room re-runs it on every insert. */
    @Query("SELECT * FROM tool_calls ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun recentFlow(limit: Int = 200): Flow<List<ToolCallLog>>

    @Query("SELECT COUNT(*) FROM tool_calls")
    suspend fun count(): Int

    @Query("DELETE FROM tool_calls")
    suspend fun clearAll(): Int
}

/**
 * DAO for Project entities.
 */
@Dao
interface ProjectDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: Project): Long

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun getById(id: Long): Project?

    @Query("SELECT * FROM projects WHERE name = :name")
    suspend fun getByName(name: String): Project?
}

/**
 * Room TypeConverter to persist [Instant] as epoch milliseconds (Long).
 */
class InstantConverter {
    @TypeConverter
    fun fromInstant(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun fromEpochMillis(millis: Long?): Instant? = millis?.let { Instant.ofEpochMilli(it) }
}

@Entity(tableName = "keys")
data class KeyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String,
    val key: String,
    val provider: String,
    val quota_used: Long = 0L,
    val quota_limit: Long = 0L,
    val free_daily_requests: Long = 0L,
    val free_monthly_credits: Long = 0L,
    val used_daily_requests: Long = 0L,
    val used_monthly_credits: Long = 0L,
    val balance_usd: Double = 0.0,
    val http_code: Int = -1,
    val last_refresh_at: Instant = Instant.now(),
    val created_at: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

/**
 * DAO for agent notebooks («единая нить»).
 *
 * Append-only by design: there is no update method, and the only deletes are the retention trim
 * (oldest records once a notebook grows past its cap) and the cleanup of a notebook whose owner is
 * gone — an agent that no longer exists, or a group that has been removed.
 *
 * A personal notebook is keyed by `agentId`, a shared one by `groupId`; both carry the scope, so
 * the two halves can never be confused. The `IN (:groupIds)` queries must never be called with an
 * empty list: Room expands it to `IN ()`, which SQLite rejects — callers check for an empty group
 * list first.
 */
@Dao
interface MemoryNoteDao {

    @Insert
    suspend fun insert(note: MemoryNote): Long

    /** Newest records first, capped by [limit]. */
    @Query("SELECT * FROM memory_notes WHERE agentId = :agentId AND scope = :scope ORDER BY id DESC LIMIT :limit")
    suspend fun newest(agentId: String, scope: String, limit: Int): List<MemoryNote>

    @Query("SELECT COUNT(*) FROM memory_notes WHERE agentId = :agentId AND scope = :scope")
    suspend fun count(agentId: String, scope: String): Int

    /** Id of the record at [offset] (0 = newest), or `null` when the notebook is shorter. */
    @Query("SELECT id FROM memory_notes WHERE agentId = :agentId AND scope = :scope ORDER BY id DESC LIMIT 1 OFFSET :offset")
    suspend fun idAtOffset(agentId: String, scope: String, offset: Int): Long?

    @Query("DELETE FROM memory_notes WHERE agentId = :agentId AND scope = :scope AND id <= :upToId")
    suspend fun deleteUpTo(agentId: String, scope: String, upToId: Long): Int

    /** Newest records of every group in [groupIds], newest first. Never call with an empty list. */
    @Query("SELECT * FROM memory_notes WHERE scope = :scope AND groupId IN (:groupIds) ORDER BY id DESC LIMIT :limit")
    suspend fun newestInGroups(groupIds: List<String>, scope: String, limit: Int): List<MemoryNote>

    /** Total records across the given groups. Never call with an empty list. */
    @Query("SELECT COUNT(*) FROM memory_notes WHERE scope = :scope AND groupId IN (:groupIds)")
    suspend fun countInGroups(groupIds: List<String>, scope: String): Int

    @Query("SELECT id FROM memory_notes WHERE scope = :scope AND groupId = :groupId ORDER BY id DESC LIMIT 1 OFFSET :offset")
    suspend fun idAtOffsetInGroup(groupId: String, scope: String, offset: Int): Long?

    @Query("DELETE FROM memory_notes WHERE scope = :scope AND groupId = :groupId AND id <= :upToId")
    suspend fun deleteUpToInGroup(groupId: String, scope: String, upToId: Long): Int

    /**
     * Drops the personal notebook of an agent that no longer exists. Nothing else can read those
     * rows once the agent's hub key is gone, so leaving them would be a plain leak.
     */
    @Query("DELETE FROM memory_notes WHERE agentId = :agentId AND scope = :scope")
    suspend fun deleteByAgent(agentId: String, scope: String): Int

    /** Drops the whole shared notebook of a group that has been removed. */
    @Query("DELETE FROM memory_notes WHERE scope = :scope AND groupId = :groupId")
    suspend fun deleteByGroup(groupId: String, scope: String): Int

    /**
     * Live view of one notebook, newest first — the agent card renders it as a thread, so the
     * screen refreshes itself on every append.
     */
    @Query("SELECT * FROM memory_notes WHERE agentId = :agentId AND scope = :scope ORDER BY id DESC LIMIT :limit")
    fun newestFlow(agentId: String, scope: String, limit: Int): Flow<List<MemoryNote>>

    /** Live view of a group notebook, newest first. */
    @Query("SELECT * FROM memory_notes WHERE scope = :scope AND groupId = :groupId ORDER BY id DESC LIMIT :limit")
    fun groupFlow(groupId: String, scope: String, limit: Int): Flow<List<MemoryNote>>

    /** Deletes every notebook record — the «Сбросить всё» action on the storage screen. */
    @Query("DELETE FROM memory_notes")
    suspend fun clearAll(): Int
}

/**
 * DAO for groups and their membership.
 *
 * The member list is the single permission system of the project: it decides who reads a shared
 * notebook and who may write to it (see `AgentGroups.canWrite`). Groups are created and staffed by
 * the human operator only.
 */
@Dao
interface AgentGroupDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: AgentGroup): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMember(member: AgentGroupMember): Long

    @Query("SELECT * FROM agent_groups WHERE groupId = :groupId")
    suspend fun getById(groupId: String): AgentGroup?

    @Query("SELECT * FROM agent_groups ORDER BY createdAt ASC, id ASC")
    suspend fun all(): List<AgentGroup>

    @Query("DELETE FROM agent_groups WHERE groupId = :groupId")
    suspend fun delete(groupId: String): Int

    @Query("SELECT * FROM agent_group_members WHERE groupId = :groupId ORDER BY joinedAt ASC, id ASC")
    suspend fun members(groupId: String): List<AgentGroupMember>

    @Query("SELECT * FROM agent_group_members WHERE groupId = :groupId AND agentId = :agentId LIMIT 1")
    suspend fun member(groupId: String, agentId: String): AgentGroupMember?

    /** Groups the agent belongs to, stable order — the read path of the shared notebook. */
    @Query("SELECT groupId FROM agent_group_members WHERE agentId = :agentId ORDER BY groupId ASC")
    suspend fun groupIdsOf(agentId: String): List<String>

    @Query("DELETE FROM agent_group_members WHERE groupId = :groupId AND agentId = :agentId")
    suspend fun deleteMember(groupId: String, agentId: String): Int

    @Query("DELETE FROM agent_group_members WHERE groupId = :groupId")
    suspend fun deleteMembers(groupId: String): Int

    /** Called when an agent is deleted: no dead memberships are left behind. */
    @Query("DELETE FROM agent_group_members WHERE agentId = :agentId")
    suspend fun deleteMembershipsOf(agentId: String): Int

    /** Drops every group — the «Сбросить всё» action on the storage screen. */
    @Query("DELETE FROM agent_groups")
    suspend fun clearAll(): Int

    /** Drops every membership — part of the same full reset. */
    @Query("DELETE FROM agent_group_members")
    suspend fun clearAllMembers(): Int

    /** Groups with their member count — the management list on the «Агенты» screen. */
    @Query(
        "SELECT g.groupId AS groupId, g.name AS name, g.createdBy AS createdBy, " +
            "(SELECT COUNT(*) FROM agent_group_members m WHERE m.groupId = g.groupId) AS memberCount " +
            "FROM agent_groups g ORDER BY g.createdAt ASC, g.id ASC"
    )
    fun overviewFlow(): Flow<List<GroupOverview>>

    /** Members of one group with the agent's display name (left join: a stale row still shows). */
    @Query(
        "SELECT m.agentId AS agentId, m.speakMode AS speakMode, a.displayName AS displayName " +
            "FROM agent_group_members m LEFT JOIN agents a ON a.agentId = m.agentId " +
            "WHERE m.groupId = :groupId ORDER BY m.joinedAt ASC, m.id ASC"
    )
    fun memberViewsFlow(groupId: String): Flow<List<GroupMemberView>>

    /** Groups one agent is in, with the name and the mode — the block inside the agent card. */
    @Query(
        "SELECT g.groupId AS groupId, g.name AS name, m.speakMode AS speakMode " +
            "FROM agent_group_members m JOIN agent_groups g ON g.groupId = m.groupId " +
            "WHERE m.agentId = :agentId ORDER BY g.name ASC"
    )
    fun groupsOfAgentFlow(agentId: String): Flow<List<AgentGroupView>>
}

/** One row of the group list: a group plus how many agents it holds. */
data class GroupOverview(
    val groupId: String,
    val name: String,
    val createdBy: String,
    val memberCount: Int
)

/** One member of a group as the UI renders it. */
data class GroupMemberView(
    val agentId: String,
    val speakMode: String,
    val displayName: String?
)

/** One membership of an agent, as the agent card renders it. */
data class AgentGroupView(
    val groupId: String,
    val name: String,
    val speakMode: String
)

/**
 * DAO for the hub file vault (`attached_files`, see `core/FileVault`).
 *
 * The table already existed in the schema; this DAO is the first code that actually uses it.
 * Rows keep the absolute path of the bytes, so deleting a row and deleting the file are two
 * separate steps and both live in `FileVault`.
 */
@Dao
interface FileDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(file: AttachedFile): Long

    /** Newest first — that is the order the vault screen and `GET /files` show. */
    @Query("SELECT * FROM attached_files ORDER BY id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<AttachedFile>

    /** Live list for the UI. */
    @Query("SELECT * FROM attached_files ORDER BY id DESC LIMIT :limit")
    fun recentFlow(limit: Int = 100): Flow<List<AttachedFile>>

    @Query("SELECT * FROM attached_files WHERE id = :id")
    suspend fun byId(id: Long): AttachedFile?

    /** OCR result of one image; `done` stays 0 when recognition failed or found nothing. */
    @Query("UPDATE attached_files SET extractedText = :text, ocrDone = :done WHERE id = :id")
    suspend fun setOcr(id: Long, text: String?, done: Boolean)

    @Query("SELECT COUNT(*) FROM attached_files")
    suspend fun count(): Int

    @Query("SELECT * FROM attached_files")
    suspend fun all(): List<AttachedFile>

    @Query("DELETE FROM attached_files WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM attached_files")
    suspend fun clearAll(): Int
}
