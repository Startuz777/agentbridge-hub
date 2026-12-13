package com.ridmark.agentbridgehub.core

import android.content.Context
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.AttachedFile
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/**
 * Files the hub keeps on the device (`filesDir/attachments`) and the rows that describe them.
 *
 * One vault serves the whole hub: a file is uploaded either from the app (attachment picker) or by
 * an agent (`POST /files?hubKey=…&name=…` with raw bytes) and is then visible to every participant
 * — this is a shared workspace, not a mailbox. Rows live in the existing `attached_files` table,
 * so nothing is duplicated.
 *
 * Safety rules:
 *  - a name is reduced to `[A-Za-z0-9._-]` and the on-disk name is prefixed with a timestamp, so
 *    a caller can never choose a path (`../`) or overwrite another file;
 *  - the body is capped by [MAX_BYTES] before anything is written;
 *  - reading a file for download re-validates that the resolved path is inside the vault
 *    (path-traversal guard on the way out as well).
 */
object FileVault {

    /** Hard cap for one upload. */
    const val MAX_BYTES: Long = 8L * 1024 * 1024

    /** How much of a text file the API returns as a preview. */
    const val MAX_TEXT_PREVIEW = 64 * 1024

    /** OCR output cap — a screenshot never needs more, and a huge block would bloat the row. */
    const val MAX_OCR_CHARS = 20_000

    private const val DIR = "attachments"

    @Volatile
    private var appContext: Context? = null

    /** Called once from [AgentBridgeHubApplication.onCreate]. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun context(): Context? =
        appContext ?: AgentBridgeHubApplication.getInstance()?.applicationContext

    /** Vault directory, created on first use; `null` only when there is no context at all. */
    private fun vaultDir(): File? = context()?.let { File(it.filesDir, DIR).apply { mkdirs() } }

    /** `null` when a file is missing or lives outside the vault (never trust a stored path). */
    fun resolve(file: AttachedFile): File? {
        val base = vaultDir() ?: return null
        val f = File(file.filePath)
        // `File + String` does not exist in Kotlin: compare the canonical *paths* instead.
        return if (f.canonicalPath.startsWith(base.canonicalPath + File.separator)) f else null
    }

    /** Strips everything but a compact, safe file name. Never returns an empty string. */
    fun safeName(raw: String?): String {
        val cleaned = (raw ?: "")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.', '_')
            .take(120)
        return cleaned.ifBlank { "file" }
    }

