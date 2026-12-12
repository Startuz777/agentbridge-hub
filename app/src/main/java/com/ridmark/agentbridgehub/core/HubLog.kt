package com.ridmark.agentbridgehub.core

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * A tiny append-only journal of what the hub actually did, so a broken chat can be explained
 * afterwards instead of guessed at.
 *
 * Two sinks: a bounded ring buffer for [lines] and `hub.log` in the app's files dir (rotated to
 * `hub.1.log` when it grows past [MAX_FILE_BYTES]). Both stay in app storage; nothing is uploaded.
 *
 * Kept dependency-free and synchronous on purpose: it is called from the server thread and from
 * coroutines, and a logging call must never be able to fail a request.
 */
object HubLog {

    enum class Level { DEBUG, INFO, WARN, ERROR }

    private const val TAG_FILE = "hub.log"
    private const val MAX_FILE_BYTES = 400_000L
    private const val MAX_RING = 800

    private val ring = ArrayDeque<String>()
    private var file: File? = null
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** Called once at startup with the app's files dir (`context.filesDir`). */
    @Synchronized
    fun install(dir: File) {
        if (file != null) return
        file = File(dir, TAG_FILE)
        write("INFO", "hub", "журнал открыт: ${File(dir, TAG_FILE).absolutePath}")
    }

    fun debug(tag: String, text: String) = write("DEBUG", tag, text)

    fun info(tag: String, text: String) = write("INFO", tag, text)

    fun warn(tag: String, text: String) = write("WARN", tag, text)

    fun error(tag: String, text: String) = write("ERROR", tag, text)

    /**
     * One line, `HH:mm:ss.SSS LEVEL tag · text` (the same text reaches logcat under `HubLog`).
     * Newlines are folded so one event never breaks the line format.
     */
    @Synchronized
    fun write(level: String, tag: String, text: String) {
        val line = "${stamp.format(Date())} $level $tag · ${text.replace('\n', ' ')}"
        ring.addLast(line)
        while (ring.size > MAX_RING) ring.removeFirst()
        Log.println(level.priority(), "HubLog", "$tag: $text")
        val target = file ?: return
        runCatching {
            if (target.length() > MAX_FILE_BYTES) {
                val old = File(target.parentFile, "hub.1.log")
                old.delete()
                target.renameTo(old)
                target.createNewFile()
            }
            target.appendText(line + "\n")
        }
    }

    /**
     * Newest last. [limit] caps what the screen and the debug endpoint show; the ring keeps more.
     * [component] narrows to one tag (`hub`, `room`, `delivery`, …) and [query] is a plain
     * case-insensitive substring match over the whole line.
     */
    @Synchronized
    fun lines(
        limit: Int = 300,
        minLevel: String = "DEBUG",
        component: String? = null,
        query: String? = null
    ): List<String> {
        val floor = when (minLevel) {
            "ERROR" -> 3
            "WARN" -> 2
            "INFO" -> 1
            else -> 0
        }
        val order = mapOf("DEBUG" to 0, "INFO" to 1, "WARN" to 2, "ERROR" to 3)
        val needle = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val tag = component?.trim()?.takeIf { it.isNotEmpty() }
        return ring.asSequence()
            .filter { (order[it.split(' ').getOrNull(1) ?: "INFO"] ?: 0) >= floor }
            .filter { tag == null || it.split(' ').getOrNull(2) == tag }
            .filter { needle == null || it.lowercase().contains(needle) }
            .toList()
            .takeLast(limit)
    }

    /** Tags that actually occurred in the ring, sorted, so the screen can offer them as chips. */
    @Synchronized
    fun components(): List<String> = ring.mapNotNull { it.split(' ').getOrNull(2) }
        .filter { it.isNotBlank() }
        .distinct()
        .sorted()

    /**
     * Writes the newest [limit] lines into `hub-logs.txt` under the app's external files dir
     * (`Android/data/<pkg>/files/`, readable over USB/MTP) and returns that file. Falls back to
     * internal storage when no external volume is mounted.
     */
    @Synchronized
    fun export(context: android.content.Context, limit: Int = 2000): File? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val out = File(dir, "hub-logs.txt")
        val body = ring.toList().takeLast(limit).joinToString("\n")
        return runCatching {
            out.writeText("AgentBridge Hub — журнал (${count()} записей)\n$body\n")
            out
        }.getOrNull()
    }

    /** Everything the file holds, oldest first (used when the ring has been restarted). */
    @Synchronized
    fun tailFromFile(lines: Int = 300): List<String> {
        val target = file ?: return emptyList()
        return runCatching { target.readLines().takeLast(lines) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun clear() {
        ring.clear()
        runCatching { file?.writeText("") }
        write("INFO", "hub", "журнал очищен")
    }

    fun count(): Int = synchronized(this) { ring.size }

    private fun String.priority(): Int = when (this) {
        "ERROR" -> Log.ERROR
        "WARN" -> Log.WARN
        "DEBUG" -> Log.DEBUG
        else -> Log.INFO
    }
}
