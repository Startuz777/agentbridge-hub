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
import com.ridmark.agentbridgehub.core.HubKeys
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace

/** «О приложении» — build identity and what each bottom-bar section is for. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { BackRow(onBack) }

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
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Разделы",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(8.dp)
                Column {
                    Text(
                        text = "Хаб — состояние сервера и последние события.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Чат — переписка с агентом или с комнатой.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Агенты — ключи агентов, группы и задачи.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Настройки — провайдеры и группы моделей, кто отвечает агентам, о приложении.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
