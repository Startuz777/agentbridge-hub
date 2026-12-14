package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.ui.components.HubTextButton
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
 * «Провайдеры моделей» — the list of configured endpoints, one row each.
 *
 * This is the only place a provider is created: the layout follows the model manager the user
 * already knows (a list, then one screen per entry), and the rows show what matters at a glance —
 * which model answers, whether a key is stored, and which entry is active.
 */
@Composable
fun ProvidersScreen(
    onBack: () -> Unit,
    onOpenProvider: (String) -> Unit
) {
    var addOpen by remember { mutableStateOf(false) }
    val providers = LlmStore.providers()
    val activeId = LlmStore.activeProvider()?.id
    // Счётчики вызовов по каждому ключу (providerId → запросы/токены/ошибки). Поток из базы,
    // чтобы цифры менялись сами, без перезахода в экран.
    val usageFlow = remember {
        com.ridmark.agentbridgehub.core.KeyUsageJournal.watch()
            ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }
    val usageRows by usageFlow.collectAsState(initial = emptyList())
    val usageByProvider = remember(usageRows) { usageRows.associateBy { it.providerId } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Один из них — активный: именно его модель отвечает за агентов. " +
                        "Адрес, ключ и настройки модели задаются в карточке провайдера.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (providers.isEmpty()) {
            item {
                InfoCard {
                    EmptyRow("Пока не добавлено ни одного провайдера. Нажмите «＋ Добавить провайдера».")
                }
            }
        } else {
            items(providers, key = { it.id }) { provider ->
                MenuRow(
                    title = provider.title.ifBlank { provider.preset.title },
                    subtitle = providerSubtitle(provider, usageByProvider[provider.id]),
                    trailing = if (provider.id == activeId) "активный" else "›",
                    onClick = { onOpenProvider(provider.id) }
                )
            }
        }

        item {
            HubOutlinedButton(onClick = { addOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text("＋ Добавить провайдера")
            }
        }
    }

    if (addOpen) {
        AddProviderDialog(
            onDismiss = { addOpen = false },
            onPick = { preset ->
                addOpen = false
                onOpenProvider(LlmStore.addProvider(preset).id)
            }
        )
    }
}

/** One line under a provider name: type, model, and the state of its credential. */
private fun providerSubtitle(
    provider: LlmStore.Provider,
    usage: com.ridmark.agentbridgehub.data.KeyUsageEntity? = null
): String {
    val model = LlmStore.effectiveModel(provider)
    val key = when {
        provider.isLocal -> "локальный адрес, ключ не нужен"
        provider.apiKey.isBlank() -> "ключ не задан"
        else -> "ключ " + LlmStore.masked(provider.apiKey)
    }
    val counters = if (usage == null || usage.requests == 0) "" else listOf(
        "вызовов " + usage.requests,
        "токенов " + (usage.promptTokens + usage.completionTokens),
        if (usage.failCount > 0) "ошибок " + usage.failCount else ""
    ).filter { it.isNotEmpty() }.joinToString(" · ")
    return listOf(
        provider.preset.title,
        model.ifBlank { "модель не задана" },
        key,
        counters
    ).filter { it.isNotEmpty() }.joinToString(" · ")
}

/**
 * Type picker shown when a provider is added.
 *
 * Every entry states its protocol (OpenAI-compatible, Anthropic, Gemini) — the client is chosen
 * from it, so a provider can never be sent a wire it cannot read.
 */
@Composable
private fun AddProviderDialog(
    onDismiss: () -> Unit,
    onPick: (LlmStore.Preset) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый провайдер") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(LlmStore.Preset.entries, key = { it.name }) { preset ->
                    MenuRow(
                        title = preset.title,
                        subtitle = preset.hint,
                        trailing = "›",
                        onClick = { onPick(preset) }
                    )
                }
            }
        },
        confirmButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/**
 * One provider, laid out the way a model manager normally is: identity and credential first, then
 * the model with **its own** settings, then the actions.
 *
 * The model settings are not decoration — before this screen the reply budget was a constant in
 * the code, and a reasoning model answered with `content: null` because the budget ran out inside
 * `reasoning`. Here the budget, the temperature and the reasoning effort belong to the provider.
 */
