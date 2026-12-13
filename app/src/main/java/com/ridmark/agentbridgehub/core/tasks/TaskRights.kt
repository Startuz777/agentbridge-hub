package com.ridmark.agentbridgehub.core.tasks

import com.ridmark.agentbridgehub.core.AgentRoles
import com.ridmark.agentbridgehub.data.Task

/**
 * Права на задачу по роли (Ф4.1).
 *
 * Правило простое и проверяется в одном месте, а не в каждом экране:
 *  - человек (пульт, API оператора) может всё;
 *  - координатор (`LEAD`) ведёт задачу: назначает, двигает, закрывает, переоткрывает;
 *  - исполнитель (`MEMBER`, в том числе внешний агент) двигает **только свою** задачу и только
 *    вперёд по циклу: принял → в работе → отчёт; закрыть за человека он не может;
 *  - наблюдатель (`OBSERVER`) не двигает ничего.
 *
 * Возвращается причина отказа строкой — она попадает в журнал переходов и в ответ инструмента,
 * поэтому агент видит, чего именно ему не хватило, а не «ошибка 403».
 */
object TaskRights {

    private val HUMAN_ACTORS = setOf(
        "human", "человек", "user", "operator", "оператор", "ui", "manual", "hub", "root", "system",
        "api", "пульт"
    )

    /** `human`, `ui`, `api-оператор` — всё, что действует от имени человека, а не агента. */
    fun isHuman(actor: String): Boolean {
        val a = actor.trim().lowercase()
        return a in HUMAN_ACTORS || a.startsWith("human") || a.startsWith("ui:") || a.startsWith("operator")
    }

    /** Роль по её строке; неизвестная роль — исполнитель, а не координатор. */
    fun roleOf(roleKind: String?): String = AgentRoles.fromId(roleKind)

    /**
     * Может ли [actor] перевести [task] в [toStatus].
     *
     * `null` — можно, иначе текст причины. Проверка таблицы переходов ([TaskStatuses.allowed])
     * выполняется здесь же, чтобы «нельзя» никогда не означало «мы забыли проверить».
     */
    fun denyMove(roleKind: String?, actor: String, task: Task, toStatus: String): String? {
        val to = TaskStatuses.canonical(toStatus)
        if (!TaskStatuses.isKnown(to)) return "неизвестный статус «$toStatus»"
        val from = TaskStatuses.canonical(task.status)
        if (from == to) return null
        if (isHuman(actor)) {
            // Человек может и перескочить шаг: он ведёт доску руками и отвечает за результат.
            return null
        }
        val role = roleOf(roleKind)
        return when (role) {
            AgentRoles.LEAD -> if (TaskStatuses.allowed(from, to)) null else "переход $from → $to не разрешён"
            AgentRoles.OBSERVER -> "наблюдатель не меняет задачи"
            else -> {
                if (task.assignee.isNotBlank() && task.assignee != actor) {
                    "задача назначена ${task.assignee}, а не вам"
                } else if (!TaskStatuses.allowed(from, to)) {
                    "переход $from → $to не разрешён исполнителю"
                } else if (to == TaskStatuses.DONE || to == TaskStatuses.CANCELLED) {
                    "закрывать задачу может координатор или человек"
                } else if (to == TaskStatuses.ASSIGNED || to == TaskStatuses.DRAFT) {
                    "переназначать задачу может координатор или человек"
                } else {
                    null
                }
            }
        }
    }

    /** Назначать и переназначать может координатор и человек. */
    fun denyAssign(roleKind: String?, actor: String): String? = when {
        isHuman(actor) -> null
        roleOf(roleKind) == AgentRoles.LEAD -> null
        roleOf(roleKind) == AgentRoles.OBSERVER -> "наблюдатель не назначает задачи"
        else -> "назначать задачу может координатор или человек"
    }

    /** Принимать отчёт (переводить `REPORT`/`REVIEW` в `DONE`) может координатор и человек. */
    fun denyReview(roleKind: String?, actor: String): String? = when {
        isHuman(actor) -> null
        roleOf(roleKind) == AgentRoles.LEAD -> null
        else -> "принимать отчёт может координатор или человек"
    }

    /** Одна строка для карточки: что этот актор вообще вправе делать. */
    fun describe(roleKind: String?, actor: String): String = when {
        isHuman(actor) -> "человек: полные права"
        roleOf(roleKind) == AgentRoles.LEAD -> "координатор: назначает, двигает, принимает отчёты"
        roleOf(roleKind) == AgentRoles.OBSERVER -> "наблюдатель: только чтение"
        else -> "исполнитель: свои задачи, шаги вперёд"
    }
}
