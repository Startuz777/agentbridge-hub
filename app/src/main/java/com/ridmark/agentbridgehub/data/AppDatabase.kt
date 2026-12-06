package com.ridmark.agentbridgehub.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import java.time.Instant

/**
 * Room database for AgentBridge Hub.
 *
 * Schema (v2):
 *   - id: Long PK (autoGenerate)
 *   - project_id, task_id: String identifiers
 *   - seq_num: Long monotonic per project/task
 *   - status: String ("PENDING"/"IN_PROGRESS"/"COMPLETED"/"FAILED")
 *   - http_code: Int (last HTTP status, -1 = none)
 *   - balance_usd: Double
 *   - free_daily_requests, free_monthly_credits: Int
 *   - used_daily_requests, used_monthly_credits: Int
 *   - last_refresh_at, created_at, updated_at: Instant
 *   - metadata: String? (JSON blob)
 *
 * Migration 1 → 2 adds `http_code` and `balance_usd` (planned in Commit 3+).
 */
@Entity(tableName = "keys")
data class KeyEntity(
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

@Dao
interface KeyDao {
    @Query("SELECT * FROM keys")
    suspend fun getAll(): List<KeyEntity>

    @Query("SELECT * FROM keys WHERE projectId = :projectId AND taskId = :taskId")
    suspend fun getByProjectTask(projectId: String, taskId: String): List<KeyEntity>

    @Insert
    suspend fun insert(key: KeyEntity): Long

    @Update
    suspend fun update(key: KeyEntity)

    @Query("DELETE FROM keys WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(entities = [KeyEntity::class], version = 2, exportSchema = false)
@TypeConverters(InstantConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun keyDao(): KeyDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "agentbridge_hub.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

/**
 * Room TypeConverter to persist [Instant] as epoch milliseconds (Long).
 * Required because KeyEntity has Instant fields and Room cannot map them by default.
 */
class InstantConverter {
    @TypeConverter
    fun fromInstant(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun toInstant(millis: Long?): Instant? = millis?.let { Instant.ofEpochMilli(it) }
}