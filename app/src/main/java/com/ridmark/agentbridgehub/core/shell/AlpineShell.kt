package com.ridmark.agentbridgehub.core.shell

import android.content.Context
import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.core.tools.Workspace
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Настоящая Alpine-оболочка внутри приложения (Ф5: PRoot-движок за той же абстракцией, что и
 * [LocalShell]).
 *
 * «Встроенная» оболочка запускает `/system/bin/sh` песочницы — это игрушечный shell без пакетов.
 * Здесь приносится настоящий rootfs Alpine, а `proot` даёт `/bin/sh` из него, `apk` для
 * установки пакетов и обычный набор утилит.
 *
 * Из чего состоит:
 *  — `proot` — статически собранный бинарь aarch64 (единственный способ на телефоне обойти
 *    отсутствие root: ptrace-эмуляция chroot в своём же uid);
 *  — `alpine-minirootfs` — обычный tar.gz, распаковывается своим распаковщиком ([TarGz]), потому
 *    что `tar` в песочнице Android не гарантирован;
 *  — рабочее пространство хаба прокидывается внутрь (`-b workspace:/work`), чтобы файлы,
 *    созданные агентом, были видны обеим оболочкам.
 *
 * Ничего не скачивается само: установка только по явному нажатию — это ~5 МБ трафика и
 * несколько тысяч файлов на диске.
 */
object AlpineShell {

    /** Проверенная сборка: v5.4.0, aarch64, статическая — запускается как обычный файл. */
    private const val PROOT_URL =
        "https://github.com/ysdragon/proot-static/releases/download/v5.4.0/proot-aarch64-static"

    /** Официальный minirootfs Alpine под arm64. */
    private const val ROOTFS_URL =
        "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.0-aarch64.tar.gz"

    private const val MAX_OUTPUT = 32 * 1024
    private const val DEFAULT_TIMEOUT_SEC = 120L

    /** Где что лежит: filesDir/alpine/{proot,rootfs}. */
    private fun base(context: Context): File = File(context.filesDir, "alpine").apply { mkdirs() }

    /** proot из APK: jniLibs кладёт бинарь в nativeLibraryDir под именем `libproot.so`. */
    private fun bundledProot(context: Context): File? =
        File(context.applicationInfo.nativeLibraryDir ?: "", "libproot.so")
            .takeIf { it.isFile && it.length() > 0 }

    // Android 10+ запрещает exec из записываемого каталога приложения (W^X), а nativeLibraryDir
    // монтируется исполняемым — поэтому proot едет внутри APK. Остальные пути оставлены как
    // запасные для сборок без .so в APK. Признак «кладу в code_cache» — бит запуска.
    fun prootFile(context: Context): File {
        bundledProot(context)?.let { return it }
        val alt = File(context.codeCacheDir ?: context.cacheDir, "proot")
        if (alt.exists() && alt.canExecute()) return alt
        return File(base(context), "proot")
    }

    fun rootfsDir(context: Context): File = File(base(context), "rootfs")

    /** Установлена ли оболочка целиком (бинарь + корень). */
    // /bin/sh в Alpine — симлинк на /bin/busybox, а File.exists() идёт ПО ссылке, то есть
    // в корень Android, где /bin/busybox нет. Поэтому проверяем саму ссылку, не разыменовывая.
    // Бит запуска у busybox тоже проверяем: установки без прав из tar (до 1.0.139) не годятся —
    // их надо распаковать заново, иначе proot не сможет запустить /bin/sh.
    fun isReady(context: Context): Boolean =
        prootFile(context).let { it.isFile && it.length() > 0 } &&
            File(rootfsDir(context), "bin/busybox").let { it.isFile && it.canExecute() } &&
            java.nio.file.Files.exists(
                File(rootfsDir(context), "bin/sh").toPath(),
                java.nio.file.LinkOption.NOFOLLOW_LINKS
            )

