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
    abstract fun taskLockDao(): TaskLockDao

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
 * Room TypeConverter to persist [Instant] as epoch milliseconds (Long).
 */
class InstantConverter {
    @TypeConverter
    fun fromInstant(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun toInstant(millis: Long?): Instant? = millis?.let { Instant.ofEpochMilli(it) }
}

/**
 * DAO for TaskLock entities.
 */
@Dao
interface TaskLockDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lock: TaskLock): Long

    @Query("SELECT * FROM task_locks WHERE task_id = :taskId AND owner = :owner")
    suspend fun getLock(taskId: String, owner: String): TaskLock?

    @Query("SELECT * FROM task_locks WHERE task_id = :taskId")
    suspend fun getLocksForTask(taskId: String): Flow<List<TaskLock>>

    @Query("SELECT * FROM task_locks WHERE owner = :owner AND is_active = 1")
    suspend fun getActiveLocksForOwner(owner: String): Flow<List<TaskLock>>

    @Query("DELETE FROM task_locks WHERE task_id = :taskId AND owner = :owner")
    suspend fun releaseLock(taskId: String, owner: String): Int

    @Query("DELETE FROM task_locks WHERE expires_at < :now")
    suspend fun cleanupExpiredLocks(now: Instant): Int
}

/**
 * Entity representing an API key stored in the Room database.
 */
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
    val updated_at: Instant = Instant.now()
)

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
    suspend fun getEnabledProviders(): Flow<List<ProviderConfig>>

    @Query("SELECT * FROM provider_configs")
    suspend fun getAll(): Flow<List<ProviderConfig>>

    @Query("DELETE FROM provider_configs WHERE providerId = :providerId")
    suspend fun delete(providerId: String): Int
}
