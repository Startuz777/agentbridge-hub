package com.ridmark.agentbridgehub.core

import android.content.Context
import com.ridmark.agentbridgehub.data.AppDatabase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Полный снимок хаба (Ф5): база, настройки, рабочие пространства, вложения и навыки.
 *
 * Экспорт безопасен в любой момент: SQLite сначала делает `wal_checkpoint(FULL)`, поэтому в архив
 * попадает один согласованный файл базы, а не «база + отдельный WAL».
 *
 * Импорт намеренно двухшаговый. Пока приложение работает, Room держит базу открытой, а служба
 * пишет в неё — подменять файл «на горячую» значит потерять данные. Поэтому архив распаковывается
 * в `filesDir/restore`, ставится флаг, и подмена делается на старте приложения до открытия базы.
 */
object Backup {

    @Volatile
    private var appContext: android.content.Context? = null

    /** Контекст для API и экранов: сам Backup статичен, приложение отдаёт его на старте. */
    fun init(context: android.content.Context) {
        appContext = context.applicationContext
    }

    fun context(): android.content.Context? = appContext

    /** Файл базы, который создаёт Room (`AppDatabase.getInstance`). */
    private const val DB_NAME = "agentbridge_hub.db"

    /** Флаг «есть отложенное восстановление» — читается раньше, чем открывается база. */
    private const val PENDING = "restore.pending"

    private const val META = "meta.json"
    private const val RESTORE_DIR = "restore"
    private const val BACKUP_DIR = "backups"

    /** Что именно попадает в архив: путь внутри filesDir и запись в zip. */
    private val TREES = listOf("workspace" to "workspace", "attachments" to "attachments", "skills" to "skills")

    /** `prefs` лежит рядом с filesDir, а не внутри, поэтому копируется отдельно. */
    private val PREFS_DIR = "shared_prefs"

    /** Сколько байт максимум допускается в одном архиве: защита от «бэкапа» на гигабайт. */
    const val MAX_ZIP_BYTES = 256L * 1024 * 1024

