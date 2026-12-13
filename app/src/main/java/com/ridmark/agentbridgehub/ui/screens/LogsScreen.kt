package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.core.HubLog

/**
 * Raw hub journal: what the server, the agents and the model responder actually did.
 * It exists so a failure can be read instead of guessed — the screen shows the same entries
 * that are persisted to hub.log, filters them by level, component and free text, and can export
 * them to a file that is reachable over USB/MTP (`Android/data/<pkg>/files/hub-logs.txt`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(onBack: () -> Unit) {
    var version by remember { mutableStateOf(0) }
    var level by remember { mutableStateOf<String?>(null) }
    var component by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    val context = LocalContext.current
    val components = remember(version) { HubLog.components() }
    val shown = remember(version, level, component, search) {
        HubLog.lines(400, level ?: "DEBUG", component, search)
    }
    var status by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    Scaffold(topBar = { TopAppBar(
                title = { Text("Логи хаба") },
                navigationIcon = {
                    // Кнопка «назад» видна всегда, а не только в конце прокрутки.
                    IconButton(onClick = onBack) {
                        Text("‹", style = MaterialTheme.typography.titleLarge)
                    }
                }
            ) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            ) {
                HubOutlinedButton(onClick = { version++; status = null }) { Text("Обновить") }
                HubOutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(shown.joinToString("\n")))
                    status = "Скопировано: ${shown.size}"
                }) { Text("Копировать") }
                HubOutlinedButton(onClick = {
                    val file = HubLog.export(context)
                    status = if (file == null) "Экспорт не удался" else "Файл: ${file.absolutePath}"
                }) { Text("Экспорт") }
                HubOutlinedButton(onClick = { HubLog.clear(); version++ }) { Text("Очистить") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(null, "INFO", "WARN", "ERROR").forEach { l ->
                    FilterChip(selected = level == l, onClick = { level = l }, label = { Text(l ?: "Все") })
                }
            }
            if (components.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    FilterChip(
                        selected = component == null,
                        onClick = { component = null },
                        label = { Text("Все компоненты") }
                    )
                    components.forEach { c ->
                        FilterChip(selected = component == c, onClick = { component = c }, label = { Text(c) })
                    }
                }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Поиск по журналу") }
            )
            Text(
                text = status ?: if (shown.isEmpty()) "Журнал пуст — событий ещё не было."
                else "Записей: ${shown.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2
            )
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(shown) { entry ->
                    Text(
                        text = entry,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (entry.contains(" ERROR ")) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
