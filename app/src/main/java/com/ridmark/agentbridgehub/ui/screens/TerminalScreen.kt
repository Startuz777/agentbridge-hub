package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.core.shell.AlpineShell
import com.ridmark.agentbridgehub.core.shell.LocalShell
import com.ridmark.agentbridgehub.core.tools.BackgroundShell
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Терминал хаба (Ф3): введённая человеком строка выполняется встроенной оболочкой (её песочница,
 * без внешних приложений), через Shizuku или через Termux, и показывается настоящий stdout /
 * stderr и код возврата.
 *
 * The command text here is authored by the person at the keyboard, so the bridge allowlist is
 * bypassed deliberately — `allowUnlisted = true`. An agent never gets this path: its `shell.exec`
 * stays allowlisted and HIGH-risk, with the approval gate in front of it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(onBack: () -> Unit) {
    // Встроенная оболочка — по умолчанию: ей не нужны ни Shizuku, ни Termux, а рабочая
    // папка сохраняется между командами.
    var backend by remember { mutableStateOf("local") }
    var cwd by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    var line by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(listOf<String>()) }
    // Фоновые процессы (Ф3): список обновляется сам, чтобы «работает/завершён» не врал.
    var jobs by remember { mutableStateOf(listOf<BackgroundShell.Job>()) }
    // Alpine ставится отдельно (скачивание rootfs), поэтому у неё своё состояние и своя кнопка.
    var alpineReady by remember { mutableStateOf(AlpineShell.isReady(ctx)) }
    var alpineBusy by remember { mutableStateOf(false) }
    var alpineNote by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            jobs = BackgroundShell.all()
            delay(2000)
        }
    }

    fun run(command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty() || running) return
        running = true
        history = (listOf(cmd) + history).take(20)
        output = if (output.isBlank()) "…" else output
        scope.launch {
            val receipt = withContext(Dispatchers.IO) {
                if (backend == "termux" || backend == "shizuku") {
                    val outcome = if (backend == "termux") {
                        SystemBridges.runTermux(cmd, emptyList(), allowUnlisted = true)
                    } else {
                        SystemBridges.runShizuku(cmd, allowUnlisted = true)
                    }
                    buildString {
                        append("$ ").append(cmd).append('\n')
                        append(outcome.message.ifBlank { "(пусто)" })
                        append("\n[код ").append(outcome.code).append(" · ").append(backend).append("]\n\n")
                    }
                } else if (backend == "alpine") {
                    val res = AlpineShell.run(ctx, cmd)
                    cwd = res.dir
                    buildString {
                        append("$ ").append(cmd).append('\n')
                        append(res.output.ifBlank { "(пусто)" })
                        append("\n[код ").append(res.code).append(" · alpine · ")
                            .append(res.dir).append("]\n\n")
                    }
                } else {
                    val res = LocalShell.run(ctx, cmd)
                    cwd = res.dir
                    buildString {
                        append("$ ").append(cmd).append('\n')
                        append(res.output.ifBlank { "(пусто)" })
                        append("\n[код ").append(res.code).append(" · встроенная · ")
                            .append(res.dir).append("]\n\n")
                    }
                }
            }
            output = (receipt + output).take(20_000)
            running = false
        }
    }

    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HubTextButton(onClick = { output = "" }) { Text("Очистить") }
                HubTextButton(onClick = { backend = "local" }) {
                    Text(if (backend == "local") "• Встроенная" else "Встроенная")
                }
                HubTextButton(onClick = { backend = "alpine" }) {
                    Text(if (backend == "alpine") "• Alpine" else "Alpine")
                }
                if (backend == "alpine" && !alpineReady) {
                    HubTextButton(
                        enabled = !alpineBusy,
                        onClick = {
                            alpineBusy = true
                            alpineNote = "скачивание proot…"
                            scope.launch {
                                var ok = false
                                var msg = ""
                                withContext(Dispatchers.IO) {
                                    AlpineShell.install(
                                        ctx,
                                        progress = { line ->
                                            // install идёт в IO-потоке; в UI-состояние пишем
                                            // через main-контекст корутины.
                                            scope.launch { alpineNote = line }
                                        }
                                    ) { done, text ->
                                        ok = done
                                        msg = text
                                    }
                                }
                                alpineReady = ok && AlpineShell.isReady(ctx)
                                alpineNote = msg
                                alpineBusy = false
                            }
                        }
                    ) {
                        Text(if (alpineBusy) "Установка…" else "Установить Alpine")
                    }
                }
                HubTextButton(onClick = { backend = "shizuku" }) {
                    Text(if (backend == "shizuku") "• Shizuku (shell)" else "Shizuku (shell)")
                }
                HubTextButton(onClick = { backend = "termux" }) {
                    Text(if (backend == "termux") "• Termux" else "Termux")
                }
            }
            if (backend == "alpine") {
                Text(
                    text = alpineNote.ifBlank {
                        if (alpineReady) "Alpine установлен: /bin/sh, apk и обычные утилиты; /work — рабочее пространство хаба. " +
                            "Запуск proot в домене приложения пока не доводит команду до конца — см. PROGRESS.md."
                        else "Alpine не установлен — нажмите «Установить Alpine» (~5 МБ)."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
                )
            }
            OutlinedTextField(
                value = line,
                onValueChange = { line = it },
                label = { Text("команда") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = { run(line) }, enabled = !running) {
                    Text(if (running) "Выполняется…" else "Выполнить")
                }
                if (history.isNotEmpty()) {
                    HubTextButton(onClick = {
                        line = history.first()
                    }) { Text("Повторить") }
                }
            }
            if (history.size > 1) {
                Column(Modifier.fillMaxWidth()) {
                    history.drop(1).take(4).forEach { past ->
                        Text(
                            past,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            if (jobs.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Text(
                        "Фоновые процессы: ${jobs.size} (живут, пока живо приложение)",
                        style = MaterialTheme.typography.labelSmall
                    )
                    jobs.forEach { job ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                (if (job.running) "● " else "○ ") + job.command.take(40),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            HubTextButton(onClick = {
                                output = BackgroundShell.logs(job.id, 6000).orEmpty()
                            }) { Text("лог") }
                            if (job.running) {
                                HubTextButton(onClick = {
                                    BackgroundShell.stop(job.id)
                                    jobs = BackgroundShell.all()
                                }) { Text("стоп") }
                            }
                        }
                    }
                }
            }
            SelectionContainer {
                Text(
                    text = output.ifBlank {
                        "Здесь будет вывод команды. «Встроенная» работает в песочнице приложения " +
                            "без Shizuku и Termux и запоминает рабочую папку; мосты отвечают " +
                            "stdout/stderr и кодом, если им выданы права."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .padding(10.dp)
                )
            }
        }
    }
}
