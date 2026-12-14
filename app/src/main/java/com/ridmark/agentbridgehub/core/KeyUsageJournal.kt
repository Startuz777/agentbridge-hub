package com.ridmark.agentbridgehub.core

import android.content.Context
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.KeyUsageEntity
import kotlinx.coroutines.flow.Flow

/**
 * Счётчики вызовов по каждому провайдеру (ключу): сколько запросов ушло, сколько прошло,
 * сколько токенов потрачено и когда был последний вызов. Единственный писатель — [record].
 */
object KeyUsageJournal {
    @Volatile
    private var db: AppDatabase? = null

    fun init(context: Context) {
        if (db != null) return
        db = AppDatabase.getInstance(context)
    }

    fun ready(): Boolean = db != null

    fun watch(): Flow<List<KeyUsageEntity>>? = db?.keyUsageDao()?.watch()

    suspend fun all(): List<KeyUsageEntity> = db?.keyUsageDao()?.all().orEmpty()

    suspend fun one(providerId: String): KeyUsageEntity? = db?.keyUsageDao()?.one(providerId)

    /** Успешный вызов: +1 запрос, +токены. */
    suspend fun recordOk(providerId: String, promptTokens: Long, completionTokens: Long) {
        if (providerId.isBlank()) return
        runCatching {
            db?.keyUsageDao()?.record(
                id = providerId,
                ok = 1,
                fail = 0,
                prompt = promptTokens,
                completion = completionTokens,
                at = System.currentTimeMillis(),
                error = "",
            )
        }
    }

    /** Неудачный вызов: +1 запрос, +1 ошибка, текст ошибки сохраняется последним. */
    suspend fun recordFail(providerId: String, message: String) {
        if (providerId.isBlank()) return
        runCatching {
            db?.keyUsageDao()?.record(
                id = providerId,
                ok = 0,
                fail = 1,
                prompt = 0,
                completion = 0,
                at = System.currentTimeMillis(),
                error = message.take(300),
            )
        }
    }

    suspend fun clear() {
        runCatching { db?.keyUsageDao()?.clear() }
    }

    /** Forget one key's counters — used by «Сбросить счётчики» on the provider screen. */
    suspend fun forget(providerId: String) {
        if (providerId.isBlank()) return
        runCatching { db?.keyUsageDao()?.forget(providerId) }
    }
}
