package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.MenuRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors

/**
 * «Группы моделей» — несколько аккаунтов, отвечающих как один.
 *
 * Список устроен как список провайдеров, но первой строкой идёт «Без группы»: с ней отвечает один
 * активный провайдер, ровно как до появления групп.
 */
@Composable
fun GroupsScreen(
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit
) {
    // LlmStore хранит состояние вне Compose, поэтому само по себе нажатие не вызывает
    // перерисовку. Счётчик revision заставляет перечитать данные сразу после действия.
    var revision by remember { mutableStateOf(0) }
    val groups = remember(revision) { LlmStore.groups() }
    val activeId = remember(revision) { LlmStore.activeGroupId() }
    val activeProvider = remember(revision) { LlmStore.activeProvider() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = "Группы моделей",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Группа — это несколько аккаунтов (ключей), которые отвечают вместо " +
                        "одного. Аккаунты могут быть от разных провайдеров, а порядок задаёт, кого " +
                        "спрашивать первым.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            MenuRow(
                title = "Без группы",
                subtitle = "отвечает один активный провайдер: " +
                    (activeProvider?.let { it.title.ifBlank { it.preset.title } } ?: "не выбран"),
                trailing = if (activeId == null) "выбрано" else "›",
                onClick = {
                    LlmStore.setActiveGroup(null)
                    revision++
                }
            )
        }
        if (groups.isEmpty()) {
            item { EmptyRow("Групп пока нет. Создайте группу и добавьте в неё аккаунты.") }
        } else {
            items(groups, key = { it.id }) { group ->
                MenuRow(
                    title = group.name.ifBlank { group.id },
                    subtitle = group.summary(),
                    trailing = if (group.id == activeId) "выбрано" else "›",
                    onClick = { onOpenGroup(group.id) }
                )
            }
        }
        item {
            HubOutlinedButton(
                onClick = { onOpenGroup(LlmStore.newGroup().id) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("＋ Создать группу") }
        }
    }
}

/**
 * Одна группа: название, стратегия выбора и список аккаунтов.
 *
 * Состав и порядок сохраняются сразу при каждом действии — это то, что пользователь настраивает
 * перетаскиванием/удалением, и потерять это из-за забытого «Сохранить» было бы обидно.
 */
@Composable
fun GroupScreen(groupId: String, onBack: () -> Unit) {
    var revision by remember(groupId) { mutableStateOf(0) }
    val stored = remember(groupId, revision) { LlmStore.group(groupId) }

    if (stored == null) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            BackRow(onBack)
            VSpace(8.dp)
            EmptyRow("Группа не найдена — возможно, она удалена.")
        }
        return
    }

    var draft by remember(groupId) { mutableStateOf(stored) }
    var addOpen by remember(groupId) { mutableStateOf(false) }
    var confirmDelete by remember(groupId) { mutableStateOf(false) }
    var notice by remember(groupId) { mutableStateOf<String?>(null) }
    val isActive = remember(draft, revision) { LlmStore.activeGroupId() == draft.id }

    fun persist(updated: LlmStore.ModelGroup) {
        draft = updated
        LlmStore.saveGroup(updated)
        revision++
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = draft.name.ifBlank { draft.id },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isActive) "Эта группа отвечает сейчас." else "Группа сохранена, но отвечает другая настройка.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) HubColors.Success else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            InfoCard {
                Text("Название", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { draft = draft.copy(name = it) },
                    label = { Text("Как называть группу") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        item {
            InfoCard {
                Text("Как выбирать аккаунт", style = MaterialTheme.typography.labelLarge)
                VSpace(4.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LlmStore.Strategy.entries.forEach { strategy ->
                        FilterChip(
                            selected = draft.strategy == strategy,
                            onClick = { persist(draft.copy(strategy = strategy)) },
                            label = { Text(strategy.title) }
                        )
                    }
                }
                VSpace(4.dp)
                Text(
                    text = draft.strategy.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            InfoCard {
                Text("Аккаунты группы", style = MaterialTheme.typography.labelLarge)
                VSpace(4.dp)
                if (draft.entryIds.isEmpty()) {
                    EmptyRow("В группе нет аккаунтов. Добавьте хотя бы один — иначе группа не отвечает.")
                } else {
                    draft.entryIds.forEach { id ->
                        val provider = LlmStore.provider(id)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = provider?.let { it.title.ifBlank { it.preset.title } } ?: id,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = provider?.let { LlmStore.effectiveModel(it) }
                                        ?.takeIf { it.isNotBlank() } ?: "провайдер удалён",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HubTextButton(
                                onClick = { persist(draft.copy(entryIds = draft.entryIds - id)) }
                            ) { Text("Убрать") }
                        }
                    }
                }
                VSpace(4.dp)
                HubOutlinedButton(
                    onClick = { addOpen = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("＋ Добавить аккаунт") }
            }
        }
        item {
            Button(
                onClick = {
                    persist(draft.copy(name = draft.name.trim().ifBlank { "Группа" }))
                    notice = "Сохранено: " + draft.copy(name = draft.name.trim()).summary()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сохранить") }
        }
        item {
            if (isActive) {
                Text(
                    text = "Группа отвечает сейчас.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HubColors.Success
                )
            } else {
                HubOutlinedButton(
                    onClick = {
                        LlmStore.saveGroup(draft)
                        LlmStore.setActiveGroup(draft.id)
                        notice = "Теперь отвечает группа «${draft.name.ifBlank { draft.id }}»."
                        revision++
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Сделать основной") }
            }
        }
        item {
            HubOutlinedButton(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Удалить группу") }
        }
        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = HubColors.Success
                )
            }
        }
    }

    if (addOpen) {
        AddAccountDialog(
            taken = draft.entryIds,
            onDismiss = { addOpen = false },
            onPick = { id ->
                addOpen = false
                if (!draft.entryIds.contains(id)) persist(draft.copy(entryIds = draft.entryIds + id))
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить группу?") },
            text = {
                Text(
                    text = "Группа «${draft.name.ifBlank { draft.id }}» будет удалена. Аккаунты " +
                        "(провайдеры) и их ключи останутся на месте.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                HubTextButton(
                    onClick = {
                        confirmDelete = false
                        LlmStore.removeGroup(draft.id)
                        onBack()
                    }
                ) { Text("Удалить") }
            },
            dismissButton = {
                HubTextButton(onClick = { confirmDelete = false }) { Text("Отмена") }
            }
        )
    }
}

/** Выбор аккаунта для группы: все провайдеры, которых в ней ещё нет. */
@Composable
private fun AddAccountDialog(
    taken: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val available = LlmStore.providers().filterNot { taken.contains(it.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить аккаунт") },
        text = {
            if (available.isEmpty()) {
                Text(
                    text = "Все настроенные провайдеры уже в группе. Новый аккаунт добавляется на " +
                        "экране «Провайдеры моделей».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(available, key = { it.id }) { provider ->
                        HubTextButton(
                            onClick = { onPick(provider.id) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = provider.title.ifBlank { provider.preset.title },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = LlmStore.effectiveModel(provider).ifBlank { "модель не задана" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { HubTextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
