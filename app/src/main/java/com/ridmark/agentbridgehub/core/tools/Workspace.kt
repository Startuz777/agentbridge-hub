package com.ridmark.agentbridgehub.core.tools

import android.content.Context
import java.io.File

/**
 * The agent's own sandbox inside the hub: `filesDir/workspace`.
 *
 * Everything the `fs.*` tools touch lives here and nowhere else. [resolve] is the single gate:
 * a path is joined to the root and then checked in its **canonical** form, so `../…`, absolute
 * paths and symlinks cannot climb out of the workspace. A path that escapes resolves to `null`,
 * which every caller turns into a readable error instead of an exception.
 *
 * Files are text-first: the tools are meant for scripts, configs and notes. Large or binary files
 * are refused with an explicit reason rather than being silently truncated into something a model
 * would mistake for the whole content.
 */
object Workspace {

    /** Largest file `fs.read` returns; bigger ones must be read in chunks via `offset`. */
    const val MAX_READ_BYTES = 64 * 1024

    /** Largest content `fs.write` accepts in one call. */
    const val MAX_WRITE_BYTES = 256 * 1024

    /** Guard against a runaway `fs.search` walking a huge tree. */
    const val MAX_SEARCH_FILES = 500

    @Volatile
    private var root: File? = null

    /**
     * Bumped on every mutating call so an open «Рабочее пространство» screen can refresh itself.
     * Without this the list stayed stale until the screen was reopened — the tools write from the
     * service thread, and nothing told the UI that a file had appeared.
     */
    private val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    val revision: kotlinx.coroutines.flow.StateFlow<Int> = changes

    private fun bump() {
        changes.value = changes.value + 1
    }

    fun init(context: Context) {
        root = File(context.filesDir, "workspace").apply { mkdirs() }
    }

    /** Absolute root, or `null` before [init] (only possible in tests). */
    fun rootDir(): File? = root

