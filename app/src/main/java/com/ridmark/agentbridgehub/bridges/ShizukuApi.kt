package com.ridmark.agentbridgehub.bridges

import android.content.pm.PackageManager
import com.ridmark.agentbridgehub.core.HubLog

/**
 * Thin, crash-proof wrapper around the Shizuku API (`dev.rikka.shizuku`, API V23).
 *
 * The library is a real dependency of this build, but Shizuku itself is optional: every entry
 * point is guarded, so a phone without a running Shizuku service gets `false` instead of a crash.
 *
 * What it gives the hub: a **privileged shell** (`Shizuku.newProcess`) that runs as `shell`
 * (uid 2000), which is what `adb shell` would be — no root required, but the user must grant the
 * app the Shizuku permission once through [requestPermission].
 */
object ShizukuApi {

    /** Is the Shizuku service reachable (the user started Shizuku and it is still running)? */
    fun binderAlive(): Boolean = runCatching {
        rikka.shizuku.Shizuku.pingBinder()
    }.getOrElse { e ->
        HubLog.warn("shizuku", "pingBinder недоступен: ${e.message ?: e.javaClass.simpleName}")
        false
    }

    /** Has the user granted this app the Shizuku permission? */
    fun permissionGranted(): Boolean = runCatching {
        binderAlive() && rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Asks Shizuku to show its permission dialog. Returns false when the service is not running. */
    fun requestPermission(requestCode: Int): Boolean = runCatching {
        if (!binderAlive()) return false
        rikka.shizuku.Shizuku.requestPermission(requestCode)
        true
    }.getOrDefault(false)

    /** Registers a one-shot listener for the permission result; `grantResult` is a PERMISSION_* code. */
    fun addPermissionListener(listener: (requestCode: Int, grantResult: Int) -> Unit) {
        runCatching {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener { code, result ->
                listener(code, result)
            }
        }
    }

    data class Result(val exitCode: Int, val stdout: String, val stderr: String)

    /**
     * Runs `sh -c <command>` as the shell user and returns what it actually printed.
     *
     * Blocks until the command finishes, so callers must be off the main thread. Each stream is
     * capped: the point is to let an agent see an answer, not to pipe a whole log file through.
     */
    fun exec(command: String, timeoutMs: Long = 15_000): Result {
        val process = newProcess(command)
        val stdout = process.inputStream.bufferedReader().use { reader ->
            readCapped(reader, CAP)
        }
        val finished = runCatching {
            process.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!finished) runCatching { process.destroy() }
        val stderr = runCatching {
            process.errorStream.bufferedReader().use { reader ->
                if (reader.ready()) readCapped(reader, CAP) else ""
            }
        }.getOrDefault("")
        val code = runCatching { process.exitValue() }.getOrElse { -1 }
        return Result(if (finished) code else -1, stdout, stderr)
    }

    /**
     * Shizuku's own helper (`Shizuku.newProcess`) is package-private in the published library, so it
     * is reached reflectively: it is exactly the binder call the library makes itself, and a failure
     * here surfaces as an exception the caller reports honestly instead of a crash.
     */
    private fun newProcess(command: String): Process {
        val method = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        val result = method.invoke(null, arrayOf("sh", "-c", command), null, null)
        return result as Process
    }

    private const val CAP = 8_000

    private fun readCapped(reader: java.io.BufferedReader, limit: Int): String {
        val builder = StringBuilder()
        var ch = reader.read()
        while (ch != -1 && builder.length < limit) {
            builder.append(ch.toChar())
            ch = reader.read()
        }
        return builder.toString()
    }
}
