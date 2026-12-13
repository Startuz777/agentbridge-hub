package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.core.tools.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Рабочее пространство хаба (Ф3): папки и файлы, которые агент видит через `fs.*`.
 *
 * Экран показывает ровно то, что лежит в `filesDir/workspace` — тот же корень и та же защита
 * путей, что у инструментов ([Workspace.resolve]), поэтому «агент не видит файл» перестаёт быть
 * загадкой: человек смотрит туда же. Человек здесь создаёт, редактирует и удаляет файлы теми же
 * функциями [Workspace], что и агент, поэтому UI и инструменты не расходятся в поведении.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(onBack: () -> Unit) {
    // Системный жест «назад» обязан возвращать в настройки, а не закрывать приложение.
    BackHandler { onBack() }
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var opened by remember { mutableStateOf<File?>(null) }
    var openedText by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var newFile by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<Entry?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reload(target: String = path) {
        val listed = withContext(Dispatchers.IO) { readDir(target) }
        entries = listed.entries
        status = listed.error
    }

    // Files written by the agent's fs.* tools land from the service thread; the workspace bumps
    // Workspace.revision on every mutation, so the open screen follows along instead of going stale.
    val revision by Workspace.revision.collectAsState()
    LaunchedEffect(revision) { refresh = refresh + 1 }

    LaunchedEffect(Unit) { reload("") }

    /** Runs a workspace mutation off the UI thread and reports what actually happened. */
    fun mutate(block: () -> com.ridmark.agentbridgehub.core.tools.ToolOutcome) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { block() }
            status = if (result.ok) result.summary else "ошибка: ${result.error ?: result.summary}"
            refresh++
        }
    }

    Scaffold(topBar = {
        TopAppBar(
                title = { Text("Рабочее пространство") },
                navigationIcon = {
                    // Кнопка «назад» видна всегда, а не только в конце прокрутки.
                    IconButton(onClick = onBack) {
                        Text("‹", style = MaterialTheme.typography.titleLarge)
                    }
                }
            )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp).imePadding()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "/${path}",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                )
                HubTextButton(onClick = {
                    opened = null
                    editing = false
                    val parent = path.substringBeforeLast('/', "")
                    path = parent
                }) { Text("Вверх") }
                HubTextButton(onClick = { refresh++ }) { Text("Обновить") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                HubTextButton(onClick = { opened = null; path = "" }) { Text("В корень") }
                HubTextButton(onClick = {
                    draftName = ""
                    newFile = true
                }) { Text("＋ Файл") }
                HubTextButton(onClick = {
                    draftName = ""
                    newFolder = true
                }) { Text("＋ Папка") }
            }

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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                    )
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(entries, key = { it.name }) { entry ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f).clickable {
                                        if (entry.isDir) {
                                            path = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                                        } else {
                                            editing = false
                                            opened = entry.file
                                        }
                                    }
                                ) {
                                    Text(if (entry.isDir) "📁" else "📄")
                                    Text(entry.name, style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f))
                                    Text(entry.size, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                // Deleting is a human action here and a HIGH-risk tool for an
                                // agent: both ask first, so a stray tap cannot wipe a project.
                                HubTextButton(onClick = { pendingDelete = entry }) { Text("🗑") }
                            }
                        }
                    }
                }
            } else {
                val file = opened!!
                Text(file.name, style = MaterialTheme.typography.titleSmall)
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                if (editing) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        label = { Text("содержимое файла") }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HubTextButton(onClick = {
                            editing = false
                            draft = openedText
                        }) { Text("Отмена") }
                        HubTextButton(onClick = {
                            val rel = relativeOf(file)
                            val content = draft
                            mutate { Workspace.write(rel, content) }
                            editing = false
                        }) { Text("Сохранить") }
                    }
                } else {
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
                    Row {
                        HubTextButton(onClick = { opened = null }) { Text("Закрыть") }
                        HubTextButton(onClick = {
                            draft = openedText
                            editing = true
                        }) { Text("Изменить") }
                    }
                }
            }
            if (status != null && opened != null) {
                Text(status!!, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (newFile || newFolder) {
        val folder = newFolder
        AlertDialog(
            onDismissRequest = { newFile = false; newFolder = false },
            title = { Text(if (folder) "Новая папка" else "Новый файл") },
            text = {
                Column {
                    Text("в /$path")
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        label = { Text("имя") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                HubTextButton(onClick = {
                    val name = draftName.trim()
                    val rel = if (path.isEmpty()) name else "$path/$name"
                    val isFolder = folder
                    newFile = false
                    newFolder = false
                    if (name.isNotEmpty()) {
                        mutate { if (isFolder) Workspace.mkdir(rel) else Workspace.write(rel, "") }
                    }
                }) { Text("Создать") }
            },
            dismissButton = {
                HubTextButton(onClick = { newFile = false; newFolder = false }) { Text("Отмена") }
            }
        )
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        val rel = if (path.isEmpty()) toDelete.name else "$path/${toDelete.name}"
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить ${if (toDelete.isDir) "папку" else "файл"}?") },
            text = {
                Text("$rel будет удалён без корзины. Это действие увидит и агент.")
            },
            confirmButton = {
                HubTextButton(onClick = {
                    pendingDelete = null
                    mutate { Workspace.delete(rel) }
                }) { Text("Удалить") }
            },
            dismissButton = {
                HubTextButton(onClick = { pendingDelete = null }) { Text("Отмена") }
            }
        )
    }

    // Folder navigation and file opening are driven by state, so one effect handles both.
    LaunchedEffect(path, refresh) {
        if (opened == null) reload(path)
    }
    LaunchedEffect(opened, refresh) {
        val file = opened ?: return@LaunchedEffect
        val read = withContext(Dispatchers.IO) {
            runCatching { Workspace.read(relativeOf(file)) }.getOrNull()
        }
        openedText = when {
            read == null -> "не удалось прочитать файл"
            read.ok -> read.detail
            else -> read.error ?: read.summary
        }
        if (!editing) draft = openedText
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
