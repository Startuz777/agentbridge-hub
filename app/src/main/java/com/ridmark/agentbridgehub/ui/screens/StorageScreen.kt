package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.core.AutoResponder
import com.ridmark.agentbridgehub.core.HubStorage
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.AttachedFile
import com.ridmark.agentbridgehub.core.FileVault
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.launch
import java.io.File

/** The three housekeeping actions, so one confirmation dialog can serve all of them. */
private enum class StorageAction(
    val title: String,
    val question: String,
    val detail: String,
    val confirm: String
) {
    MESSAGES(
        "Очистить историю сообщений",
        "Очистить историю сообщений?",
        "Будут удалены все сообщения всех агентов и комнат. Агенты, их ключи и настройки останутся.",
        "Очистить"
    ),
    TASKS(
        "Очистить задачи и журнал",
        "Очистить задачи и журнал ключей?",
        "Будут удалены внутренние записи по агентам (они не показываются в интерфейсе) и журнал " +
            "ключей. Переписка и агенты останутся.",
        "Очистить"
    ),
    WIPE(
        "Сбросить всё",
        "Сбросить всё?",
        "Приложение вернётся к состоянию свежей установки: будут удалены агенты, их ключи, " +
            "переписка, задачи, журнал, группы и тетради, а также настройки провайдеров и " +
            "авто-ответа. Отменить это нельзя.",
        "Сбросить"
    )
}

/**
 * 「Настройки → Хранилище и очистка」 — what the app keeps on the device and the three actions
 * that remove it.
 *
 * The app has no separate cache to clear: messages, tasks, the key journal and the notebooks are
 * data, and the provider settings live in the encrypted preferences store. The screen therefore
 * says so honestly and offers the actions that actually exist, each reporting the real number of
 * removed rows.
 */
