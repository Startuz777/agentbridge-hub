package com.ridmark.agentbridgehub.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.BuildConfig
import com.ridmark.agentbridgehub.core.HubKeys
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace

/**
 * «Настройки» — server addresses, the real endpoint list and build identity.
 *
 * Read from the live [HubServerStatus], so the URLs shown are exactly the ones an agent must
 * call (LAN IP included). No key is ever displayed: only the `AGENTBRIDGE_` prefix and a
 * masked placeholder.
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

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (t: Throwable) {
        // No browser installed / intent not handled — nothing to do here.
    }
}
