package com.ridmark.agentbridgehub.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.BuildConfig
import com.ridmark.agentbridgehub.core.AutoResponder
import com.ridmark.agentbridgehub.core.HubKeys
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.launch

/**
 * «Настройки» — server addresses, the real endpoint list, the optional in-app LLM auto-responder
 * and build identity.
 *
 * Read from the live [HubServerStatus], so the URLs shown are exactly the ones an agent must
 * call. No hub key is ever displayed: only the `AGENTBRIDGE_` prefix and a masked placeholder.
 * The LLM API key is write-only here — it goes straight into the encrypted [LlmStore] and is
 * only shown back as a mask.
 */
@Composable
fun SettingsScreen(status: HubServerStatus, context: Context) {
    val hubKeySample = "${HubKeys.PREFIX}<your-key>"
    val lanAvailable = status.lanAvailable
    // Endpoints keep a usable base; when there is no LAN they address loopback and the card
    // below says explicitly that no other device can reach them.
    val baseUrl = if (lanAvailable) status.lanUrl else status.localUrl
    val lanAddressText = if (lanAvailable) status.lanUrl else "LAN недоступен (нет Wi-Fi)"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            InfoCard {
                Text(
                    text = "Сервер",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(8.dp)
                KeyValueRow("Состояние", if (status.running) "запущен" else "остановлен")
                KeyValueRow("Порт", status.port.toString())
                KeyValueRow("LAN URL", lanAddressText)
                KeyValueRow("Локально", status.localUrl)
                KeyValueRow("LAN IP", status.lanIp ?: "—")
                if (!lanAvailable) {
                    VSpace(4.dp)
                    Text(
                        text = "С другого устройства подключиться нельзя, доступен только этот " +
                            "телефон. На мобильном интернете подключение с ноутбука невозможно — " +
                            "нужен Wi-Fi в одной сети.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                VSpace(8.dp)
                TextButton(onClick = { openUrl(context, "${status.localUrl}/health") }) {
                    Text("Открыть /health в браузере")
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Эндпоинты агента",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(8.dp)
                KeyValueRow("Режим", "Long-Polling / SSE via port ${status.port}")
                KeyValueRow("Проверка", "$baseUrl/health")
                KeyValueRow("Карточка", "$baseUrl/agent/<key>/card?hubKey=$hubKeySample")
                KeyValueRow("Регистрация", "$baseUrl/agent/<key>/register?hubKey=$hubKeySample")
                KeyValueRow("Long-poll", "$baseUrl/agent/<key>/poll?hubKey=$hubKeySample")
                KeyValueRow("SSE", "$baseUrl/agent/<key>/sse?hubKey=$hubKeySample")
                KeyValueRow("POST", "$baseUrl/agent/<key>/messages?hubKey=$hubKeySample")
                KeyValueRow("История", "$baseUrl/agent/<key>/messages?hubKey=$hubKeySample")
                if (!lanAvailable) {
                    VSpace(6.dp)
                    Text(
                        text = "Адреса выше указывают на локальный интерфейс (127.0.0.1): " +
                            "внешний агент с другого устройства по ним не подключится.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                VSpace(8.dp)
                Text(
                    text = "Ключ должен начинаться с ${HubKeys.PREFIX} и привязывается к агенту при " +
                        "первой регистрации (хранится только SHA-256 дайджест).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(4.dp)
                Text(
                    text = "WebSocket-эндпоинт не реализован: используйте long-polling или SSE.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item { LlmSettingsCard() }

        item {
            InfoCard {
                Text(
                    text = "Приложение",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(8.dp)
                KeyValueRow("Версия", "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                KeyValueRow("Пакет", BuildConfig.APPLICATION_ID)
                KeyValueRow("Hub key prefix", HubKeys.PREFIX)
                KeyValueRow("Разделы", "Хаб · Чат · Агенты · Настройки")
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}

/**
 * «Авто-ответ агента (LLM)» — the settings of the in-app answering agent (Mode A).
 *
 * Everything is stored through [LlmStore] in encrypted preferences, so the API key never touches
 * the Room schema. «Сохранить» writes the form; «Проверить подключение» performs one tiny real
 * request with the *saved* configuration, which is the only way to know the key and the model
 * actually work before a chat message depends on it.
 */
@Composable
private fun LlmSettingsCard() {
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(LlmStore.enabled()) }
    var preset by remember { mutableStateOf(LlmStore.preset()) }
    // Prefilled from the preset: a freshly installed app already knows OpenRouter's URL, so the
    // user has to type the key and nothing else.
    var baseUrl by remember { mutableStateOf(LlmStore.effectiveBaseUrl()) }
    var model by remember { mutableStateOf(LlmStore.effectiveModel()) }
    var systemPrompt by remember { mutableStateOf(LlmStore.systemPrompt()) }
    var keyInput by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    var pickerOpen by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingModels by remember { mutableStateOf(false) }
    var modelsError by remember { mutableStateOf<String?>(null) }
    var modelFilter by remember { mutableStateOf("") }
    // An OpenRouter key without credits only works on ":free" models, so the picker starts
    // filtered to them — one tap away from the full list.
    var freeOnly by remember { mutableStateOf(true) }

    fun loadModels() {
        loadingModels = true
        modelsError = null
        scope.launch {
            try {
                models = AutoResponder.listModels()
                if (models.isEmpty()) modelsError = "провайдер вернул пустой список"
            } catch (t: Throwable) {
                modelsError = t.message ?: t.javaClass.simpleName
            } finally {
                loadingModels = false
            }
        }
    }

    InfoCard {
        Text(
            text = "Авто-ответ агента (LLM)",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        VSpace(4.dp)
        Text(
            text = "Когда включено, приложение само отвечает в чате: после вашего сообщения " +
                "уходит запрос в выбранный провайдер, а ответ сохраняется как сообщение агента. " +
                "Поддерживается протокол OpenAI (/chat/completions).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        VSpace(10.dp)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    LlmStore.setEnabled(it)
                    notice = if (it) "Авто-ответ включён." else "Авто-ответ выключен."
                }
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (enabled) "Отвечать автоматически: да" else "Отвечать автоматически: нет",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        VSpace(10.dp)
        FieldLabel("1. Ключ доступа (вставляется один раз)")
        OutlinedTextField(
            value = keyInput,
            onValueChange = { keyInput = it },
            label = {
                Text(
                    if (LlmStore.hasApiKey()) "API-ключ (сохранён: ${LlmStore.maskedApiKey()})"
                    else "API-ключ провайдера"
                )
            },
            placeholder = { Text("например sk-or-v1-…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        VSpace(4.dp)

        VSpace(8.dp)
        FieldLabel("2. Провайдер")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LlmStore.Preset.entries.forEach { entry ->
                FilterChip(
                    selected = preset == entry,
                    onClick = {
                        preset = entry
                        LlmStore.applyPreset(entry)
                        baseUrl = LlmStore.effectiveBaseUrl()
                        model = LlmStore.effectiveModel()
                        notice = "Настройки «${entry.title}»: адрес и модель подставлены — " +
                            "проверьте ключ и нажмите «Сохранить»."
                    },
                    label = { Text(entry.title, maxLines = 1) }
                )
            }
        }

        VSpace(8.dp)
        FieldLabel("3. Адрес и модель")
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Base URL") },
            placeholder = { Text("https://openrouter.ai/api/v1") },
            supportingText = { Text("Подставляется автоматически по провайдеру") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        VSpace(6.dp)
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Модель") },
            placeholder = { Text("openai/gpt-4o-mini") },
            supportingText = { Text("Можно вписать свой id или выбрать из списка") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        VSpace(6.dp)
        OutlinedButton(
            onClick = {
                pickerOpen = true
                if (models.isEmpty()) loadModels()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Выбрать модель из списка провайдера") }

        VSpace(10.dp)
        FieldLabel("4. Характер агента")
        OutlinedTextField(
            value = systemPrompt,
            onValueChange = { systemPrompt = it },
            label = { Text("Системный промпт") },
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )

        VSpace(10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    LlmStore.save(
                        preset = preset,
                        baseUrl = baseUrl,
                        model = model,
                        apiKey = keyInput.ifBlank { null },
                        systemPrompt = systemPrompt
                    )
                    LlmStore.persistEffective()
                    baseUrl = LlmStore.effectiveBaseUrl()
                    model = LlmStore.effectiveModel()
                    keyInput = ""
                    notice = buildString {
                        append("Сохранено: ")
                        append(if (LlmStore.hasApiKey()) "ключ есть" else "ключа нет")
                        append(" · модель ")
                        append(LlmStore.effectiveModel().ifBlank { "—" })
                        if (LlmStore.config() == null) {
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
                            "Провайдер ответил: " + AutoResponder.testConnection()
                        } catch (t: Throwable) {
                            "Ошибка: " + (t.message ?: t.javaClass.simpleName)
                        }
                        testing = false
                    }
                },
                enabled = !testing
            ) { Text(if (testing) "Проверяю…" else "Проверить") }
        }

        notice?.let { line ->
            VSpace(6.dp)
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        testResult?.let { line ->
            VSpace(6.dp)
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = if (line.startsWith("Ошибка")) HubColors.Error else HubColors.Success
            )
        }
        VSpace(6.dp)
        Text(
            text = "Порядок: вставить ключ → «Сохранить» → «Проверить» → включить переключатель. " +
                "Кнопки «Проверить» и «Выбрать модель» работают по уже сохранённым значениям. " +
                "Ключ хранится зашифрованно (Android Keystore) и наружу не отдаётся.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (pickerOpen) {
        AlertDialog(
            onDismissRequest = { pickerOpen = false },
            title = { Text("Выбор модели") },
            text = {
                Column {
                    OutlinedTextField(
                        value = modelFilter,
                        onValueChange = { modelFilter = it },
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
                        loadingModels -> Text(
                            text = "Загружаю список моделей…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        modelsError != null -> Text(
                            text = "Не удалось получить список: $modelsError",
                            style = MaterialTheme.typography.bodySmall,
                            color = HubColors.Error
                        )
                        else -> {
                            val filtered = models.filter { id ->
                                (!freeOnly || id.endsWith(":free")) &&
                                    (modelFilter.isBlank() ||
                                        id.contains(modelFilter, ignoreCase = true))
                            }
                            Text(
                                text = "Найдено: ${filtered.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                                items(filtered, key = { it }) { id ->
                                    TextButton(
                                        onClick = {
                                            model = id
                                            pickerOpen = false
                                        }
                                    ) {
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
                TextButton(onClick = { pickerOpen = false }) { Text("Закрыть") }
            },
            dismissButton = {
                TextButton(onClick = { loadModels() }, enabled = !loadingModels) {
                    Text("Обновить")
                }
            }
        )
    }
}

/** Small step caption above a settings field. */
@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface
    )
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (t: Throwable) {
        // No browser installed / intent not handled — nothing to do here.
    }
}