    /**
     * Resolves [path] (relative, `/`-separated) inside the workspace.
     *
     * Returns `null` for anything that leaves the root, including a symlink that points outside.
     */
    fun resolve(path: String): File? {
        val base = root ?: return null
        val clean = path.trim().removePrefix("/")
        val candidate = File(base, clean)
        return try {
            val canonicalBase = base.canonicalPath
            val canonical = candidate.canonicalPath
            if (canonical == canonicalBase || canonical.startsWith(canonicalBase + File.separator)) {
                candidate
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Reads a UTF-8 text file, refusing binaries and oversized content with a clear reason. */
    fun read(path: String, offsetBytes: Long = 0L, maxBytes: Int = MAX_READ_BYTES): ToolOutcome {
        val file = resolve(path) ?: return ToolOutcome.fail("путь вне рабочей папки: $path")
        if (!file.exists()) return ToolOutcome.fail("файл не найден: $path")
        if (file.isDirectory) return ToolOutcome.fail("это папка: $path (используйте fs.list)")
        if (file.length() > MAX_READ_BYTES * 8) {
            return ToolOutcome.fail("файл слишком большой: ${file.length()} байт")
        }
        val bytes = file.readBytes()
        val start = offsetBytes.coerceIn(0L, bytes.size.toLong()).toInt()
        val slice = bytes.copyOfRange(start, minOf(bytes.size, start + maxBytes))
        if (slice.any { it == 0.toByte() }) {
            return ToolOutcome.fail("файл выглядит двоичным: $path")
        }
        val text = String(slice, Charsets.UTF_8)
        val truncated = start + slice.size < bytes.size
        val shown = if (truncated) text + "\n… (обрезано на ${start + slice.size} из ${bytes.size} байт)" else text
        return ToolOutcome.ok("прочитано ${slice.size} байт из $path", shown)
    }

    /** Writes (or appends) UTF-8 text, creating parent folders. */
    fun write(path: String, content: String, append: Boolean = false): ToolOutcome {
        val file = resolve(path) ?: return ToolOutcome.fail("путь вне рабочей папки: $path")
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_WRITE_BYTES) {
            return ToolOutcome.fail("слишком много текста: ${bytes.size} байт (лимит $MAX_WRITE_BYTES)")
        }
        return try {
            file.parentFile?.mkdirs()
            if (append) file.appendBytes(bytes) else file.writeBytes(bytes)
            bump()
            ToolOutcome.ok(
                if (append) "дописано ${bytes.size} байт в $path" else "записано ${bytes.size} байт в $path",
                "ok: $path (${file.length()} байт)"
            )
        } catch (e: Exception) {
            ToolOutcome.fail("не удалось записать $path: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Lists one folder (files and folders with sizes). */
    fun list(path: String = ""): ToolOutcome {
        val dir = resolve(path) ?: return ToolOutcome.fail("путь вне рабочей папки: $path")
        if (!dir.exists()) return ToolOutcome.fail("папки нет: ${path.ifBlank { "/" }}")
        if (!dir.isDirectory) return ToolOutcome.fail("это файл, а не папка: $path")
        val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })).orEmpty()
        val lines = children.take(200).map { child ->
            val size = if (child.isDirectory) "<папка>" else "${child.length()} б"
            "${child.name}\t$size"
        }
        val text = if (lines.isEmpty()) "(пусто)" else lines.joinToString("\n")
        return ToolOutcome.ok("файлов: ${children.size} в ${path.ifBlank { "/" }}", text)
    }

    /** Creates a folder (with parents) inside the workspace. */
    fun mkdir(path: String): ToolOutcome {
        val dir = resolve(path) ?: return ToolOutcome.fail("путь вне рабочей папки: $path")
        if (dir.exists()) {
            return if (dir.isDirectory) ToolOutcome.ok("папка уже есть: $path", "ok: $path")
            else ToolOutcome.fail("там уже файл: $path")
        }
        return if (dir.mkdirs() || dir.isDirectory) {
            bump()
            ToolOutcome.ok("папка создана: $path", "ok: $path")
        } else {
            ToolOutcome.fail("не удалось создать папку: $path")
        }
    }

    /**
     * Removes a file or a folder with everything inside it.
     *
     * The workspace root itself is never deleted: `resolve("")` hands back the root, and wiping
     * the sandbox from a tool call is not something a model should be able to do in one step.
     */
    fun delete(path: String): ToolOutcome {
        val base = root ?: return ToolOutcome.fail("рабочая папка не инициализирована")
        val target = resolve(path) ?: return ToolOutcome.fail("путь вне рабочей папки: $path")
        if (target.canonicalPath == base.canonicalPath) return ToolOutcome.fail("нельзя удалить корень рабочей папки")
        if (!target.exists()) return ToolOutcome.fail("нечего удалять: $path")
        val removed = if (target.isDirectory) target.walkTopDown().count() else 1
        val kind = if (target.isDirectory) "папка" else "файл"
        return if (target.deleteRecursively()) {
            bump()
            ToolOutcome.ok("удалено: $path ($kind, $removed)", "ok: $path")
        } else {
            ToolOutcome.fail("не удалось удалить: $path")
        }
    }

    /** Renames or moves a file/folder; the destination is created inside the same sandbox. */
    fun move(from: String, to: String): ToolOutcome {
        val source = resolve(from) ?: return ToolOutcome.fail("путь вне рабочей папки: $from")
        val target = resolve(to) ?: return ToolOutcome.fail("путь вне рабочей папки: $to")
        if (!source.exists()) return ToolOutcome.fail("нечего переносить: $from")
        if (target.exists() && !target.isDirectory) return ToolOutcome.fail("назначение уже занято: $to")
        target.parentFile?.mkdirs()
        val destination = if (target.isDirectory) File(target, source.name) else target
        return if (source.renameTo(destination)) {
            bump()
            ToolOutcome.ok("перемещено: $from → $to", "ok: $to")
        } else {
            ToolOutcome.fail("не удалось переместить: $from → $to")
        }
    }

    /** Literal (not regex) search across the workspace, bounded in files and matches. */
    fun search(needle: String, path: String = "", maxMatches: Int = 50): ToolOutcome {
        if (needle.isEmpty()) return ToolOutcome.fail("пустой поисковый запрос")
        val startDir = resolve(path) ?: return ToolOutcome.fail("путь вне рабочей папки: $path")
        if (!startDir.exists()) return ToolOutcome.fail("папки нет: ${path.ifBlank { "/" }}")
        val base = root ?: return ToolOutcome.fail("рабочая папка не инициализирована")
        val matches = mutableListOf<String>()
        var scanned = 0
        var truncated = false
        val stack = ArrayDeque<File>()
        stack.add(startDir)
        while (stack.isNotEmpty() && matches.size < maxMatches) {
            val dir = stack.removeLast()
            val entries = dir.listFiles().orEmpty().sortedBy { it.name }
            for (entry in entries) {
                if (matches.size >= maxMatches) break
                if (entry.isDirectory) {
                    stack.add(entry)
                    continue
                }
                if (scanned >= MAX_SEARCH_FILES) {
                    truncated = true
                    break
                }
                if (entry.length() > MAX_READ_BYTES) continue
                scanned++
                val relative = entry.absolutePath.removePrefix(base.absolutePath).trimStart('/')
                runCatching {
                    entry.useLines { lines ->
                        lines.forEachIndexed { index, line ->
                            if (matches.size < maxMatches && line.contains(needle, ignoreCase = true)) {
                                matches.add("$relative:${index + 1}: ${line.trim().take(200)}")
                            }
                        }
                    }
                }
            }
        }
        if (matches.isEmpty()) return ToolOutcome.ok("совпадений нет", "совпадений нет")
        val text = matches.joinToString("\n") + if (truncated) "\n… (просмотрены не все файлы)" else ""
        return ToolOutcome.ok("совпадений: ${matches.size}", text)
    }
}
