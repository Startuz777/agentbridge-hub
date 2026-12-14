package com.ridmark.agentbridgehub.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * How often one provider (one API key) was actually called, and what it cost.
 *
 * Filled by [com.ridmark.agentbridgehub.core.AutoResponder] on every model request — the only
 * place that talks to a provider. External agents never touch this table: they bring their own keys.
 */
@Entity(tableName = "key_usage")
data class KeyUsageEntity(
    @PrimaryKey val providerId: String,
    val requests: Int = 0,
    val okCount: Int = 0,
    val failCount: Int = 0,
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val lastUsedAt: Long = 0,
    val lastError: String = ""
)

@Dao
abstract class KeyUsageDao {
    @Query("SELECT * FROM key_usage ORDER BY lastUsedAt DESC")
    abstract suspend fun all(): List<KeyUsageEntity>

    @Query("SELECT * FROM key_usage ORDER BY lastUsedAt DESC")
    abstract fun watch(): Flow<List<KeyUsageEntity>>

    @Query("SELECT * FROM key_usage WHERE providerId = :id LIMIT 1")
    abstract suspend fun one(id: String): KeyUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun put(row: KeyUsageEntity)

    @Query("DELETE FROM key_usage")
    abstract suspend fun clear()

    @Query("DELETE FROM key_usage WHERE providerId = :id")
    abstract suspend fun forget(id: String)

    /**
     * One request: inserts the row on first use, otherwise sums it up. `ok`/`fail` are 0 or 1 so a
     * single call covers both outcomes.
     *
     * Read-then-write instead of an upsert on purpose: `ON CONFLICT … DO UPDATE` needs SQLite
     * 3.24+, which only exists from Android 11 while `minSdk` here is 26.
     */
    @Transaction
    open suspend fun record(
        id: String,
        ok: Int,
        fail: Int,
        prompt: Long,
        completion: Long,
        at: Long,
        error: String
    ) {
        val current = one(id)
        if (current == null) {
            put(
                KeyUsageEntity(
                    providerId = id,
                    requests = 1,
                    okCount = ok,
                    failCount = fail,
                    promptTokens = prompt,
                    completionTokens = completion,
                    lastUsedAt = at,
                    lastError = if (ok == 1) "" else error
                )
            )
        } else {
            put(
                current.copy(
                    requests = current.requests + 1,
                    okCount = current.okCount + ok,
                    failCount = current.failCount + fail,
                    promptTokens = current.promptTokens + prompt,
                    completionTokens = current.completionTokens + completion,
                    lastUsedAt = at,
                    lastError = if (ok == 1) "" else error
                )
            )
        }
    }
}
