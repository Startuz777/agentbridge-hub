package com.ridmark.agentbridgehub.core.skills

import android.content.Context
import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.core.tools.ToolOutcome
import java.io.File

/**
 * Навыки агента — папки в `filesDir/skills/<id>/` с `SKILL.md` и скриптами (Ф3).
 *
 * Навык не исполняется сам по себе: подключённые к агенту инструкции вставляются в системное
 * сообщение хода, а скрипты агент запускает обычным `shell.exec` по пути внутри папки навыка.
 */
object SkillStore {

    private const val FILE = "SKILL.md"
    private const val MAX_BODY = 20_000

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun root(): File? {
        val base = appContext?.filesDir ?: return null
        val dir = File(base, "skills")
        if (!dir.exists() && !dir.mkdirs()) return null
        return dir
    }

    fun dirOf(id: String): File? {
        val root = root() ?: return null
        val safe = id.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        if (safe.isBlank()) return null
        return File(root, safe)
    }

    data class Skill(val id: String, val title: String, val path: String, val bytes: Long)

    fun list(): List<Skill> {
        val root = root() ?: return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .sortedBy { it.name }
            .mapNotNull { dir ->
                val file = File(dir, FILE)
                Skill(
                    id = dir.name,
                    title = titleOf(file) ?: dir.name,
                    path = file.path,
                    bytes = file.length()
                )
            }
    }

    fun read(id: String): ToolOutcome {
        val dir = dirOf(id) ?: return ToolOutcome.fail("неверный id навыка: $id")
        val file = File(dir, FILE)
        if (!file.isFile) return ToolOutcome.fail("у навыка нет $FILE: ${dir.name}")
        val body = runCatching { file.readText() }.getOrElse { return ToolOutcome.fail("не прочитать: ${it.message}") }
        val scripts = dir.listFiles().orEmpty().filter { it.isFile && it.name != FILE }.map { it.name }
        val tail = if (scripts.isEmpty()) "" else "\n\nфайлы навыка: " + scripts.joinToString(", ")
        return ToolOutcome.ok("навык ${dir.name}", body.take(MAX_BODY) + tail)
    }

    /** Raw SKILL.md text for `GET /api/v1/skills/{id}`; `null` when the skill does not exist. */
    fun rawBody(id: String): String? {
        val dir = dirOf(id) ?: return null
        val file = File(dir, FILE)
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()
    }

    fun write(id: String, body: String): ToolOutcome {
        if (body.isBlank()) return ToolOutcome.fail("пустая инструкция навыка")
        val dir = dirOf(id) ?: return ToolOutcome.fail("неверный id навыка: $id")
        if (!dir.exists() && !dir.mkdirs()) return ToolOutcome.fail("не создать папку навыка")
        return runCatching {
            File(dir, FILE).writeText(body.take(MAX_BODY))
            HubLog.info("skills", "навык записан: ${dir.name} (${body.length} зн.)")
            ToolOutcome.ok("навык ${dir.name} сохранён", "ok: ${dir.name}")
        }.getOrElse { ToolOutcome.fail("не записать: ${it.message}") }
    }

    fun delete(id: String): ToolOutcome {
        val dir = dirOf(id) ?: return ToolOutcome.fail("неверный id навыка: $id")
        if (!dir.exists()) return ToolOutcome.fail("нет такого навыка: $id")
        return if (dir.deleteRecursively()) ToolOutcome.ok("навык ${dir.name} удалён", "ok")
        else ToolOutcome.fail("не удалить навык ${dir.name}")
    }

    private fun titleOf(file: File): String? {
        if (!file.isFile) return null
        val first = runCatching { file.useLines { it.firstOrNull() } }.getOrNull().orEmpty()
        return first.removePrefix("#").trim().ifBlank { null }
    }
    /** Текст подключённых к агенту навыков для системного сообщения; пусто, если ничего нет. */
    fun instructionsFor(agentId: String): String {
        val ids = com.ridmark.agentbridgehub.data.SkillsPrefs.attached(agentId)
        if (ids.isEmpty()) return ""
        val parts = ids.mapNotNull { id ->
            val dir = dirOf(id) ?: return@mapNotNull null
            val file = File(dir, FILE)
            if (!file.isFile) return@mapNotNull null
            val body = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
            "## Навык ${dir.name}\n" + body.take(MAX_BODY)
        }
        if (parts.isEmpty()) return ""
        return "Подключённые навыки агента. Следуй им и запускай их скрипты обычным shell.exec:\n\n" +
            parts.joinToString("\n\n")
    }
}
