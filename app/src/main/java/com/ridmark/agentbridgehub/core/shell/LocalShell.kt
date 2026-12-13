package com.ridmark.agentbridgehub.core.shell

import android.content.Context
import com.ridmark.agentbridgehub.core.tools.Workspace
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Встроенная оболочка хаба (Ф3, шаг «свой шелл»).
 *
 * Зачем:Termux и Shizuku — внешние зависимости, которых у человека может не быть вовсе.
 * Android всегда даёт приложению `/system/bin/sh` внутри его же песочницы, и этого достаточно
 * для реальной работы: файлы рабочего пространства, `cat`/`grep`/`find`, запуск своих скриптов.
 *
 * Что даёт поверх одной команды `sh -c`:
 *  — рабочая папка запоминается между командами: `cd site` в следующей команде уже действует;
 *  — окружение фиксировано (HOME, TMPDIR, PATH), поэтому вывод не зависит от того, кто запустил;
 *  — жёсткий таймаут и ограничение вывода: длинная команда не подвешивает сервис.
 *
 * Это не chroot: видна вся песочница приложения, а не «весь телефон». Так и задумано —
 * выйти за пределы песочницы может только мост Shizuku, и он HIGH-риск.
 */
object LocalShell {

    /** Сколько символов вывода отдаём наружу: больше модели всё равно не прочитают. */
    private const val MAX_OUTPUT = 32 * 1024

    /** Таймаут по умолчанию: столько ждём команду, прежде чем убить процесс. */
    private const val DEFAULT_TIMEOUT_SEC = 60L

    /** Рабочая папка сохраняется между вызовами, пока жив процесс приложения. */
    @Volatile
    private var cwd: String? = null

    /** Текущая рабочая папка (для UI и для следующей команды). */
    fun currentDir(): String = cwd ?: Workspace.rootDir()?.absolutePath ?: "/"

    /** Сбросить рабочую папку в корень рабочего пространства. */
    fun reset() {
        cwd = null
    }

    /**
     * Выполняет [command] и возвращает настоящий вывод вместе с кодом возврата.
     *
     * `success` считается по коду возврата, а не по пустому stderr: `grep`, у которого ничего
     * не нашлось, отдаёт код 1 и это не поломка.
     */
    fun run(
        context: Context,
        command: String,
        timeoutSec: Long = DEFAULT_TIMEOUT_SEC
    ): Receipt {
        val root = Workspace.rootDir() ?: File(context.filesDir, "workspace").apply { mkdirs() }
        val dir = cwd?.let { File(it) }?.takeIf { it.isDirectory } ?: root
        if (dir == root) cwd = null

        // Каждая команда стартует в сохранённой папке, а `__PWD__` в конце сообщает, куда
        // она перешла. Так `cd` «запоминается», хотя sh живёт ровно одну команду.
        val script = "cd \"${dir.absolutePath}\" || exit 70\n" +
            command + "\n" +
            "__rc=\$?\n" +
            "printf '\\n__PWD__%s\\n' \"$(pwd)\"\n" +
            "exit \$__rc"

        val builder = ProcessBuilder("/system/bin/sh", "-c", script)
        builder.directory(dir)
        builder.redirectErrorStream(true)
        val env = builder.environment()
        env["HOME"] = dir.absolutePath
        env["TMPDIR"] = File(context.cacheDir, "tmp").apply { mkdirs() }.absolutePath
        env["PATH"] = "/system/bin:/system/xbin:/vendor/bin"
        env["TERM"] = "dumb"

        return try {
            val process = builder.start()
            // Вывод читаем отдельным потоком: иначе большой вывод заполняет трубу и команда
            // висит до таймаута, хотя на самом деле работает.
            val buffer = StringBuilder()
            val reader = Thread {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            synchronized(buffer) {
                                if (buffer.length < MAX_OUTPUT) buffer.append(line).append('\n')
                            }
                        }
                    }
                } catch (_: Exception) {
                    // поток закрылся — это нормально при destroyForcibly
                }
            }.apply { isDaemon = true; start() }
            val done = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!done) {
                process.destroyForcibly()
                reader.join(500)
                return Receipt(
                    code = 124,
                    output = ("команда не уложилась в $timeoutSec с — прервана\n" +
                        synchronized(buffer) { buffer.toString() }).take(MAX_OUTPUT),
                    dir = dir.absolutePath,
                    timedOut = true
                )
            }
            reader.join(1000)
            val raw = synchronized(buffer) { buffer.toString() }
            val code = process.exitValue()
            val pwdLine = raw.lineSequence().lastOrNull { it.startsWith("__PWD__") }
            if (pwdLine != null) {
                val newDir = pwdLine.removePrefix("__PWD__").trim()
                if (newDir.isNotBlank()) cwd = newDir
            }
            val output = raw.lineSequence().filterNot { it.startsWith("__PWD__") }.joinToString("\n")
                .trim('\n')
            Receipt(code = code, output = output, dir = currentDir(), timedOut = false)
        } catch (e: Exception) {
            Receipt(
                code = -1,
                output = "не удалось запустить /system/bin/sh: ${e.message ?: e.javaClass.simpleName}",
                dir = dir.absolutePath,
                timedOut = false
            )
        }
    }

    /** Результат выполнения: код возврата, вывод и папка, в которой оказалась оболочка. */
    data class Receipt(
        val code: Int,
        val output: String,
        val dir: String,
        val timedOut: Boolean
    ) {
        val success: Boolean get() = code == 0
    }
}