@Composable
fun StorageScreen(
    database: AppDatabase,
    onBack: () -> Unit,
    /** Called after a full reset, so the host can drop any stale UI state. */
    onWiped: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var messages by remember { mutableStateOf(0) }
    var tasks by remember { mutableStateOf(0) }
    var events by remember { mutableStateOf(0) }
    var agents by remember { mutableStateOf(0) }
    var groups by remember { mutableStateOf(0) }
    var tokens by remember { mutableStateOf(0) }
    var sizeBytes by remember { mutableStateOf(0L) }
    var files by remember { mutableStateOf<List<AttachedFile>>(emptyList()) }
    var notice by remember { mutableStateOf<String?>(null) }
    // §10 OCR: text recognised on an image, opened from the «Текст» button of a file row.
    var ocrText by remember { mutableStateOf<String?>(null) }
    var ocrEmptyName by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<StorageAction?>(null) }
    var busy by remember { mutableStateOf(false) }

    suspend fun snapshot() {
        messages = runCatching { database.messageDao().count() }.getOrDefault(0)
        tasks = runCatching { database.taskDao().count() }.getOrDefault(0)
        events = runCatching { database.keyEventDao().count() }.getOrDefault(0)
        agents = runCatching { database.agentKeyDao().count() }.getOrDefault(0)
        groups = runCatching { database.agentGroupDao().all().size }.getOrDefault(0)
        tokens = runCatching { database.messageDao().tokensTotal() }.getOrDefault(0)
        files = runCatching { FileVault.list(database, 50) }.getOrDefault(emptyList())
        sizeBytes = databaseSizeBytes(context)
    }

    // SAF needs no storage permission: the user picks the file and the app reads exactly that
    // one document. The bytes go into FileVault, so an agent can fetch them over the API.
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = runCatching {
                val name = queryDisplayName(context, uri)
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("файл не читается")
                if (bytes.size.toLong() > FileVault.MAX_BYTES) {
                    error("файл больше ${FileVault.MAX_BYTES / (1024 * 1024)} МБ")
                }
                FileVault.save(database, name, null, bytes) ?: error("не удалось сохранить файл")
            }
            noticeIsError = result.isFailure
            notice = result.fold(
                onSuccess = { saved -> "Файл «${saved.filename}» добавлен (${formatBytes(saved.size)})." },
                onFailure = { "Не удалось добавить файл: ${it.message ?: "ошибка"}" }
            )
            runCatching { snapshot() }
            busy = false
        }
    }

    LaunchedEffect(Unit) { snapshot() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = "Хранилище и очистка",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Что приложение хранит на телефоне и как это убрать.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Занято сейчас",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(6.dp)
                KeyValueRow("Агентов", agents.toString())
                KeyValueRow("Сообщений", messages.toString())
                KeyValueRow("Токенов в ответах", if (tokens > 0) tokens.toString() else "не измерено")
                KeyValueRow("Записей журнала ключей", events.toString())
                KeyValueRow("Групп", groups.toString())
                KeyValueRow(
                    "Файлов",
                    if (files.isEmpty()) "0" else "${files.size} · ${formatBytes(files.sumOf { it.size })}"
                )
                KeyValueRow("Внутренних задач", tasks.toString())
                KeyValueRow("Размер базы", formatBytes(sizeBytes))
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Память чата",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                Text(
                    text = "Вся переписка хранится на телефоне ($messages сообщений, " +
                        "${formatBytes(sizeBytes)}), но модели отправляются только последние " +
                        "${AutoResponder.HISTORY_LIMIT} сообщений. Поэтому длинная история не " +
                        "делает ответ дороже и не «переполняет» память — она просто занимает " +
                        "место. Размер базы — единственный реальный предел.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Файлы хаба",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                Text(
                    text = "Общее хранилище приложения: один файл видят и приложение, и агенты " +
                        "(GET /files, GET /files/{id}, POST /files?name=…, DELETE /files/{id} — " +
                        "все с тем же hubKey, что и /debug/logs). Файл до " +
                        "8 МБ; изображения отдаются base64, текст — как есть. " +
                        "Кнопка «Текст» у картинки показывает распознанный на устройстве текст " +
                        "(GET /files/{id}?text=true — тот же результат для агента).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (files.isEmpty()) {
                    VSpace(6.dp)
                    Text(
                        text = "Пока пусто.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    VSpace(6.dp)
                    files.take(20).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${row.filename} · ${formatBytes(row.size)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (row.isImage) {
                                HubTextButton(
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            val text = runCatching {
                                                FileVault.textOf(database, row)
                                            }.getOrNull()
                                            ocrText = text?.takeIf { it.isNotBlank() }?.let {
                                                "${row.filename}\n\n${it}"
                                            }
                                            ocrEmptyName = if (text.isNullOrBlank()) row.filename else null
                                            runCatching { snapshot() }
                                            busy = false
                                        }
                                    },
                                    enabled = !busy
                                ) { Text("Текст") }
                            }
                            HubTextButton(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val removed = runCatching { FileVault.delete(database, row.id) }
                                        noticeIsError = removed.isFailure || removed.getOrDefault(false).not()
                                        notice = if (removed.getOrDefault(false)) {
                                            "Файл «${row.filename}» удалён."
                                        } else {
                                            "Не удалось удалить файл «${row.filename}»."
                                        }
                                        runCatching { snapshot() }
                                        busy = false
                                    }
                                },
                                enabled = !busy
                            ) { Text("Удалить") }
                        }
                    }
                }
                VSpace(6.dp)
                HubOutlinedButton(
                    onClick = { pickFile.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Добавить файл") }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Отдельного кеша нет",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                Text(
                    text = "Приложение не держит кеш, который можно было бы очистить: переписка, " +
                        "журнал и настройки — это данные, а не кеш. Поэтому ниже — только те " +
                        "действия, которые действительно что-то удаляют.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            HubOutlinedButton(
                onClick = { pending = StorageAction.MESSAGES },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Очистить историю сообщений") }
        }
        item {
            HubOutlinedButton(
                onClick = { pending = StorageAction.TASKS },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Очистить задачи и журнал") }
        }
        item {
            HubOutlinedButton(
                onClick = { pending = StorageAction.WIPE },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сбросить всё (как очистка данных приложения)") }
        }

        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noticeIsError) HubColors.Error else HubColors.Success
                )
            }
        }
    }

    (ocrText ?: ocrEmptyName)?.let { body ->
        // Text recognised on an image, or an honest «ничего не найдено» — never a silent no-op.
        AlertDialog(
            onDismissRequest = { ocrText = null; ocrEmptyName = null },
            title = { Text("Распознанный текст") },
            text = {
                Text(
                    text = ocrText ?: "OCR не нашёл текста в файле «${ocrEmptyName ?: ""}».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                HubTextButton(onClick = { ocrText = null; ocrEmptyName = null }) { Text("Закрыть") }
            }
        )
    }

    pending?.let { action ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(action.question) },
            text = {
                Text(
                    text = action.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                HubTextButton(
                    onClick = {
                        pending = null
                        busy = true
                        scope.launch {
                            val result = runCatching {
                                when (action) {
                                    StorageAction.MESSAGES -> HubStorage.clearMessages(database)
                                    StorageAction.TASKS -> HubStorage.clearTasksAndJournal(database)
                                    StorageAction.WIPE -> HubStorage.wipeEverything(database)
                                }
                            }
                            noticeIsError = result.isFailure
                            notice = result.fold(
                                onSuccess = { removed ->
                                    if (action == StorageAction.WIPE) {
                                        onWiped()
                                        "Готово: удалено $removed записей, настройки сброшены."
                                    } else {
                                        "Готово: удалено $removed записей."
                                    }
                                },
                                onFailure = { "Не удалось выполнить: ${it.message ?: "ошибка"}" }
                            )
                            runCatching { snapshot() }
                            busy = false
                        }
                    }
                ) { Text(action.confirm) }
            },
            dismissButton = {
                HubTextButton(onClick = { pending = null }) { Text("Отмена") }
            }
        )
    }
}

/** Size of the Room file plus its write-ahead log and shared-memory file. */
private fun databaseSizeBytes(context: android.content.Context): Long {
    val base = context.getDatabasePath("agentbridge_hub.db")
    return listOf(base, File(base.path + "-wal"), File(base.path + "-shm"))
        .filter { it.exists() }
        .sumOf { it.length() }
}

/** Human-readable byte count; the values here are small, so two units are enough. */
private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> String.format("%.1f КБ", bytes / 1024.0)
    else -> String.format("%.1f МБ", bytes / (1024.0 * 1024.0))
}


/** Display name of a SAF document, falling back to the last path segment. */
private fun queryDisplayName(context: android.content.Context, uri: android.net.Uri): String {
    val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
    return runCatching {
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "file.bin"
}
