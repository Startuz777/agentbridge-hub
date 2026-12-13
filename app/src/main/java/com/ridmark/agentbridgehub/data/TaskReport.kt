package com.ridmark.agentbridgehub.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * Отчёт по задаче как объект (Ф4.3), а не строка в чате.
 *
 * Раньше «сдал отчёт» означало сообщение, которое надо было найти глазами. Теперь у отчёта есть
 * номер версии, автор, вложения (id файлов из `attached_files`), состояние проверки и причина
 * возврата на правки. Версии не перезаписываются: видно, что именно изменилось между «нужны
 * правки» и приёмкой, а карточка задачи показывает последнюю.
 *
 * [status]: `SUBMITTED` — сдан и ждёт проверки, `ACCEPTED` — принят, `CHANGES` — возвращён.
 */
@Entity(tableName = "task_reports", indices = [Index(value = ["taskId"])])
data class TaskReport(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** Публичный id (`rep-xxxxxxxx`) — по нему отчёт принимают и цитируют. */
    val reportId: String,
    val taskId: String,
    /** Кто сдал: agentId, `human` или `api`. */
    val agentId: String,
    val text: String,
    /** Id файлов хаба через запятую; пусто — отчёт без вложений. */
    val attachments: String = "",
    /** Версия отчёта по этой задаче, начиная с 1. */
    val version: Int = 1,
    val status: String = "SUBMITTED",
    val createdAt: Instant = Instant.now(),
    val reviewedAt: Instant? = null,
    val reviewedBy: String = "",
    val reviewNote: String = ""
)
