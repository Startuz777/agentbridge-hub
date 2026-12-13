package com.ridmark.agentbridgehub.core.tools

import android.content.Context
import com.ridmark.agentbridgehub.core.HubLog
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Фоновые процессы рабочего пространства (Ф3).
 *
 * Команда запускается в собственной папке хаба (`filesDir/workspace`), вывод пишется в
 * `filesDir/bg/<id>.log`, поэтому его можно читать после завершения. Процессы живут в памяти
 * приложения: **после убийства процесса приложения они не переживают перезапуск** — это
 * ограничение честно сообщается в списке. PTY нет: интерактивные программы (vi, top) работать
 * не будут, для них нужен настоящий терминал.
 */
object BackgroundShell {

    /** Предел одновременных фоновых процессов, чтобы модель не выела телефон. */
    const val MAX_JOBS = 4

    /** Сколько байт лога отдаёт `logs`, и сколько хранится на диске. */
    const val MAX_LOG_BYTES = 32 * 1024
    private const val KEEP_LOG_BYTES = 512 * 1024L

    data class Job(
        val id: String,
        val command: String,
        val pid: Long,
        val startedAt: Long,
        val log: File,
        val process: Process?
    ) {
        val running: Boolean get() = process?.isAlive == true
    }

    private val jobs = ConcurrentHashMap<String, Job>()
    private val counter = AtomicInteger(0)

    @Volatile
    private var dir: File? = null

    fun init(context: Context) {
        dir = File(context.filesDir, "bg").apply { mkdirs() }
    }

    fun start(command: String): Result<Job> {
        val cmd = command.trim()
        if (cmd.isEmpty()) return Result.failure(IllegalArgumentException("пустая команда"))
        if (cmd.length > 2000) return Result.failure(IllegalArgumentException("команда длиннее 2000 символов"))
        val root = Workspace.rootDir() ?: return Result.failure(IllegalStateException("рабочая папка не готова"))
        val base = dir ?: return Result.failure(IllegalStateException("папка фоновых процессов не готова"))
        purgeFinished()
        if (running().size >= MAX_JOBS) {
            return Result.failure(IllegalStateException("уже работает $MAX_JOBS процессов — остановите один"))
        }
        val id = "job-${counter.incrementAndGet()}-${System.currentTimeMillis() % 100000}"
        val log = File(base, "$id.log")
        return runCatching {
            val builder = ProcessBuilder("/system/bin/sh", "-c", cmd)
                .directory(root)
                .redirectErrorStream(true)
            builder.environment()["HOME"] = root.absolutePath
            builder.environment()["TMPDIR"] = File(root, ".tmp").apply { mkdirs() }.absolutePath
            val process = builder.start()
            val job = Job(id, cmd, pidOf(process), System.currentTimeMillis(), log, process)
            // Вывод перекачивается в файл отдельным потоком: без этого `pm`/скрипт с большим
            // выводом блокируется на заполненном буфере.
            Thread({
                runCatching {
                    process.inputStream.use { input ->
                        log.outputStream().use { out ->
                            val buffer = ByteArray(8 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                                total += read
                                if (total > KEEP_LOG_BYTES) break
                            }
                            out.flush()
                        }
                    }
                }
                process.waitFor()
                HubLog.info("bg", "процесс $id завершён с кодом ${process.exitValue()}")
            }, "hub-bg-$id").apply { isDaemon = true }.start()
            jobs[id] = job
            HubLog.info("bg", "запущен $id: $cmd")
            job
        }
    }

    /**
     * PID процесса. `Process.pid()` есть не на всех уровнях API, поэтому берём его рефлексией и
     * честно отдаём 0, если платформа метода не даёт — идентификатор процесса остаётся [Job.id].
     */
    private fun pidOf(process: Process): Long = runCatching {
        (process.javaClass.getMethod("pid").invoke(process) as? Long) ?: 0L
    }.getOrDefault(0L)

    fun all(): List<Job> = jobs.values.sortedBy { it.startedAt }

    fun running(): List<Job> = all().filter { it.running }

    fun get(id: String): Job? = jobs[id.trim()]

    /** Хвост лога; `null`, если процесс неизвестен. */
    fun logs(id: String, tailBytes: Int = 4096): String? {
        val job = get(id) ?: return null
        if (!job.log.exists()) return ""
        val size = job.log.length()
        val skip = (size - tailBytes.coerceIn(256, MAX_LOG_BYTES)).coerceAtLeast(0)
        return runCatching {
            job.log.inputStream().use { input ->
                input.skip(skip)
                input.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrElse { "лог не прочитан: ${it.message}" }
    }

    /** Останавливает процесс: сначала мягко, через 2 с — принудительно. */
    fun stop(id: String): Result<String> {
        val job = get(id) ?: return Result.failure(IllegalArgumentException("нет процесса «$id»"))
        val process = job.process ?: return Result.success("процесс $id уже завершён")
        if (!process.isAlive) return Result.success("процесс $id уже завершён")
        process.destroy()
        runCatching {
            val done = process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) process.destroyForcibly()
        }
        HubLog.warn("bg", "процесс $id остановлен человеком")
        return Result.success("процесс $id остановлен")
    }

    /** Выбрасывает завершённые процессы старше часа, чтобы карта не росла бесконечно. */
    private fun purgeFinished() {
        val edge = System.currentTimeMillis() - 60 * 60 * 1000L
        for ((id, job) in jobs) {
            if (!job.running && job.startedAt < edge) jobs.remove(id)
        }
    }
}