    /**
     * Ставит оболочку: скачивает proot и minirootfs и распаковывает корень.
     *
     * [progress] — человекочитаемая строка для UI, [onDone] — итог. Работа блокирующая, экран
     * вызывает её из coroutine.
     */
    fun install(
        context: Context,
        progress: (String) -> Unit = {},
        onDone: (Boolean, String) -> Unit
    ) {
        runCatching {
            // proot из APK уже исполняемый: скачивание и chmod не нужны (и невозможны — W^X).
            val bundled = bundledProot(context)
            if (bundled != null) {
                progress("proot: из APK (${bundled.length() / 1024} КБ)")
                HubLog.info("shell", "proot из APK: ${bundled.absolutePath}")
            } else {
                progress("proot: скачивание…")
                val proot = File(base(context), "proot")
                val prootTmp = File(proot.absolutePath + ".tmp")
                download(PROOT_URL, prootTmp, onProgress = progress)
                if (proot.exists()) proot.delete()
                if (!prootTmp.renameTo(proot)) error("не удалось переименовать proot")
                proot.setExecutable(true, false)
                // На части прошивок Java-setExecutable не даёт биту запуска в приватном каталоге —
                // добиваем системным chmod и проверяем результат до запуска.
                if (!proot.canExecute()) {
                    runCatching {
                        ProcessBuilder("/system/bin/chmod", "755", proot.absolutePath)
                            .redirectErrorStream(true).start().waitFor()
                    }
                }
                if (proot.canExecute().not()) {
                    // Последняя попытка: code_cache на части прошивок монтируется исполняемым.
                    val alt = File(context.codeCacheDir ?: context.cacheDir, "proot")
                    proot.copyTo(alt, overwrite = true)
                    alt.setExecutable(true, false)
                    if (!alt.canExecute()) error("proot нельзя запустить из приватного каталога приложения")
                }
            }

            progress("Alpine: скачивание rootfs…")
            val tgz = File(base(context), "rootfs.tar.gz")
            download(ROOTFS_URL, tgz, onProgress = progress)

            progress("Alpine: распаковка…")
            val root = rootfsDir(context)
            root.mkdirs()
            val stats = TarGz.extract(tgz, root)
            tgz.delete()
            HubLog.info("shell", "Распаковка rootfs: $stats")

            if (!isReady(context)) error("после распаковки нет /bin/sh в rootfs ($stats)")
            val version = File(root, "etc/alpine-release").takeIf { it.isFile }
                ?.readText()?.trim().orEmpty()
            HubLog.info("shell", "Alpine установлен: ${version.ifBlank { "?" }}")
            onDone(true, "Alpine готов${if (version.isNotBlank()) " (v$version)" else ""} · $stats")
            return
        }.onFailure { e ->
            HubLog.warn("shell", "Не удалось установить Alpine: ${e.message}")
            onDone(false, "Ошибка установки: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Удалить установку (освободить ~5 МБ и тысячи файлов). */
    fun uninstall(context: Context): String {
        val ok = base(context).deleteRecursively()
        return if (ok) "Alpine удалён" else "Не удалось удалить полностью"
    }

    /**
     * Выполняет [command] настоящим `/bin/sh` из Alpine.
     *
     * Внутри: `-0` (виртуальный root, иначе `apk` откажется работать), `-b /dev -b /proc -b /sys`
     * (без них ломаются многие утилиты), `-b workspace:/work` (общий каталог с хабом) и `-w /work`.
     */
    fun run(
        context: Context,
        command: String,
        timeoutSec: Long = DEFAULT_TIMEOUT_SEC
    ): LocalShell.Receipt {
        if (!isReady(context)) {
            return LocalShell.Receipt(
                code = 78,
                output = "Оболочка Alpine не установлена: Настройки → Терминал → «Установить Alpine»",
                dir = "/work",
                timedOut = false
            )
        }
        val root = rootfsDir(context)
        val proot = prootFile(context)
        val workspace = Workspace.rootDir() ?: File(context.filesDir, "workspace").apply { mkdirs() }

        val cmd = listOf(
            proot.absolutePath,
            "--link2symlink",
            "-0",
            "-r", root.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${workspace.absolutePath}:/work",
            "-w", "/work",
            "/bin/sh", "-c", command
        )
        return runCatching {
            val pb = ProcessBuilder(cmd)
            // proot собирает себе «склеенный» корень в $PROOT_TMP_DIR (по умолчанию /tmp, которого
            // в Android нет и который приложению недоступен) — даём свой каталог в cache.
            val prootTmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
            pb.environment().apply {
                put("HOME", "/root")
                put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
                put("TMPDIR", "/tmp")
                put("PROOT_TMP_DIR", prootTmp.absolutePath)
                // Как в Minis: loader proot берём из nativeLibraryDir (в APK он лежит как
                // libproot-loader.so). Без PROOT_LOADER proot отдаёт ошибку «the loader was not found».
                val loader = File(context.applicationInfo.nativeLibraryDir, "libproot-loader.so")
                put("PROOT_LOADER", loader.absolutePath)
                put("PROOT_LOADER_32", loader.absolutePath)
                put("LD_LIBRARY_PATH", context.applicationInfo.nativeLibraryDir)
                put("LANG", "C.UTF-8")
                put("TERM", "xterm-256color")
            }
            pb.directory(workspace)

            val started = System.currentTimeMillis()
            val proc = pb.start()
            proc.outputStream.close()
            val out = readLimited(proc.inputStream)
            val err = readLimited(proc.errorStream)
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching LocalShell.Receipt(
                    code = 124,
                    output = (out + "\n" + err).trim().take(MAX_OUTPUT) +
                        "\nпревышен таймаут ${timeoutSec}с",
                    dir = "/work",
                    timedOut = true
                )
            }
            val code = proc.exitValue()
            HubLog.info(
                "shell",
                "alpine «${command.take(60)}» → код $code за ${System.currentTimeMillis() - started} мс"
            )
            LocalShell.Receipt(
                code = code,
                output = listOf(out, err).filter { it.isNotBlank() }.joinToString("\n").trim()
                    .take(MAX_OUTPUT),
                dir = "/work",
                timedOut = false
            )
        }.getOrElse { e ->
            LocalShell.Receipt(
                code = -1,
                output = "proot не запустился: ${e.message ?: e.javaClass.simpleName}",
                dir = "/work",
                timedOut = false
            )
        }
    }

    private fun readLimited(stream: java.io.InputStream): String {
        val buf = ByteArray(4096)
        val sb = StringBuilder()
        stream.use {
            while (sb.length < MAX_OUTPUT) {
                val n = it.read(buf)
                if (n <= 0) break
                sb.append(String(buf, 0, n, Charsets.UTF_8))
            }
        }
        return sb.toString().take(MAX_OUTPUT)
    }

    /** Скачивание с человеческим прогрессом: «скачано 2,1 из 4,0 МБ». */
    private fun download(url: String, target: File, onProgress: (String) -> Unit = {}) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AgentBridgeHub")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode} на $url")
            val total = conn.contentLengthLong.coerceAtLeast(0)
            var done = 0L
            var mark = 0L
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(target).use { file ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        file.write(buf, 0, n)
                        done += n
                        if (done - mark > 512 * 1024) {
                            mark = done
                            onProgress(
                                "скачано %.1f МБ".format(done / 1024.0 / 1024.0) +
                                    if (total > 0) " из %.1f".format(total / 1024.0 / 1024.0) else ""
                            )
                        }
                    }
                }
            }
            if (total > 0 && target.length() != total) {
                error("неполное скачивание: ${target.length()} из $total байт")
            }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Распаковщик `.tar.gz` без внешних зависимостей.
 *
 * Нужен ровно для minirootfs: `tar` в песочнице Android не гарантирован, а формат простой —
 * 512-байтные заголовки ustar, содержимое с выравниванием по 512, тип файла в байте 156.
 * Поддерживаются обычные файлы, каталоги и символические ссылки; жёсткие ссылки копируются
 * содержимым (для rootfs это допустимо и не ломает `apk`).
 */
