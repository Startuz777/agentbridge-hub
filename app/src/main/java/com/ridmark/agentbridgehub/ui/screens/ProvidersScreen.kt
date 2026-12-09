package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.AutoResponder
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.MenuRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.launch

/**
 * «Провайдеры моделей» — the list of configured providers, one screen, no scrolling through
 * unrelated settings.
 *
 * [localOnly] is the «Модель из другого приложения» entry of the settings menu: the same list,
 * narrowed to models served by another app on this phone, with the wording that belongs to that
 * case. Both entries are backed by one storage, so a provider cannot exist in two places.
 */
@Composable
fun ProvidersScreen(
    localOnly: Boolean,
    onBack: () -> Unit,
    onOpenProvider: (String) -> Unit
) {
    var addOpen by remember { mutableStateOf(false) }
    val all = LlmStore.providers()
    val list = if (localOnly) all.filter { it.isLocal } else all
    val activeId = LlmStore.activeProvider()?.id

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { BackRow(onBack) }

        item {
            Column {
                Text(
                    text = if (localOnly) "Модель из другого приложения" else "Провайдеры моделей",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (localOnly) {
                        "Модель запущена в другом приложении на этом же телефоне (Ollama, LM Studio, " +
                            "любой OpenAI-совместимый сервер). Ключ обычно не нужен, адрес — " +
                            "127.0.0.1 с портом этого приложения."
                    } else {
                        "Облачные сервисы и свои адреса. Приложение обращается к ним напрямую, " +
                            "ключ хранится зашифрованно и наружу не отдаётся."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (list.isEmpty()) {
            item {
                InfoCard {
                    EmptyRow(
                        if (localOnly) {
                            "Локальных моделей нет. Нажмите «＋ Добавить» — приложение подставит " +
                                "адрес и подскажет, что проверить."
                        } else {
                            "Провайдеров нет. Нажмите «＋ Добавить» и выберите сервис."
                        }
                    )
                }
            }
        } else {
            items(list, key = { it.id }) { provider ->
                MenuRow(
                    title = provider.title.ifBlank { provider.preset.title },
                    subtitle = providerSubtitle(provider),
                    trailing = if (provider.id == activeId) "активный" else "›",
                    onClick = { onOpenProvider(provider.id) }
                )
            }
        }

        item {
            OutlinedButton(
                onClick = { addOpen = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("＋ Добавить") }
        }
    }

    if (addOpen) {
        AddProviderDialog(
            localOnly = localOnly,
            onDismiss = { addOpen = false },
            onPick = { preset ->
                addOpen = false
                onOpenProvider(LlmStore.addProvider(preset).id)
            }
        )
    }
}

/** One line under a provider name: preset, model and whether a key is stored. */
private fun providerSubtitle(provider: LlmStore.Provider): String {
    val keyState = when {
        provider.isLocal -> "локальная"
        provider.apiKey.isBlank() -> "ключ не задан"
        else -> "ключ " + LlmStore.masked(provider.apiKey)
    }
    val model = LlmStore.effectiveModel(provider).ifBlank { "модель не задана" }
    val preset = provider.preset.title.takeIf { it != provider.title }.orEmpty()
    return listOf(preset, model, keyState).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Chooses the kind of provider to add; the chosen preset pre-fills the new provider's screen. */
@Composable
private fun AddProviderDialog(
    localOnly: Boolean,
    onDismiss: () -> Unit,
    onPick: (LlmStore.Preset) -> Unit
) {
    val presets = if (localOnly) {
        // A local list still offers «Свой адрес»: that is where a self-hosted server on another
        // port or a LAN address is typed in by hand.
        LlmStore.Preset.entries.filter {
            it.kind == LlmStore.Kind.LOCAL || it == LlmStore.Preset.CUSTOM
        }
    } else {
        LlmStore.Preset.entries.filter { it.kind == LlmStore.Kind.CLOUD }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (localOnly) "Модель на этом телефоне" else "Новый провайдер") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { preset ->
                    MenuRow(
                        title = preset.title,
                        subtitle = preset.hint,
                        onClick = { onPick(preset) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/**
 * One provider: its name, address, model and key, with «Сохранить», «Проверить»,
 * «Сделать активным» and «Удалить».
 *
 * The key field is write-only — the stored key is only ever shown as a mask, and leaving the field
 * empty on save keeps the current key instead of wiping it.
 */
@Composable
fun ProviderScreen(providerId: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stored = remember(providerId) { LlmStore.provider(providerId) }

    if (stored == null) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            BackRow(onBack)
            VSpace(8.dp)
            EmptyRow("Провайдер не найден — возможно, он уже удалён.")
        }
        return
    }

    var draft by remember(providerId) { mutableStateOf(stored) }
    var keyInput by remember(providerId) { mutableStateOf("") }
    var notice by remember(providerId) { mutableStateOf<String?>(null) }
    var testResult by remember(providerId) { mutableStateOf<String?>(null) }
    var testing by remember(providerId) { mutableStateOf(false) }
    var confirmDelete by remember(providerId) { mutableStateOf(false) }
    var pickerOpen by remember(providerId) { mutableStateOf(false) }

    val isActive = LlmStore.activeProvider()?.id == draft.id
    // What «Проверить» and the model picker use: the typed key if there is one, else the stored one.
    val effectiveKey = keyInput.ifBlank { draft.apiKey }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { BackRow(onBack) }

        item {
            Column {
                Text(
                    text = draft.title.ifBlank { draft.preset.title },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isActive) "Активный провайдер — его использует авто-ответ."
                    else "Не активен: авто-ответ использует другого провайдера.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) HubColors.Success else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Название",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { draft = draft.copy(title = it) },
                    label = { Text("Как показывать в списке") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Тип",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(6.dp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LlmStore.Preset.entries.forEach { preset ->
                        FilterChip(
                            selected = draft.preset == preset,
                            onClick = {
                                // Tapping a type fills the address and the model with its defaults —
                                // that is what choosing a service means; anything typed by hand
                                // afterwards stays.
                                draft = draft.copy(
                                    preset = preset,
                                    baseUrl = preset.baseUrl,
                                    model = preset.defaultModel
                                )
                            },
                            label = {
                                Text(
                                    text = preset.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
                VSpace(4.dp)
                Text(
                    text = draft.preset.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Адрес и модель",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(6.dp)
                OutlinedTextField(
                    value = draft.baseUrl,
                    onValueChange = { draft = draft.copy(baseUrl = it) },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(6.dp)
                OutlinedTextField(
                    value = draft.model,
                    onValueChange = { draft = draft.copy(model = it) },
                    label = { Text("Модель") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(6.dp)
                OutlinedButton(
                    onClick = { pickerOpen = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Выбрать модель из списка провайдера") }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "API-ключ",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                Text(
                    text = if (draft.apiKey.isNotBlank()) {
                        "Сохранён: ${LlmStore.masked(draft.apiKey)}. Пустое поле при сохранении " +
                            "оставляет текущий ключ."
                    } else if (draft.isLocal) {
                        "Для модели на этом телефоне ключ обычно не нужен."
                    } else {
                        "Ключ ещё не задан."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text("Новый ключ (вставляется один раз)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(4.dp)
                Text(
                    text = "Ключ хранится зашифрованно (Android Keystore) и наружу не отдаётся.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val updated = draft.copy(apiKey = effectiveKey)
                        LlmStore.saveProvider(updated)
                        draft = updated
                        keyInput = ""
                        notice = buildString {
                            append("Сохранено: ")
                            append(if (updated.apiKey.isNotBlank()) "ключ есть" else "ключа нет")
                            append(" · модель ")
                            append(LlmStore.effectiveModel(updated).ifBlank { "—" })
                            if (!LlmStore.isComplete(updated)) {
                                append(" · не хватает: ")
                                append(LlmStore.missingReason())
                            }
                        }
                    }
                ) { Text("Сохранить") }

                OutlinedButton(
                    onClick = {
                        testing = true
                        testResult = null
                        scope.launch {
                            testResult = try {
                                "Провайдер ответил: " +
                                    AutoResponder.testConnection(
                                        LlmStore.effectiveBaseUrl(draft),
                                        LlmStore.effectiveModel(draft),
                                        effectiveKey
                                    )
                            } catch (t: Throwable) {
                                "Ошибка: " + (t.message ?: t.javaClass.simpleName)
                            }
                            testing = false
                        }
                    },
                    enabled = !testing
                ) { Text(if (testing) "Проверяю…" else "Проверить") }
            }
        }

        item {
            OutlinedButton(
                onClick = {
                    LlmStore.saveProvider(draft.copy(apiKey = effectiveKey))
                    LlmStore.setActive(draft.id)
                    keyInput = ""
                    notice = "Провайдер «${draft.title.ifBlank { draft.preset.title }}» выбран активным."
                },
                enabled = !isActive,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (isActive) "Это активный провайдер" else "Сделать активным") }
        }

        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        testResult?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (line.startsWith("Ошибка")) HubColors.Error else HubColors.Success
                )
            }
        }

        item {
            OutlinedButton(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Удалить провайдера") }
        }
    }

    if (pickerOpen) {
        ModelPickerDialog(
            baseUrl = LlmStore.effectiveBaseUrl(draft),
            apiKey = effectiveKey,
            onPick = { picked ->
                draft = draft.copy(model = picked)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить провайдера?") },
            text = {
                Text(
                    text = "«${draft.title.ifBlank { draft.preset.title }}» будет удалён вместе с " +
                        "сохранённым ключом. Действие необратимо.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        LlmStore.removeProvider(draft.id)
                        onBack()
                    }
                ) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Отмена") }
            }
        )
    }
}

/**
 * Model list of one provider, with a filter and a "free only" shortcut.
 *
 * Uses the address and key of the provider being edited, so it works before anything is saved.
 */
@Composable
private fun ModelPickerDialog(
    baseUrl: String,
    apiKey: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var freeOnly by remember { mutableStateOf(true) }

    fun load() {
        loading = true
        error = null
        scope.launch {
            try {
                models = AutoResponder.listModels(baseUrl, apiKey)
                if (models.isEmpty()) error = "провайдер вернул пустой список"
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(baseUrl, apiKey) { load() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Выбор модели") },
        text = {
            Column {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Фильтр по названию") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(4.dp)
                FilterChip(
                    selected = freeOnly,
                    onClick = { freeOnly = !freeOnly },
                    label = { Text("только бесплатные (:free)") }
                )
                VSpace(6.dp)
                when {
                    loading -> Text(
                        text = "Загружаю список моделей…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    error != null -> Text(
                        text = "Не удалось получить список: $error",
                        style = MaterialTheme.typography.bodySmall,
                        color = HubColors.Error
                    )
                    else -> {
                        val filtered = models.filter { id ->
                            (!freeOnly || id.endsWith(":free")) &&
                                (filter.isBlank() || id.contains(filter, ignoreCase = true))
                        }
                        Text(
                            text = "Найдено: ${filtered.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                            items(filtered, key = { it }) { id ->
                                TextButton(onClick = { onPick(id) }) {
                                    Text(
                                        text = id,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
        dismissButton = {
            TextButton(onClick = { load() }, enabled = !loading) { Text("Обновить") }
        }
    )
}
