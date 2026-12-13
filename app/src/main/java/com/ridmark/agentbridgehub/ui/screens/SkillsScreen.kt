package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.core.skills.SkillStore
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.SkillsPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * «Навыки» — постоянные инструкции агента.
 *
 * Инструменты дают агенту руки, а навык — это текст, который он получает в системном
 * сообщении: как оформлять отчёт, чего не делать, куда писать файлы. Навык — папка
 * filesDir/skills/<id>/SKILL.md, подключение к агенту хранится в [SkillsPrefs].
 */
@Composable
fun SkillsScreen(onBack: () -> Unit) {
    val app = remember { AgentBridgeHubApplication.getInstance() }
    val scope = rememberCoroutineScope()
    var skills by remember { mutableStateOf(emptyList<SkillRow>()) }
    var agents by remember { mutableStateOf(emptyList<AgentKey>()) }
    var attached by remember { mutableStateOf(mapOf<String, List<String>>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<SkillRow?>(null) }
    var creating by remember { mutableStateOf(false) }
    var attachFor by remember { mutableStateOf<SkillRow?>(null) }

    fun reload() {
        scope.launch {
            val rows = withContext(Dispatchers.IO) {
                SkillStore.list().map { SkillRow(it.id, it.title, it.bytes) }
            }
            val list = app?.database()?.agentKeyDao()?.getAllAgentsFlow()?.first().orEmpty()
            skills = rows
            agents = list
            attached = SkillsPrefs.all()
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text("Навыки", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            HubTextButton(onClick = { creating = true }) { Text("＋ Навык") }
        }
        Text(
            "Навык — папка filesDir/skills/<id>/SKILL.md. Его текст уходит в системное сообщение " +
                "агента, если навык к нему подключён.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        message?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (skills.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Навыков нет. Создайте первый — например «отчёт в markdown, сначала вывод».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(skills, key = { it.id }) { skill ->
                val forAgents = attached.filterValues { it.contains(skill.id) }.keys
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(skill.title.ifBlank { skill.id }, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${skill.id} · ${skill.bytes} байт",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            if (forAgents.isEmpty()) "не подключён ни к одному агенту"
                            else "подключён: " + forAgents.joinToString(", "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            HubTextButton(onClick = { editor = skill }) { Text("Текст") }
                            HubTextButton(onClick = { attachFor = skill }) { Text("Подключить") }
                        }
                    }
                }
            }
        }
    }

    if (creating || editor != null) {
        val target = editor
        SkillEditDialog(
            initialId = target?.id ?: "",
            isNew = target == null,
            onDismiss = { creating = false; editor = null },
            onSave = { id, body ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (target == null) SkillStore.write(id, body)
                        else SkillStore.write(target.id, body)
                    }
                    message = if (result.ok) "Сохранено: $id" else "Ошибка: ${result.error}"
                    creating = false
                    editor = null
                    reload()
                }
            }
        )
    }

    attachFor?.let { skill ->
        AttachDialog(
            skill = skill,
            agents = agents,
            attachedTo = attached.filterValues { it.contains(skill.id) }.keys,
            onDismiss = { attachFor = null },
            onToggle = { agentId, on ->
                if (on) SkillsPrefs.attach(agentId, skill.id) else SkillsPrefs.detach(agentId, skill.id)
                attached = SkillsPrefs.all()
            }
        )
    }
}

private data class SkillRow(val id: String, val title: String, val bytes: Long)

@Composable
private fun SkillEditDialog(
    initialId: String,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var id by remember { mutableStateOf(initialId) }
    var body by remember {
        mutableStateOf(
            if (isNew) "# Навык\n\nЧто должен делать агент и как оформлять ответ.\n" else SkillStore.rawBody(initialId).orEmpty()
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Новый навык" else "Навык $initialId") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isNew) {
                    OutlinedTextField(
                        value = id,
                        onValueChange = { id = it },
                        label = { Text("id (латиница, без пробелов)") },
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("SKILL.md") },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 8
                )
            }
        },
        confirmButton = {
            HubTextButton(onClick = {
                if (id.isNotBlank() && body.isNotBlank()) onSave(id.trim(), body)
            }) { Text("Сохранить") }
        },
        dismissButton = { HubTextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

@Composable
private fun AttachDialog(
    skill: SkillRow,
    agents: List<AgentKey>,
    attachedTo: Collection<String>,
    onDismiss: () -> Unit,
    onToggle: (String, Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Подключить «${skill.title.ifBlank { skill.id }}»") },
        text = {
            if (agents.isEmpty()) {
                Text("Агентов нет — создайте агента на вкладке «Агенты».")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    agents.forEach { agent ->
                        val on = attachedTo.contains(agent.agentId)
                        Row(
                            Modifier.fillMaxWidth().clickable { onToggle(agent.agentId, !on) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (on) "☑" else "☐", modifier = Modifier.padding(end = 8.dp))
                            Text(agent.displayName.ifBlank { agent.agentId }, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { HubTextButton(onClick = onDismiss) { Text("Готово") } }
    )
}
