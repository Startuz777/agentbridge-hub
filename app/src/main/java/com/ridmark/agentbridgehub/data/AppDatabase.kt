package com.ridmark.agentbridgehub.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Room database for AgentBridge Hub — Commit 3 schema.
 *
 * Tables (entities):
 *   - keys (KeyEntity)
 *   - projects (Project)
 *   - tasks (Task)
 *   - messages (Message)
 *   - agents (AgentKey)
 *   - provider_configs (ProviderConfig)
 *   - memory_docs (MemoryDoc)
 *   - attached_files (AttachedFile)
 *   - prompt_templates (PromptTemplate)
 *   - task_locks (TaskLock)
 *   - bridge_configs (BridgeConfig)
 *   - app_settings (AppSettings)
 *
 * All entities use [Instant] timestamps, persisted via [InstantConverter].
 * No secrets/tokens are stored in any table.
 */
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

    @Query("UPDATE keys SET label = :label, updated_at = :now WHERE id = :id")
    suspend fun updateLabel(id: Long, label: String, now: Instant): Int

    @Query("UPDATE keys SET quota_used = :used, quota_limit = :limit, free_daily_requests = :fd, free_monthly_credits = :fm, used_daily_requests = :ud, used_monthly_credits = :um, balance_usd = :bal, http_code = :code, last_refresh_at = :now, updated_at = :now WHERE id = :id")
    suspend fun updateQuotaResult(
        id: Long, used: Long, limit: Long,
        fd: Int, fm: Int, ud: Int, um: Int,
        bal: Double, code: Int, now: Instant
    ): Int
}

@Database(
    entities = [
        KeyEntity::class,
        Project::class,
        Task::class,
        Message::class,
        AgentKey::class,
        ProviderConfig::class,
        MemoryDoc::class,
        AttachedFile::class,
        PromptTemplate::class,
        TaskLock::class,
        BridgeConfig::class,
        AppSettings::class,
    ],
    version = 3,
    exportSchema = false
)
@TypeConverters(InstantConverter::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun keyDao(): KeyDao

    /**
     * Project DAO.
     */
    @Dao
    interface ProjectDao {
        @Query("SELECT * FROM projects ORDER BY created_at DESC")
        suspend fun getAllProjects(): Flow<List<Project>> = flow { Room.databaseBuilder(context, ProjectDatabase::class.java, "projects").query(Project::class.java).select().fetch().all() }

        @Query("SELECT * FROM projects WHERE id = :id")
        suspend fun getProjectById(id: Long): Project?

        @Query("DELETE FROM projects WHERE id = :id")
        suspend fun deleteProject(id: Long): Int

        @Query("UPDATE projects SET label = :label, updated_at = :now WHERE id = :id")
        suspend fun updateLabel(id: Long, label: String, now: Instant): Int
    }

    /**
     * Task DAO.
     */
    @Dao
    interface TaskDao {
        @Query("SELECT * FROM tasks ORDER BY seqNum ASC")
        suspend fun getAllTasks(): Flow<List<Task>> = flow { ... }

        @Query("SELECT * FROM tasks WHERE projectId = :pid AND taskId = :tid")
        suspend fun getTaskById(projectId: String, taskId: String): Task?

        @Query("DELETE FROM tasks WHERE taskId = :tid")
        suspend fun deleteTask(taskId: String): Int

        @Query("UPDATE tasks SET status = :status, httpCode = :code, balanceUsd = :bal, freeDailyRequests = :fd, freeMonthlyCredits = :fm, usedDailyRequests = :ud, usedMonthlyCredits = :um, lastRefreshAt = :now, updatedAt = :now WHERE taskId = :tid")
        suspend fun updateTask(taskId: String, status: String, code: Int, bal: Double, fd: Int, fm: Int, ud: Int, um: Int, now: Instant): Int
    }
    // ... etc for all entities ...
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "agentbridge_hub.db"
                )
                .fallbackToDestructiveMigration()
                .build().also { INSTANCE = it }
            }
        }
    }
}

/**
 * Room TypeConverter to persist [Instant] as epoch milliseconds (Long).
 * Required because entities have Instant fields and Room cannot map them by default.
 */
class InstantConverter {
    @TypeConverter
    fun fromInstant(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun toInstant(millis: Long?): Instant? = millis?.let { Instant.ofEpochMilli(it) }
}