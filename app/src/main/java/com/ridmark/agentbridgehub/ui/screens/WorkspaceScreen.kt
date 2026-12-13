package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.tools.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Рабочее пространство хаба (Ф3): папки и файлы, которые агент видит через `fs.*`.
 *
 * Экран показывает ровно то, что лежит в `filesDir/workspace` — тот же корень и та же защита
 * путей, что у инструментов ([Workspace.resolve]), поэтому «агент не видит файл» перестаёт быть
 * загадкой: человек смотрит туда же. Редактирование здесь ручное; запись агента видна после
 * «Обновить».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(onBack: () -> Unit) {
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var opened by remember { mutableStateOf<File?>(null) }
    var openedText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }

    suspend fun reload(target: String = path) {
        val listed = withContext(Dispatchers.IO) { readDir(target) }
        entries = listed.entries
        status = listed.error
    }

    LaunchedEffect(Unit) { reload("") }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Рабочее пространство") })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "/${path}",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                )
                TextButton(onClick = {
                    opened = null
                    val parent = path.substringBeforeLast('/', "")
                    path = parent
                    // `reload` is suspend; a plain click cannot call it, so the effect below re-runs.
                }) { Text("Вверх") }
                TextButton(onClick = { refresh++ }) { Text("Обновить") }
            }
            TextButton(onClick = {
                opened = null
                path = ""
            }) { Text("В корень") }

            if (opened == null) {
                if (status != null) {
                    Text(status!!, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // An empty folder otherwise renders as nothing at all, which reads like a broken
                // screen: say it is empty and how the agent fills it.
                if (entries.isEmpty() && status == null) {
                    Text(
                        "Папка пуста. Сюда пишет агент через fs.write — файлы видны и ему, и вам.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(entries) { entry ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (entry.isDir) {
                                    path = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                                } else {
                                    opened = entry.file
                                }
                            }
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(if (entry.isDir) "📁" else "📄")
                                    Text(entry.name, style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f))
                                    Text(entry.size, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            } else {
                val file = opened!!
                Text(file.name, style = MaterialTheme.typography.titleSmall)
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                LazyColumn(Modifier.weight(1f)) {
                    item {
                        Text(
                            openedText,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(8.dp)
                        )
                    }
                }
                TextButton(onClick = { opened = null }) { Text("Закрыть") }
            }
        }
    }

    // Folder navigation and file opening are driven by state, so one effect handles both.
    LaunchedEffect(path, refresh) {
        if (opened == null) reload(path)
    }
    LaunchedEffect(opened) {
        val file = opened ?: return@LaunchedEffect
        val read = withContext(Dispatchers.IO) {
            runCatching { Workspace.read(relativeOf(file)) }.getOrNull()
        }
        openedText = when {
            read == null -> "не удалось прочитать файл"
            read.ok -> read.detail
            else -> read.error ?: read.summary
        }
        status = if (read?.ok == true) read.summary else null
    }
}

private data class Entry(val name: String, val isDir: Boolean, val size: String, val file: File)

private data class DirListing(val entries: List<Entry>, val error: String?)

/** Lists one folder of the workspace; absolute paths are resolved through [Workspace.resolve]. */
private fun readDir(relative: String): DirListing {
    val dir = Workspace.resolve(relative)
        ?: return DirListing(emptyList(), "рабочая папка не инициализирована")
    if (!dir.isDirectory) return DirListing(emptyList(), "это не папка: $relative")
    val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })).orEmpty()
    return DirListing(
        children.map { child ->
            Entry(
                name = child.name,
                isDir = child.isDirectory,
                size = if (child.isDirectory) "папка" else human(child.length()),
                file = child
            )
        },
        null
    )
}

private fun relativeOf(file: File): String {
    val root = Workspace.rootDir() ?: return file.name
    return file.absolutePath.removePrefix(root.absolutePath).trimStart('/')
}

private fun human(bytes: Long): String = when {
    bytes < 1024 -> "$bytes б"
    bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
    else -> "${bytes / (1024 * 1024)} МБ"
}
