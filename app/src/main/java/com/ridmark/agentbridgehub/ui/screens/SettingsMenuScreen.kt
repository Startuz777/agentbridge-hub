package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.BuildConfig
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.ui.components.MenuRow

/**
 * «Настройки» — a short menu, one row per topic, instead of one long page with everything on it.
 *
 * Each row opens its own screen (see `SettingsRoute`), so a change never requires scrolling past
 * unrelated blocks. Every subtitle is computed from the live state, so the menu itself answers the
 * questions a user actually has ("is the auto-reply on?", "which provider is active?", "can another
 * device reach the hub?") without opening anything.
 */
@Composable
fun SettingsMenuScreen(
    status: HubServerStatus,
    onOpenProviders: () -> Unit,
    onOpenLocalModel: () -> Unit,
    onOpenAutoReply: () -> Unit,
    onOpenConnection: () -> Unit,
    onOpenAbout: () -> Unit
) {
    val providers = LlmStore.providers()
    val active = LlmStore.activeProvider()
    val localCount = providers.count { it.isLocal }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Настройки",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Выберите раздел — каждый открывается отдельным экраном.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            MenuRow(
                title = "Провайдеры моделей",
                subtitle = when {
                    providers.isEmpty() -> "пока ничего не добавлено"
                    else -> "${providers.size} шт. · активен: ${active?.title.orEmpty().ifBlank { "—" }}"
                },
                trailing = "›",
                onClick = onOpenProviders
            )
        }

        item {
            MenuRow(
                title = "Модель из другого приложения",
                subtitle = if (localCount == 0) {
                    "Ollama, LM Studio и любой сервер на этом телефоне"
                } else {
                    "$localCount шт. на этом телефоне"
                },
                trailing = "›",
                onClick = onOpenLocalModel
            )
        }

        item {
            MenuRow(
                title = "Авто-ответ агента",
                subtitle = if (LlmStore.enabled()) {
                    val model = active?.let { LlmStore.effectiveModel(it) }.orEmpty()
                    "включён · " + model.ifBlank { "провайдер не настроен" }
                } else {
                    "выключен — агенты отвечают только по вашему сообщению"
                },
                trailing = "›",
                onClick = onOpenAutoReply
            )
        }

        item {
            MenuRow(
                title = "Подключение агентов",
                subtitle = "порт ${status.port} · " + if (status.lanAvailable) {
                    "LAN ${status.lanIp}"
                } else {
                    "LAN недоступен (нет Wi-Fi)"
                },
                trailing = "›",
                onClick = onOpenConnection
            )
        }

        item {
            MenuRow(
                title = "О приложении",
                subtitle = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                trailing = "›",
                onClick = onOpenAbout
            )
        }
    }
}