object TarGz {

    fun extract(archive: File, into: File): String {
        into.mkdirs()
        val root = into.canonicalFile
        var files = 0
        var dirs = 0
        var links = 0
        var failedLinks = 0
        val trace = StringBuilder()
        GZIPInputStream(archive.inputStream().buffered(64 * 1024)).use { gz ->
            val header = ByteArray(512)
            while (true) {
                if (!readFully(gz, header, 512)) return@use
                if (header.all { it == 0.toByte() }) return@use

                val name = readString(header, 0, 100)
                val prefix = readString(header, 345, 155)
                val fullName = if (prefix.isBlank()) name else "$prefix/$name"
                val size = readOctal(header, 124, 12)
                val mode = readOctal(header, 100, 8).toInt()
                val type = header[156].toInt().toChar()
                val linkName = readString(header, 157, 100)

                val target = safeResolve(root, fullName)
                if (trace.length < 600) trace.append(type).append(' ').append(fullName).append(':').append(size).append(" | ")
                if (target == null) {
                    skip(gz, size)
                    continue
                }
                when (type) {
                    '5' -> { target.mkdirs(); applyMode(target, mode); dirs++ }
                    '2' -> {
                        target.parentFile?.mkdirs()
                        target.delete()
                        // Симлинк нужен почти половине rootfs (/bin/sh → busybox). Внешний `ln`
                        // из PATH приложения не находится (это не shell Android) — берём NIO.
                        val made = runCatching {
                            java.nio.file.Files.createSymbolicLink(
                                target.toPath(),
                                java.nio.file.Paths.get(linkName)
                            )
                        }.isSuccess
                        if (made) links++ else failedLinks++
                    }
                    '1' -> {
                        val src = safeResolve(root, linkName)
                        if (src != null && src.isFile) {
                            target.parentFile?.mkdirs()
                            src.copyTo(target, overwrite = true)
                            applyMode(target, mode)
                        }
                        skip(gz, size)
                    }
                    '0', '\u0000' -> {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { out -> copyExactly(gz, out, size) }
                        // Из архива файлы приходят с правами (обычно 0644/0755): без них /bin/busybox
                        // оказывался неисполняемым и proot не мог запустить /bin/sh.
                        applyMode(target, mode)
                        files++
                    }
                    else -> skip(gz, size)
                }
            }
        }
        return "файлов $files, каталогов $dirs, ссылок $links" +
            if (failedLinks > 0) " (не создано ссылок: $failedLinks)" else "" +
            " · первые: $trace"
    }

