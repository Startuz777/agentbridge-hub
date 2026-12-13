package com.ridmark.agentbridgehub.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.ridmark.agentbridgehub.core.Backup
import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.data.AppDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Резервная копия хаба (Ф5) — то же, что отдаёт `/api/v1/backup`, но без ключа и с телефона.
 *
 * Экспорт безопасен при работающей службе: база сначала сливает WAL, поэтому в архив попадает
 * один согласованный файл. Восстановление двухшаговое — архив распаковывается в `restore/`,
 * ставится флаг, и подмена базы делается только на старте приложения, до открытия Room.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(database: AppDatabase, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf<File?>(null) }
    var confirmImport by remember { mutableStateOf<File?>(null) }
    // Список читаем в состоянии и обновляем из LaunchedEffect(version): remember(version) на живом
    // устройстве не пересчитывал список после экспорта — новый архив появлялся только после
    // повторного входа на экран.
    var backups by remember { mutableStateOf(emptyList<File>()) }
    var pending by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        backups = listBackups(context)
        pending = Backup.hasPendingImport(context)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val staged = File(context.cacheDir, "imported-backup.zip")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            staged.outputStream().use { input.copyTo(it) }
                        } ?: error("не удалось открыть файл")
                        // stageImport уже возвращает Result — вторым runCatching его нельзя оборачивать,
                        // иначе в UI печатается «Success(...)» вместо текста.
                        Backup.stageImport(context, staged).getOrThrow()
                    }
                }
                busy = false
                status = result.fold({ it }, { "Архив не принят: ${it.message}" })
                pending = Backup.hasPendingImport(context)
                version++
            }
        }
    }

    if (confirmRestore != null || confirmImport != null) {
        val target = confirmRestore ?: confirmImport
        AlertDialog(
            onDismissRequest = { confirmRestore = null; confirmImport = null },
            title = { Text("Восстановить из этого архива?") },
            text = {
                Text(
                    "Текущие агенты, задачи, переписка и рабочие файлы будут заменены содержимым " +
                        "архива «${target?.name}». После этого приложение перезапустится. " +
                        "Сначала сделайте резервную копию текущего состояния, если оно нужно."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val file = target
                    confirmRestore = null
                    confirmImport = null
                    if (file != null) scope.launch {
                        busy = true
                        // stageImport возвращает Result<String>: разворачиваем в строку, чтобы UI её показал.
                        val result = withContext(Dispatchers.IO) {
                            runCatching { Backup.stageImport(context, file).getOrThrow() }
                        }
                        busy = false
                        status = result.fold({ it }, { "Не удалось: ${it.message}" })
                        pending = Backup.hasPendingImport(context)
                        version++
                    }
                }) { Text("Восстановить") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null; confirmImport = null }) { Text("Отмена") } }
        )
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Резервная копия") }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text("‹ Назад")
            }
            Text(
                "В архив попадает база (агенты, задачи, переписка, журнал), настройки, рабочее " +
                    "пространство, вложения и навыки. Копии хранятся в папке приложения, их можно " +
                    "отправить в мессенджер или на диск.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            status = null
                            val result = withContext(Dispatchers.IO) { Backup.export(context, database) }
                            busy = false
                            status = result.fold(
                                { "Копия создана: ${it.name} (${sizeText(it.length())})" },
                                { "Копия не создана: ${it.message}" }
                            )
                            // Живой тест показал: перезапуск LaunchedEffect(version) из корутины
                            // не приводил к перечитыванию папки. Список обновляем явно; если
                            // листинг всё ещё не видит только что созданный файл, показываем его
                            // из результата экспорта — это настоящий файл в filesDir/backups.
                            result.getOrNull()?.let { created ->
                                val (refreshed, seen, dirCount) = withContext(Dispatchers.IO) {
                                    val listed = reloadBackups(context, created.name)
                                    Triple(
                                        listed,
                                        listed.any { it.name == created.name },
                                        File(context.filesDir, "backups").listFiles()?.size ?: -1
                                    )
                                }
                                HubLog.info(
                                    "backup",
                                    "экспорт ${created.name}: файл на диске=${created.isFile} " +
                                        "(${created.length()} Б), записей в каталоге=$dirCount, " +
                                        "в списке виден=$seen"
                                )
                                backups = if (seen) refreshed else {
                                    HubLog.warn("backup", "новая копия не видна листингу — показываю из результата экспорта")
                                    (listOf(created) + refreshed).distinctBy { it.name }
                                        .sortedByDescending { it.lastModified() }
                                }
                            }
                            pending = Backup.hasPendingImport(context)
                            version++
                        }
                    }
                ) { Text("Создать копию") }
                OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("application/zip", "*/*")) }) {
                    Text("Восстановить из файла")
                }
            }
            if (pending) {
                Text(
                    "Есть принятый архив: он применится при следующем запуске приложения.",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp)
                )
                OutlinedButton(onClick = { restartApp(context) }, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Перезапустить сейчас")
                }
            }
            status?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
            }
            if (backups.isEmpty()) {
                Text(
                    "Копий пока нет.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 16.dp)
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(backups, key = { it.name }) { file ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Column(Modifier.padding(10.dp)) {
                                Text(file.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${formatDate(file.lastModified())} · ${sizeText(file.length())}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(top = 6.dp)
                                ) {
                                    TextButton(onClick = { shareFile(context, file) }) { Text("Поделиться") }
                                    TextButton(onClick = { confirmRestore = file }) { Text("Восстановить") }
                                    TextButton(onClick = { file.delete(); backups = listBackups(context) }) { Text("Удалить") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun listBackups(context: Context): List<File> =
    File(context.filesDir, "backups").listFiles()
        ?.filter { it.isFile && it.name.endsWith(".zip") }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()

/**
 * Перечитывает папку копий, а если передан [expected] — ждёт, пока этот файл станет виден
 * листингу (до ~1.2 с). Вызывать с IO-потока: внутри есть Thread.sleep.
 */
private fun reloadBackups(context: Context, expected: String? = null): List<File> {
    var list = listBackups(context)
    if (expected == null) return list
    var attempt = 0
    while (list.none { it.name == expected } && attempt < 12) {
        Thread.sleep(250)
        list = listBackups(context)
        attempt++
    }
    return list
}

private fun formatDate(millis: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(millis))

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f МБ", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.US, "%.0f КБ", bytes / 1024.0)
    else -> "$bytes Б"
}

private fun shareFile(context: Context, file: File) {
    runCatching {
        val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Отправить копию").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
    }
    Runtime.getRuntime().exit(0)
}
