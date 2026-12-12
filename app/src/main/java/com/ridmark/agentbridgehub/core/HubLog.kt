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

    /** Clears the in-memory ring and truncates the file; the screen offers this as «Очистить». */
    @Synchronized
    fun clear() {
        ring.clear()
        runCatching { file?.writeText("") }
    }

    /** Newest last. [limit] caps what the screen shows; the ring keeps more for the next look. */
    @Synchronized
    fun lines(limit: Int = 300, minLevel: String = "DEBUG"): List<String> {
        val floor = when (minLevel) {
            "ERROR" -> 3
            "WARN" -> 2
            "INFO" -> 1
            else -> 0
        }
        val order = mapOf("DEBUG" to 0, "INFO" to 1, "WARN" to 2, "ERROR" to 3)
        return ring.filter { (order[it.split(' ').getOrNull(1) ?: "INFO"] ?: 0) >= floor }
            .takeLast(limit)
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
