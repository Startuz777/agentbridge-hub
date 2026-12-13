package com.ridmark.agentbridgehub.core.tasks

/**
 * Жизненный цикл задачи (Ф4.1).
 *
 * До этого статус был просто строкой: доска писала `PENDING`/`ACTIVE`/`DONE`/`FAILED`,
 * оркестратор — `RUNNING`/`COMPLETED`, и одинаковые по смыслу состояния выглядели разными.
 * Здесь один словарь состояний, явная таблица переходов и алиасы для строк, которые уже
 * лежат в базе и в отчётах старых агентов. Всё, что не совпало с алиасами, остаётся как есть:
 * доска показывает такие задачи в колонке «Прочие» и не притворяется, что знает их состояние.
 */
object TaskStatuses {

    const val DRAFT = "DRAFT"
    const val ASSIGNED = "ASSIGNED"
    const val ACCEPTED = "ACCEPTED"
    const val IN_PROGRESS = "IN_PROGRESS"
    const val REPORT = "REPORT"
    const val REVIEW = "REVIEW"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"

    /** Порядок колонок доски — он же порядок шагов жизненного цикла. */
    val ORDER = listOf(DRAFT, ASSIGNED, ACCEPTED, IN_PROGRESS, REPORT, REVIEW, DONE, FAILED, CANCELLED)

    /**
     * Строки, которые встречались в базе и в ответах агентов до этого словаря.
     *
     * `PENDING` → `ASSIGNED`, потому что задача на доске уже кому-то назначена; `ACTIVE` и
     * `RUNNING` → `IN_PROGRESS`; `COMPLETED` → `DONE`. Пустая строка становится `ASSIGNED`:
     * старая задача без статуса всё равно лежит в колонке «Ожидают».
     */
    private val ALIASES = mapOf(
        "" to ASSIGNED,
        "PENDING" to ASSIGNED,
        "QUEUED" to ASSIGNED,
        "TODO" to DRAFT,
        "NEW" to DRAFT,
        "ACTIVE" to IN_PROGRESS,
        "INPROGRESS" to IN_PROGRESS,
        "IN_PROGRESS" to IN_PROGRESS,
        "RUNNING" to IN_PROGRESS,
        "WORKING" to IN_PROGRESS,
        "STARTED" to IN_PROGRESS,
        "REPORTED" to REPORT,
        "REPORTING" to REPORT,
        "CHECK" to REVIEW,
        "REVIEW" to REVIEW,
        "DONE" to DONE,
        "COMPLETED" to DONE,
        "FINISHED" to DONE,
        "FAILED" to FAILED,
        "ERROR" to FAILED,
        "CANCELLED" to CANCELLED,
        "CANCELED" to CANCELLED
    )

    /** Канонический статус для любой строки; неизвестная строка верхнего регистра — как есть. */
    fun canonical(status: String?): String {
        val raw = (status ?: "").trim().uppercase().replace('-', '_')
        return ALIASES[raw] ?: raw
    }

    fun isKnown(status: String?): Boolean = canonical(status) in ORDER

    /** Можно ли перевести задачу из [from] в [to]; права проверяются отдельно. */
    fun allowed(from: String?, to: String?): Boolean {
        val f = canonical(from)
        val t = canonical(to)
        if (f == t) return true
        return when (f) {
            DRAFT -> t in listOf(ASSIGNED, CANCELLED)
            ASSIGNED -> t in listOf(ACCEPTED, IN_PROGRESS, DRAFT, CANCELLED)
            ACCEPTED -> t in listOf(IN_PROGRESS, ASSIGNED, FAILED, CANCELLED)
            IN_PROGRESS -> t in listOf(REPORT, ACCEPTED, FAILED, CANCELLED)
            REPORT -> t in listOf(REVIEW, IN_PROGRESS, DONE, FAILED)
            REVIEW -> t in listOf(DONE, IN_PROGRESS, FAILED)
            DONE -> t == IN_PROGRESS
            FAILED -> t in listOf(ASSIGNED, IN_PROGRESS, CANCELLED)
            CANCELLED -> t == ASSIGNED
            else -> false
        }
    }

    /** Понятная подпись для карточки: без неё статус пришлось бы объяснять в чате. */
    fun label(status: String?): String = when (canonical(status)) {
        DRAFT -> "черновик"
        ASSIGNED -> "назначена"
        ACCEPTED -> "принята"
        IN_PROGRESS -> "в работе"
        REPORT -> "отчёт"
        REVIEW -> "проверка"
        DONE -> "готово"
        FAILED -> "сбой"
        CANCELLED -> "отменена"
        else -> canonical(status).lowercase().ifBlank { "неизвестно" }
    }

    /** Колонка доски: пять видимых бакетов плюс «Прочие» для чужих статусов. */
    fun bucket(status: String?): String = when (canonical(status)) {
        DRAFT, ASSIGNED -> "queued"
        ACCEPTED, IN_PROGRESS -> "active"
        REPORT, REVIEW -> "report"
        DONE -> "done"
        FAILED, CANCELLED -> "failed"
        else -> "other"
    }
}
