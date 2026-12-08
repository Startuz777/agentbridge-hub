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
        AttachedFile::class,
        PromptTemplate::class,
        TaskLock::class,
        BridgeConfig::class,
        AppSettings::class
    ],
    version = 6,
    exportSchema = false
)
@TypeConverters(InstantConverter::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun keyDao(): KeyDao
    abstract fun providerConfigDao(): ProviderConfigDao
    abstract fun taskDao(): TaskDao
    abstract fun messageDao(): MessageDao
    abstract fun agentKeyDao(): AgentKeyDao
    abstract fun keyEventDao(): KeyEventDao
    abstract fun taskLockDao(): TaskLockDao
    abstract fun projectDao(): ProjectDao
    abstract fun memoryNoteDao(): MemoryNoteDao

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
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigration()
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
@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: Task): Long

    @Query("SELECT * FROM tasks WHERE taskId = :taskId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getByTaskId(taskId: String, limit: Int = 100): List<Task>

    @Query("UPDATE tasks SET status = :status, updatedAt = :now WHERE taskId = :taskId")
    suspend fun updateStatus(taskId: String, status: String, now: Instant): Int

    @Query("SELECT * FROM tasks WHERE taskId = :taskId")
    fun getByTaskIdFlow(taskId: String): Flow<List<Task>>

    /** All recent tasks, newest first — used by the hub dashboard. */
    @Query("SELECT * FROM tasks ORDER BY updatedAt DESC LIMIT :limit")
    fun getRecentTasksFlow(limit: Int = 20): Flow<List<Task>>

    @Query("SELECT COUNT(*) FROM tasks")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM tasks")
    fun countFlow(): Flow<Int>

    @Query("DELETE FROM tasks WHERE taskId = :taskId")
    suspend fun deleteTask(taskId: String): Int
}

/**
 * DAO for Message entities.
 */
@Dao
interface MessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: Message): Long

    @Query("SELECT * FROM messages WHERE taskId = :taskId ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getByTaskId(taskId: String, limit: Int = 100): List<Message>

    @Query("DELETE FROM messages WHERE taskId = :taskId AND id < :keepFromId")
    suspend fun trimOldMessages(taskId: String, keepFromId: Long): Int

    /**
     * Deletes the whole conversation of one task (the «Очистить историю» action in the chat).
     * Returns the number of deleted rows; the task row itself is kept.
     */
    @Query("DELETE FROM messages WHERE taskId = :taskId")
    suspend fun clearTask(taskId: String): Int

    /**
     * Live conversation of one agent, oldest first — feeds the chat screen.
     *
     * Room re-runs the query on every insert, so a message written by the hub (UI) or by the
     * agent (`POST /agent/{key}/messages`) shows up in the chat without any refresh call.
     */
    @Query("SELECT * FROM messages WHERE taskId = :taskId ORDER BY timestamp ASC, id ASC LIMIT :limit")
    fun getByTaskIdFlow(taskId: String, limit: Int = 500): Flow<List<Message>>

    /** Same, but across every agent — used by the "все агенты" chat filter. */
    @Query("SELECT * FROM messages ORDER BY timestamp ASC, id ASC LIMIT :limit")
    fun getAllMessagesFlow(limit: Int = 500): Flow<List<Message>>

    /** Latest messages across all tasks — used by the hub dashboard. */
    @Query("SELECT * FROM messages ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentMessagesFlow(limit: Int = 20): Flow<List<Message>>

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM messages")
    fun countFlow(): Flow<Int>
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

    /** All registered agents, most recently active first — used by the hub dashboard. */
    @Query("SELECT * FROM agents ORDER BY lastSeenAt DESC, agentId ASC")
    fun getAllAgentsFlow(): Flow<List<AgentKey>>

    /** Live record of one agent (0 or 1 rows) — used by the agent detail pane. */
    @Query("SELECT * FROM agents WHERE agentId = :agentId LIMIT 1")
    fun getByAgentIdFlow(agentId: String): Flow<List<AgentKey>>

    /** Removes an agent and its registration binding (the chat history stays in `messages`). */
    @Query("DELETE FROM agents WHERE agentId = :agentId")
    suspend fun deleteAgent(agentId: String): Int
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

    @Query("DELETE FROM task_locks WHERE taskId = :taskId AND owner = :owner")
    suspend fun deleteLock(taskId: String, owner: String): Int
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
 * Append-only by design: there is no update method, and the only delete is the retention trim,
 * which drops the oldest records once a notebook grows past its cap.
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
}