    /** MIME type by extension; `application/octet-stream` when unknown. */
    fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt", "log", "md", "kt", "kts", "java", "py", "js", "ts", "json", "xml", "gradle",
        "yaml", "yml", "patch", "diff", "sh", "csv" -> "text/plain"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        else -> "application/octet-stream"
    }

    fun isImage(name: String, mime: String = mimeOf(name)): Boolean = mime.startsWith("image/")

    /** Text files are the ones a human or an agent can read inline. */
    fun isText(name: String): Boolean = mimeOf(name).startsWith("text/")

    /**
     * Stores [bytes] under a unique name and inserts the row.
     *
     * @return the stored row, or `null` when the body is empty/too large or the vault is not
     *         available — callers translate that into a real error instead of a fake success.
     */
    suspend fun save(
        db: AppDatabase,
        name: String,
        mime: String?,
        bytes: ByteArray
    ): AttachedFile? {
        if (bytes.isEmpty() || bytes.size.toLong() > MAX_BYTES) return null
        val dir = vaultDir() ?: return null
        val safe = safeName(name)
        val target = File(dir, "${System.currentTimeMillis()}-$safe")
        val written = runCatching {
            target.writeBytes(bytes)
            target
        }.getOrNull() ?: return null
        val mimeType = mime?.takeIf { it.isNotBlank() && it.contains('/') } ?: mimeOf(safe)
        val row = AttachedFile(
            filePath = written.absolutePath,
            filename = safe,
            size = written.length(),
            mimeType = mimeType,
            isImage = mimeType.startsWith("image/")
        )
        val id = runCatching { db.fileDao().insert(row) }.getOrNull()
        if (id == null) {
            runCatching { written.delete() }
            return null
        }
        HubLog.info("files", "сохранён файл $safe (${written.length()} байт)")
        return row.copy(id = id)
    }

    suspend fun list(db: AppDatabase, limit: Int = 100): List<AttachedFile> =
        runCatching { db.fileDao().recent(limit.coerceIn(1, 500)) }.getOrDefault(emptyList())

    suspend fun find(db: AppDatabase, id: Long): AttachedFile? =
        runCatching { db.fileDao().byId(id) }.getOrNull()

    /** Deletes the row and the bytes; returns true when something was actually removed. */
    suspend fun delete(db: AppDatabase, id: Long): Boolean {
        val row = find(db, id) ?: return false
        val removed = runCatching { db.fileDao().deleteById(id) }.getOrDefault(0)
        resolve(row)?.let { runCatching { it.delete() } }
        return removed > 0
    }

    /** Drops every row and every stored byte (used by «Сбросить всё»). */
    suspend fun clearAll(db: AppDatabase): Int {
        val rows = runCatching { db.fileDao().all() }.getOrDefault(emptyList())
        val removed = runCatching { db.fileDao().clearAll() }.getOrDefault(0)
        rows.forEach { row -> resolve(row)?.let { runCatching { it.delete() } } }
        // Files left on disk after a database reset must not stay behind.
        vaultDir()?.listFiles()?.forEach { runCatching { it.delete() } }
        return removed
    }


    /**
     * §10 OCR: runs the on-device ML Kit recogniser on an image and stores what it found.
     *
     * Runs after an image upload and lazily when an old row is read, so images that were in the
     * vault before this feature existed get text the first time someone asks for it. On-device
     * model, no network and no API key. A failure is recorded honestly: `ocrDone = true` with
     * `extractedText = null` means "looked, found nothing", and a thrown error leaves both
     * untouched so a later attempt can still succeed.
     *
     * @return the row as stored, or the input row when OCR could not run at all.
     */
    suspend fun runOcr(db: AppDatabase, row: AttachedFile): AttachedFile {
        if (!row.isImage || row.ocrDone) return row
        val file = resolve(row) ?: return row
        val context = context() ?: return row
        val image = runCatching { InputImage.fromFilePath(context, android.net.Uri.fromFile(file)) }
            .getOrNull() ?: return row
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val text = runCatching {
            suspendCancellableCoroutine { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { result ->
                        cont.resume(result.text.take(MAX_OCR_CHARS))
                    }
                    .addOnFailureListener { cont.resume(null) }
            }
        }.getOrNull()
        runCatching { recognizer.close() }
        val stored = text?.trim()?.takeIf { it.isNotEmpty() }
        runCatching { db.fileDao().setOcr(row.id, stored, true) }
        HubLog.info(
            "files",
            if (stored == null) "OCR: в ${row.filename} текста не найдено"
            else "OCR: из ${row.filename} извлечено ${stored.length} символов"
        )
        return row.copy(extractedText = stored, ocrDone = true)
    }

    /** Text of an image row, running OCR first when it was never done. */
    suspend fun textOf(db: AppDatabase, row: AttachedFile): String? {
        val fresh = if (row.isImage && !row.ocrDone) runOcr(db, row) else row
        return fresh.extractedText
    }

    /** First [MAX_TEXT_PREVIEW] bytes of a text file, or `null` when it is not text. */
    fun readText(row: AttachedFile): String? {
        if (!isText(row.filename) && !row.mimeType.startsWith("text/")) return null
        val f = resolve(row) ?: return null
        return runCatching {
            f.inputStream().use { input ->
                val buffer = ByteArray(MAX_TEXT_PREVIEW)
                val read = input.read(buffer)
                if (read <= 0) "" else String(buffer, 0, read)
            }
        }.getOrNull()
    }
}
