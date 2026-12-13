package com.ridmark.agentbridgehub.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.bridges.ShizukuApi
import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「Настройки → Мосты с системой」 — what the phone actually has and what the hub may do with it.
 *
 * Every switch here is a permission the operator hands to the agents. This screen is also where
 * the missing Android permissions are requested: Termux (RUN_COMMAND), Tasker (RUN_TASKS) and
 * Shizuku (API_V23). Without those grants the bridges answer 403 and nothing runs — that is the
 * reason "установлено, но не работает" happened before.
 */
@Composable
fun BridgesScreen(onBack: () -> Unit) {
    var status by remember { mutableStateOf(SystemBridges.status()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        status = SystemBridges.status()
    }

    fun report(outcome: SystemBridges.Outcome) {
        noticeIsError = outcome.code !in 200..299
        notice = outcome.message
    }

    val termuxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        report(
            SystemBridges.Outcome(
                if (granted) 200 else 403,
                if (granted) "Termux: разрешение RUN_COMMAND выдано"
                else "Termux: разрешение RUN_COMMAND не выдано — команды выполняться не будут"
            )
        )
        refresh()
    }

    val taskerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        report(
            SystemBridges.Outcome(
                if (granted) 200 else 403,
                if (granted) "Tasker: разрешение RUN_TASKS выдано"
                else "Tasker: разрешение RUN_TASKS не выдано — задачи отправляться не будут"
            )
        )
        refresh()
    }

    // Shizuku answers through its own listener, not through an Activity result.
    DisposableEffect(Unit) {
        ShizukuApi.addPermissionListener { _, grantResult ->
            report(
                SystemBridges.Outcome(
                    if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) 200 else 403,
                    if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED)
                        "Shizuku: разрешение выдано — привилегированный shell доступен"
                    else "Shizuku: разрешение не выдано"
                )
            )
            refresh()
        }
        onDispose { }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = "Мосты с системой",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Termux, Tasker и Shizuku: что установлено, какие разрешения выданы и что разрешено агентам.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (status.enabled) "Мосты включены" else "Мосты выключены",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (status.enabled) {
                                "Агенты могут вызывать разрешённые действия (POST /bridges/execute)."
                            } else {
                                "Выключено: любой вызов моста получает отказ (403)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = status.enabled,
                        onCheckedChange = {
                            SystemBridges.setEnabled(it)
                            refresh()
                        }
                    )
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Termux",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Установлен", if (status.termuxInstalled) "да" else "нет")
                KeyValueRow(
                    "Разрешение RUN_COMMAND",
                    if (status.termuxPermission) "выдано" else "не выдано"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Разрешён агентам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = status.termuxAllowed,
                        onCheckedChange = {
                            SystemBridges.setBridgeAllowed(SystemBridges.KIND_TERMUX, it)
                            refresh()
                        }
                    )
                }
                if (!status.termuxPermission) {
                    VSpace(6.dp)
                    HubOutlinedButton(
                        onClick = { termuxLauncher.launch(SystemBridges.TERMUX_PERMISSION) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Разрешить Termux (RUN_COMMAND)") }
                }
                VSpace(6.dp)
                Text(
                    text = "Белый список: " + status.allowlist.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "В Termux должно быть включено allow-external-apps=true (~/.termux/termux.properties), " +
                        "иначе служба откажет и результат не придёт.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                HubOutlinedButton(
                    onClick = {
                        if (busy != null) return@HubOutlinedButton
                        busy = "termux"
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                SystemBridges.runTermux("uname", listOf("-a"))
                            }
                            report(outcome)
                            busy = null
                            refresh()
                        }
                    },
                    enabled = busy == null && status.termuxPermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (busy == "termux") "Termux выполняет…" else "Проверить Termux (uname -a)")
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Tasker",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Установлен", if (status.taskerInstalled) "да" else "нет")
                KeyValueRow(
                    "Разрешение RUN_TASKS",
                    if (status.taskerPermission) "выдано" else "не выдано"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Разрешён агентам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = status.taskerAllowed,
                        onCheckedChange = {
                            SystemBridges.setBridgeAllowed(SystemBridges.KIND_TASKER, it)
                            refresh()
                        }
                    )
                }
                if (!status.taskerPermission) {
                    VSpace(6.dp)
                    HubOutlinedButton(
                        onClick = { taskerLauncher.launch(SystemBridges.TASKER_PERMISSION) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Разрешить Tasker (RUN_TASKS)") }
                }
                VSpace(6.dp)
                Text(
                    text = "Агент передаёт имя задачи и два параметра (par1/par2). В Tasker должно быть " +
                        "включено «Разрешить внешний доступ» (Настройки → Разное → Действие). " +
                        "Tasker не возвращает подтверждение, поэтому ответ моста — «отправлено».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                HubOutlinedButton(
                    onClick = {
                        report(SystemBridges.runTasker("hubTest", "ping", "1"))
                        refresh()
                    },
                    enabled = status.taskerPermission,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Отправить задачу hubTest в Tasker") }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Shizuku",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Установлен", if (status.shizukuInstalled) "да" else "нет")
                KeyValueRow("Служба запущена", if (status.shizukuRunning) "да" else "нет")
                KeyValueRow(
                    "Разрешение Shizuku",
                    if (status.shizukuPermission) "выдано" else "не выдано"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Разрешён агентам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = status.shizukuAllowed,
                        onCheckedChange = {
                            SystemBridges.setBridgeAllowed(SystemBridges.KIND_SHIZUKU, it)
                            refresh()
                        }
                    )
                }
                if (!status.shizukuPermission) {
                    VSpace(6.dp)
                    HubOutlinedButton(
                        onClick = {
                            val asked = ShizukuApi.requestPermission(SHIZUKU_REQUEST_CODE)
                            if (!asked) {
                                report(
                                    SystemBridges.Outcome(
                                        503,
                                        "Shizuku не ответил: служба не запущена — откройте приложение Shizuku"
                                    )
                                )
                            } else {
                                report(
                                    SystemBridges.Outcome(202, "Запрос разрешения отправлен в Shizuku…")
                                )
                            }
                        },
                        enabled = status.shizukuRunning,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Разрешить Shizuku") }
                }
                VSpace(6.dp)
                Text(
                    text = "Привилегированный shell от имени пользователя «shell» (как adb). Белый список: " +
                        SystemBridges.SHIZUKU_ALLOWLIST.sorted().joinToString(", ") + ".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                HubOutlinedButton(
                    onClick = {
                        if (busy != null) return@HubOutlinedButton
                        busy = "shizuku"
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                SystemBridges.runShizuku("id")
                            }
                            report(outcome)
                            busy = null
                            refresh()
                        }
                    },
                    enabled = busy == null && status.shizukuPermission && status.shizukuAllowed,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (busy == "shizuku") "Shizuku выполняет…" else "Проверить Shizuku (id)")
                }
            }
        }

        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noticeIsError) HubColors.Error else HubColors.Success
                )
            }
        }
    }
}

/** Request code used for the Shizuku permission dialog. */
private const val SHIZUKU_REQUEST_CODE = 0x5A1