    /** Права из заголовка tar (поле mode): без них распакованный rootfs не исполняется. */
    private fun applyMode(target: File, mode: Int) {
        val bits = mode and 0x1FF
        if (bits == 0) return
        val ppt = java.nio.file.attribute.PosixFilePermission::class.java
        val perms = java.util.EnumSet.noneOf(ppt)
        fun add(bit: Int, perm: java.nio.file.attribute.PosixFilePermission) {
            if (bits and bit != 0) perms.add(perm)
        }
        add(0b100000000, java.nio.file.attribute.PosixFilePermission.OWNER_READ)
        add(0b010000000, java.nio.file.attribute.PosixFilePermission.OWNER_WRITE)
        add(0b001000000, java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE)
        add(0b000100000, java.nio.file.attribute.PosixFilePermission.GROUP_READ)
        add(0b000010000, java.nio.file.attribute.PosixFilePermission.GROUP_WRITE)
        add(0b000001000, java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE)
        add(0b000000100, java.nio.file.attribute.PosixFilePermission.OTHERS_READ)
        add(0b000000010, java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE)
        add(0b000000001, java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE)
        if (perms.isEmpty()) return
        runCatching {
            java.nio.file.Files.setPosixFilePermissions(
                java.nio.file.Paths.get(target.absolutePath),
                perms
            )
        }
    }

    private fun readFully(gz: GZIPInputStream, buf: ByteArray, len: Int): Boolean {
        var read = 0
        while (read < len) {
            val n = gz.read(buf, read, len - read)
            if (n <= 0) return read > 0
            read += n
        }
        return true
    }

    private fun safeResolve(root: File, name: String): File? {
        val cleaned = name.removePrefix("./").trimEnd('/')
        if (cleaned.isEmpty()) return null
        val f = File(root, cleaned).canonicalFile
        return if (f.path.startsWith(root.path)) f else null
    }

    private fun readString(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8).trim()
    }

    private fun readOctal(b: ByteArray, off: Int, len: Int): Long {
        val s = readString(b, off, len).filter { it in '0'..'7' }
        return if (s.isEmpty()) 0L else s.toLong(8)
    }

    private fun copyExactly(gz: GZIPInputStream, out: FileOutputStream, size: Long) {
        var left = size
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = gz.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            left -= n
        }
        out.flush()
        // Выравнивание после данных — читаем ровно pad байт: skip() сам добавляет паддинг,
        // и вызов skip(pad) сдвинул бы поток на целый лишний блок.
        val pad = ((512 - (size % 512)) % 512).toInt()
        if (pad > 0) {
            val buf2 = ByteArray(pad)
            readFully(gz, buf2, pad)
        }
    }

    private fun skip(gz: GZIPInputStream, size: Long) {
        var left = size + (512 - (size % 512)) % 512
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = gz.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) return
            left -= n
        }
    }
}
