package com.ridmark.agentbridgehub.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * AgentBridge Hub — Room database with all schema entities.
 *
 * Version 3 (Commit 3): added all schema entities.
 */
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
        AppSettings::class
    ],
    version = 3,
    exportSchema = false
)
@TypeConverters(InstantConverter::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun keyDao(): KeyDao
    abstract fun providerConfigDao(): ProviderConfigDao
    abstract fun taskDao(): TaskDao
    abstract fun messageDao(): MessageDao
    abstract fun agentKeyDao(): AgentKeyDao
    abstract fun taskLockDao(): TaskLockDao
    abstract fun projectDao(): ProjectDao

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
                .fallbackToDestructiveMigration()
                .build().also { INSTANCE = it }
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

    @Query("UPDATE keys SET label = :label, updated_at = :now WHERE id = :id")
    suspend fun updateLabel(id: Long, label: String, now: Instant): Int

    @Query("UPDATE keys SET quota_used = :used, quota_limit = :limit, free_daily_requests = :fd, free_monthly_credits = :fm, used_daily_requests = :ud, used_monthly_credits = :um, balance_usd = :bal, http_code = :code, last_refresh_at = :now, updated_at = :now WHERE id = :id")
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

    @Query("SELECT * FROM tasks WHERE taskId = :taskId ORDER BY created_at DESC LIMIT :limit")
    suspend fun getByTaskId(taskId: String, limit: Int = 100): List<Task>

    @Query("UPDATE tasks SET status = :status, updated_at = :now WHERE taskId = :taskId")
    suspend fun updateStatus(taskId: String, status: String, now: Instant): Int

    @Query("SELECT * FROM tasks WHERE taskId = :taskId")
    fun getByTaskIdFlow(taskId: String): Flow<List<Task>>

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
    val created_at: Instant = Instant.now()
)

@Entity(tableName = "projects")
data class Project(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val url: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "tasks")
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: String,
    val taskId: String,
    val seqNum: Long = 0L,
    val status: String = "PENDING",
    val httpCode: Int = -1,
    val balanceUsd: Double = 0.0,
    val freeDailyRequests: Int = 20,
    val freeMonthlyCredits: Int = 50,
    val usedDailyRequests: Int = 0,
    val usedMonthlyCredits: Int = 0,
    val lastRefreshAt: Instant = Instant.now(),
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
    val metadata: String? = null
)

@Entity(tableName = "messages")
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: String,
    val taskId: String,
    val content: String,
    val timestamp: Instant = Instant.now(),
    val sender: String = "user"
)

@Entity(tableName = "agents")
data class AgentKey(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val agentId: String,
    val keyId: String,
    val projectId: String,
    val taskId: String,
    val status: String = "NEW"
)

@Entity(tableName = "provider_configs")
data class ProviderConfig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val providerId: String,
    val config: String,
    val enabled: Boolean = false
)

@Entity(tableName = "memory_docs")
data class MemoryDoc(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val docId: String,
    val content: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "attached_files")
data class AttachedFile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val filePath: String,
    val filename: String,
    val size: Long,
    val mimeType: String,
    val isImage: Boolean = false
)

@Entity(tableName = "prompt_templates")
data class PromptTemplate(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val templateId: String,
    val promptText: String,
    val createdAt: Instant = Instant.now()
)

@Entity(tableName = "task_locks")
data class TaskLock(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: String,
    val owner: String,
    val lockType: String = "task",
    val acquiredAt: Instant = Instant.now(),
    val expiresAt: Instant,
    val isActive: Boolean = true
)

@Entity(tableName = "bridge_configs")
data class BridgeConfig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bridgeType: String,
    val targetAddress: String,
    val configJson: String,
    val isEnabled: Boolean = true,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "app_settings")
data class AppSettings(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val settingKey: String,
    val settingValue: String,
    val updatedAt: Instant = Instant.now()
)