    /** Экспорт в zip; возвращает готовый файл в `filesDir/backups`. */
    fun export(context: Context, db: AppDatabase): Result<File> = runCatching {
        // Один согласованный файл базы: WAL слит в основной файл. Cursor нужно ПРОЧИТАТЬ —
        // без moveToFirst() PRAGMA не выполняется, и в архив уходит устаревшая база (это уже
        // приводило к «откату» данных после восстановления).
        val merged = runCatching {
            db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { c ->
                // Первая колонка — busy: 0 значит «журнал слит полностью».
                c.moveToFirst() && c.getInt(0) == 0
            }
        }.getOrDefault(false)
        HubLog.info("backup", if (merged) "WAL слит в базу" else "WAL занят — в архив идут -wal/-shm")
        val outDir = File(context.filesDir, BACKUP_DIR).apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val file = File(outDir, "hub-backup-$stamp.zip")
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(META))
            val meta = buildString {
                append("{\"app\":\"agentbridge-hub\",\"createdAt\":").append(stamp)
                append(",\"db\":\"").append(DB_NAME).append("\",\"counts\":{")
                append("\"agents\":").append(countOf(db, "agents")).append(',')
                append("\"tasks\":").append(countOf(db, "tasks")).append(',')
                append("\"messages\":").append(countOf(db, "messages"))
                append("}}")
            }
            zip.write(meta.toByteArray())
            zip.closeEntry()
            val dbFile = context.getDatabasePath(DB_NAME)
            if (dbFile.exists()) {
                zip.putNextEntry(ZipEntry(DB_NAME))
                dbFile.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            // Если WAL не слился, без этих двух файлов архив описывает вчерашнее состояние.
            listOf("-wal", "-shm").forEach { suffix ->
                val side = File(dbFile.path + suffix)
                if (side.isFile && side.length() > 0) putFile(zip, DB_NAME + suffix, side)
            }
            // Настройки: NetworkPrefs, TurnPrefs, SkillsPrefs, PlannerPrefs, RoomPrefs, VoicePrefs…
            File(context.applicationInfo.dataDir, PREFS_DIR).listFiles()?.forEach { f ->
                if (f.isFile) putFile(zip, PREFS_DIR + "/" + f.name, f)
            }
            TREES.forEach { (dir, entry) ->
                val root = File(context.filesDir, dir)
                if (root.isDirectory) putTree(zip, entry, root)
            }
        }
        file
    }

    /**
     * Принять архив к восстановлению: распаковать в `restore/` и поставить флаг.
     *
     * Ничего живого не трогает — поэтому безопасно вызывать при работающей службе; изменения
     * вступят в силу после перезапуска приложения.
     */
    fun stageImport(context: Context, zipFile: File): Result<String> = runCatching {
        val size = zipFile.length()
        require(size in 1..MAX_ZIP_BYTES) { "архив пустой или больше ${MAX_ZIP_BYTES / 1024 / 1024} МБ" }
        val target = File(context.filesDir, RESTORE_DIR)
        target.deleteRecursively()
        target.mkdirs()
        var entries = 0
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                // Никаких `..` и абсолютных путей: архив не имеет права писать вне restore/.
                val parts = name.replace('\\', '/').trimEnd('/').split('/')
                require(parts.none { it == ".." || it.isEmpty() } && !name.startsWith("/")) {
                    "подозрительный путь в архиве: $name"
                }
                val out = File(target, name)
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().buffered().use { zip.copyTo(it) }
                    entries++
                }
                zip.closeEntry()
            }
        }
        require(entries > 0) { "в архиве нет файлов" }
        require(File(target, DB_NAME).exists() || File(target, META).exists()) {
            "это не архив хаба: нет ни базы, ни meta.json"
        }
        File(context.filesDir, PENDING).writeText(System.currentTimeMillis().toString())
        "архив принят ($entries файлов) — перезапустите приложение, чтобы восстановить"
    }

    /** Счётчики строк для meta.json: по ним видно, что архив не пустой. */
    private fun countOf(db: AppDatabase, table: String): Long = runCatching {
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { c ->
            if (c.moveToFirst()) c.getLong(0) else -1L
        }
    }.getOrDefault(-1L)

    /** Имя базы для подмены — нужно тестам и журналу. */
    fun databaseName(): String = DB_NAME

    /** Есть ли принятый архив, ждущий перезапуска. */
    fun hasPendingImport(context: Context): Boolean =
        File(context.filesDir, PENDING).exists() &&
            File(context.filesDir, RESTORE_DIR).isDirectory

    /**
     * Подмена данных на старте — вызывается до открытия базы.
     *
     * Копируется только то, что реально лежит в архиве: отсутствующий в архиве каталог не стирает
     * текущий. Флаг снимается последним, поэтому оборванное восстановление повторится.
     */
    fun applyPendingImport(context: Context): String? {
        if (!hasPendingImport(context)) return null
        val restore = File(context.filesDir, RESTORE_DIR)
        val dbFile = context.getDatabasePath(DB_NAME)
        var applied = 0
        File(restore, DB_NAME).takeIf { it.isFile }?.let { src ->
            dbFile.parentFile?.mkdirs()
            // Старый журнал WAL относится к прежней базе и после подмены только помешает.
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            src.copyTo(dbFile, overwrite = true)
            // Журнал из архива ставится после основного файла и только если он там есть.
            listOf("-wal", "-shm").forEach { suffix ->
                val side = File(restore, DB_NAME + suffix)
                if (side.isFile) {
                    side.copyTo(File(dbFile.path + suffix), overwrite = true)
                    applied++
                }
            }
            applied++
        }
        val prefsRestore = File(restore, PREFS_DIR)
        if (prefsRestore.isDirectory) {
            val prefsLive = File(context.applicationInfo.dataDir, PREFS_DIR).apply { mkdirs() }
            prefsRestore.listFiles()?.forEach { f ->
                if (f.isFile) {
                    f.copyTo(File(prefsLive, f.name), overwrite = true)
                    applied++
                }
            }
        }
        TREES.forEach { (dir, _) ->
            val src = File(restore, dir)
            if (src.isDirectory) applied += copyTree(src, File(context.filesDir, dir))
        }
        File(context.filesDir, PENDING).delete()
        restore.deleteRecursively()
        return "восстановлено файлов: $applied"
    }

    private fun copyTree(src: File, dst: File): Int {
        var n = 0
        src.walkTopDown().forEach { f ->
            val rel = f.relativeTo(src).path
            if (rel.isBlank() || rel.contains("..")) return@forEach
            val out = File(dst, rel)
            if (f.isDirectory) out.mkdirs() else {
                out.parentFile?.mkdirs()
                f.copyTo(out, overwrite = true)
                n++
            }
        }
        return n
    }

    private fun putFile(zip: ZipOutputStream, name: String, f: File) {
        zip.putNextEntry(ZipEntry(name))
        f.inputStream().buffered().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun putTree(zip: ZipOutputStream, entry: String, root: File) {
        root.walkTopDown().forEach { f ->
            val rel = f.relativeTo(root).path.replace('\\', '/')
            if (rel.isBlank()) return@forEach
            if (f.isDirectory) {
                zip.putNextEntry(ZipEntry("$entry/$rel/"))
                zip.closeEntry()
            } else {
                putFile(zip, "$entry/$rel", f)
            }
        }
    }
}