@Composable
fun ProviderScreen(providerId: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stored = remember(providerId) { LlmStore.provider(providerId) }

    if (stored == null) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            BackRow(onBack)
            VSpace(8.dp)
            EmptyRow("Провайдер не найден — возможно, он удалён.")
        }
        return
    }

    var draft by remember(providerId) { mutableStateOf(stored) }
    var keyInput by remember(providerId) { mutableStateOf("") }
    var maxTokensInput by remember(providerId) { mutableStateOf(stored.maxTokens.toString()) }
    var temperatureInput by remember(providerId) { mutableStateOf(stored.temperature.toString()) }
    var notice by remember(providerId) { mutableStateOf<String?>(null) }
    var noticeIsError by remember(providerId) { mutableStateOf(false) }
    var testing by remember(providerId) { mutableStateOf(false) }
    var testResult by remember(providerId) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(providerId) { mutableStateOf(false) }
    var pickerOpen by remember(providerId) { mutableStateOf(false) }

    val isActive = LlmStore.activeProvider()?.id == draft.id
    val storedKey = draft.apiKey
    // Счётчики вызовов этого ключа: поток из базы, поэтому цифры обновляются сами.
    val usageFlow = remember(providerId) {
        com.ridmark.agentbridgehub.core.KeyUsageJournal.watch()
            ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }
    val usageRows by usageFlow.collectAsState(initial = emptyList())
    val usage = remember(usageRows, providerId) { usageRows.firstOrNull { it.providerId == providerId } }
    val effectiveKey = keyInput.ifBlank { storedKey }

    /** The edited provider, or `null` after writing a readable complaint into the notice line. */
    fun edited(): LlmStore.Provider? {
        val tokens = maxTokensInput.trim().toIntOrNull()
        val temperature = temperatureInput.trim().replace(',', '.').toDoubleOrNull()
        if (tokens == null || tokens <= 0) {
            noticeIsError = true
            notice = "Максимум токенов ответа — целое число больше нуля."
            return null
        }
        if (temperature == null || temperature < 0.0 || temperature > 2.0) {
            noticeIsError = true
            notice = "Температура — число от 0 до 2 (например 0.7)."
            return null
        }
        return draft.copy(
            title = draft.title.trim().ifBlank { draft.preset.title },
            maxTokens = tokens,
            temperature = temperature,
            apiKey = effectiveKey.trim()
        )
    }

    fun save() {
        val updated = edited() ?: return
        LlmStore.saveProvider(updated)
        draft = updated
        keyInput = ""
        noticeIsError = false
        val keyState = if (updated.apiKey.isBlank()) "ключ не задан" else "ключ " + LlmStore.masked(updated.apiKey)
        notice = "Сохранено: $keyState · модель ${LlmStore.effectiveModel(updated)}"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column {
                Text(
                    text = draft.title.ifBlank { draft.preset.title },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isActive) "Активный провайдер — его использует авто-ответ."
                    else "Не активен: отвечает другой провайдер.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) HubColors.Success else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Счётчики этого ключа",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                if (usage == null || usage.requests == 0) {
                    Text(
                        text = "Вызовов ещё не было. Счётчик растёт на каждом ответе модели.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "Запросов: ${usage.requests} · успешно: ${usage.okCount} · ошибок: ${usage.failCount}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Токенов: ${usage.promptTokens + usage.completionTokens} " +
                            "(вход ${usage.promptTokens}, ответ ${usage.completionTokens})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Последний вызов: " + formatUsageTime(usage.lastUsedAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (usage.failCount > 0 && usage.lastError.isNotBlank()) {
                        Text(
                            text = "Последняя ошибка: " + usage.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    VSpace(4.dp)
                    HubOutlinedButton(onClick = {
                        scope.launch {
                            com.ridmark.agentbridgehub.core.KeyUsageJournal.forget(providerId)
                            noticeIsError = false
                            notice = "Счётчики этого ключа сброшены."
                        }
                    }) { Text("Сбросить счётчики") }
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "1. Провайдер",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { draft = draft.copy(title = it) },
                    label = { Text("Название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(6.dp)
                Text(
                    text = "Тип: " + draft.preset.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                    text = "2. Подключение",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                OutlinedTextField(
                    value = draft.baseUrl,
                    onValueChange = { draft = draft.copy(baseUrl = it) },
                    label = { Text("Адрес (Base URL)") },
                    placeholder = { Text(draft.preset.baseUrl.ifBlank { "https://example.com/v1" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Полный адрес до «/chat/completions», обычно с «/v1» на конце.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text("API-ключ") },
                    placeholder = { Text("Новый ключ (вставляется один раз)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = when {
                        storedKey.isBlank() -> "Ключ не задан."
                        else -> "Сохранён: " + LlmStore.masked(storedKey) +
                            ". Пустое поле при сохранении оставляет текущий ключ."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (LlmStore.isLoopback(draft.baseUrl)) {
                    Text(
                        text = "Адрес на этом телефоне: ключ обычно не нужен, и http:// разрешён " +
                            "только для него.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HubColors.Success
                    )
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "3. Модель и её настройки",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                OutlinedTextField(
                    value = draft.model,
                    onValueChange = { draft = draft.copy(model = it) },
                    label = { Text("Модель") },
                    placeholder = { Text(draft.preset.defaultModel.ifBlank { "идентификатор модели" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(4.dp)
                HubOutlinedButton(
                    onClick = { pickerOpen = true },
                    enabled = LlmStore.effectiveBaseUrl(draft).isNotBlank()
                ) { Text("Выбрать из списка провайдера") }
                VSpace(6.dp)
                OutlinedTextField(
                    value = maxTokensInput,
                    onValueChange = { maxTokensInput = it },
                    label = { Text("Максимум токенов ответа") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Моделям с размышлением нужно заметно больше: бюджет уходит на " +
                        "reasoning, и при нехватке ответ приходит пустым.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                OutlinedTextField(
                    value = temperatureInput,
                    onValueChange = { temperatureInput = it },
                    label = { Text("Температура") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(6.dp)
                Text(
                    text = "Уровень размышления",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LlmStore.REASONING_LEVELS.forEach { level ->
                        FilterChip(
                            selected = draft.reasoning == level,
                            onClick = { draft = draft.copy(reasoning = level) },
                            label = { Text(reasoningLabel(level), maxLines = 1) }
                        )
                    }
                }
                Text(
                    text = "Отправляется как reasoning_effort. «По умолчанию» — поле не отправляется, " +
                        "модель решает сама; модель без поддержки поля может его проигнорировать.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { save() }, modifier = Modifier.weight(1f)) { Text("Сохранить") }
                HubOutlinedButton(
                    onClick = {
                        val editedProvider = edited() ?: return@HubOutlinedButton
                        testing = true
                        testResult = null
                        scope.launch {
                            testResult = runCatching {
                                AutoResponder.testConnection(
                                    baseUrl = LlmStore.effectiveBaseUrl(editedProvider),
                                    model = LlmStore.effectiveModel(editedProvider),
                                    apiKey = effectiveKey.trim(),
                                    maxTokens = editedProvider.maxTokens,
                                    temperature = editedProvider.temperature,
                                    reasoning = editedProvider.reasoning,
                                    protocol = editedProvider.preset.protocol.id
                                )
                            }.fold(
                                onSuccess = { "Провайдер ответил: $it" },
                                onFailure = { "Ошибка: ${it.message}" }
                            )
                            testing = false
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier.weight(1f)
                ) { Text(if (testing) "Проверяю…" else "Проверить") }
            }
        }

        item {
            if (isActive) {
                Text(
                    text = "Этот провайдер уже активен.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                HubOutlinedButton(
                    onClick = {
                        LlmStore.setActive(draft.id)
                        noticeIsError = false
                        notice = "Активный провайдер: " + draft.title.ifBlank { draft.preset.title }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Сделать активным") }
            }
        }

        item {
            HubOutlinedButton(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Удалить провайдера") }
        }

        testResult?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (line.startsWith("Ошибка")) HubColors.Error else HubColors.Success
                )
            }
        }

        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noticeIsError) HubColors.Error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить провайдера?") },
            text = {
                Text(
                    text = "«" + draft.title.ifBlank { draft.preset.title } + "» будет удалён вместе с " +
                        "сохранённым ключом — действие необратимо.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                HubTextButton(
                    onClick = {
                        confirmDelete = false
                        LlmStore.removeProvider(draft.id)
                        onBack()
                    }
                ) { Text("Удалить") }
            },
            dismissButton = {
                HubTextButton(onClick = { confirmDelete = false }) { Text("Отмена") }
            }
        )
    }

    if (pickerOpen) {
        ModelPickerDialog(
            baseUrl = LlmStore.effectiveBaseUrl(draft),
            apiKey = effectiveKey.trim(),
            protocol = draft.preset.protocol.id,
            onDismiss = { pickerOpen = false },
            onPick = { modelId ->
                pickerOpen = false
                draft = draft.copy(model = modelId)
            }
        )
    }
}

/** Human label of a `reasoning_effort` value; `""` means "do not send the field". */
private fun reasoningLabel(level: String): String = when (level) {
    "low" -> "низкий"
    "medium" -> "средний"
    "high" -> "высокий"
    else -> "по умолчанию модели"
}

/**
 * Model picker: asks the provider's own `/models` and lets the user filter it.
 *
 * The list is requested for the values **being edited**, not for the saved configuration, so the
 * picker is usable while a provider is still being filled in.
 */
@Composable
private fun ModelPickerDialog(
    baseUrl: String,
    apiKey: String,
    protocol: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() {
        loading = true
        error = null
        scope.launch {
            runCatching { AutoResponder.listModels(baseUrl, apiKey, protocol) }
                .onSuccess { models = it }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
            loading = false
        }
    }

    LaunchedEffect(baseUrl, apiKey) { load() }

    val filtered = if (query.isBlank()) models else models.filter { it.contains(query.trim(), true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Модели провайдера") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Фильтр по названию") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(6.dp)
                when {
                    loading -> Text(
                        text = "Запрашиваю список…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    error != null -> Text(
                        text = "Не удалось получить список: $error",
                        style = MaterialTheme.typography.bodySmall,
                        color = HubColors.Error
                    )
                    filtered.isEmpty() -> Text(
                        text = "Ничего не найдено.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> LazyColumn(
                        modifier = Modifier.heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filtered, key = { it }) { modelId ->
                            HubTextButton(
                                onClick = { onPick(modelId) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = modelId,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            HubTextButton(onClick = onDismiss) { Text("Закрыть") }
        }
    )
}

/** Unix-millis of the last call → «14.12 21:05», or «—» when the key was never used. */
private fun formatUsageTime(millis: Long): String {
    if (millis <= 0L) return "—"
    return java.time.Instant.ofEpochMilli(millis)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm"))
}
