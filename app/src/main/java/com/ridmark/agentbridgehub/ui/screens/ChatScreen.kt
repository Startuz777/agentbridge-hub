package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.core.AgentEngines
import com.ridmark.agentbridgehub.core.AgentGroups
import com.ridmark.agentbridgehub.core.AutoResponder
import com.ridmark.agentbridgehub.core.DecisionManager
import com.ridmark.agentbridgehub.core.tools.ApprovalGate
import com.ridmark.agentbridgehub.core.Floor
import com.ridmark.agentbridgehub.core.HubDelivery
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.core.TurnManager
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.GroupMemberView
import com.ridmark.agentbridgehub.data.GroupOverview
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.data.VoicePrefs
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.components.formatShortTimestamp
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 「Чат / Сообщения」 — the conversation screen.
 *
 * Left-to-right behaviour:
 *   - a filter chip row picks one agent (or "Все агенты" = read-only overview of every message);
 *   - a second chip row picks a room (a group of agents plus the human), shown only once a group
 *     exists; a room and an agent are mutually exclusive targets;
 *   - the message list is a Room `Flow`, so both directions appear live: an agent message written
 *     by `POST /agent/{key}/messages` and a hub message written here;
 *   - the composer stores the text through [OrchestratorBridge.sendFromHub] (1-on-1) or
 *     [OrchestratorBridge.sendFromRoom] (room), which persists it in Room *and* pushes an event
 *     into the delivery queue consumed by `/poll` and `/sse`;
 *   - while a room is open, its panel lists the members with the word each one holds right now and
 *     offers the hub-wide «СТОП ВСЁ» / «Возобновить» switch (`TurnManager`).
 *
 * Sending requires a target: a hub → agent message has no meaning without a recipient, and a room
 * message has no meaning without a room.
 */
@Composable
fun ChatScreen(
    agents: List<AgentKey>,
    selectedAgent: String?,
    onSelectAgent: (String?) -> Unit,
    database: AppDatabase,
    bridge: OrchestratorBridge
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var input by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf<String?>(null) }
    // A HIGH-risk tool blocks the agent until a person answers; the prompt belongs in the chat the
    // agent is talking in, not only on the journal screen.
    val pendingApprovals by ApprovalGate.pending.collectAsState()
    var statusIsError by remember { mutableStateOf(false) }
    // Кому адресована последняя отправка в комнату и когда — чтобы отличить «ещё ждём»
    // от «уже ответил».
    var sentRoomAt by remember { mutableStateOf(0L) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    // STT: the system recognizer is asked to dictate one message into the composer. No
    // RECORD_AUDIO permission is needed in this app — the recognizer owns the microphone.
    // Declared after the status state it writes, or Kotlin rejects the reference.
    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = runCatching {
            result.data?.getStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_RESULTS
            )?.firstOrNull()
        }.getOrNull()
        if (!spoken.isNullOrBlank()) {
            input = if (input.isBlank()) spoken else input.trimEnd() + " " + spoken
        } else if (result.resultCode != android.app.Activity.RESULT_CANCELED) {
            statusIsError = true
            statusLine = "Распознавание не вернуло текст."
        }
    }
    var confirmClear by remember { mutableStateOf(false) }
    // Commit 32: a room is a second kind of conversation target next to a single agent. The two are
    // mutually exclusive — picking one clears the other.
    var selectedRoom by rememberSaveable { mutableStateOf<String?>(null) }
    var roomFloor by remember { mutableStateOf<OrchestratorBridge.RoomFloorSnapshot?>(null) }
    // §15: verdicts the human gave in this session, message id → status name. The trail itself is
    // appended to DECISIONS.md by the bridge; this map only drives the badge in the bubble.
    var decisions by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    val responderState by AutoResponder.state.collectAsState()
    val activity by AutoResponder.activity.collectAsState()
    val turnState by TurnManager.state.collectAsState()

    // With the keyboard up the room panel and the two-line stats would push the feed and the send
    // button under the IME. They step aside: the panel collapses to its header line and the stats
    // block is hidden while the user is typing.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Delivery is not the same as publication: keep the sequence of the last message handed to an
    // external agent and let HubDelivery's live state tell whether it was actually picked up.
    var sentSeq by remember { mutableStateOf(0L) }
    var sentAgent by remember { mutableStateOf("") }
    // A room message goes to several agents at once, so each member gets its own honest one-liner.
    var sentRoomSeq by remember { mutableStateOf(0L) }
    var sentRoomIds by remember { mutableStateOf(listOf<String>()) }
    var sentRoomNames by remember { mutableStateOf(listOf<String>()) }
    val deliveryStates by HubDelivery.states.collectAsState()
    val deliveryLine = remember(deliveryStates, sentAgent, sentSeq) {
        if (sentAgent.isNotBlank() && sentAgent == selectedAgent) {
            HubDelivery.describe(sentAgent, sentSeq)
        } else null
    }
    val groups: List<GroupOverview> by remember { bridge.groupsFlow() }
        .collectAsState(initial = emptyList())

    // A failure belongs to the target it happened for: drop it when the user switches.
    LaunchedEffect(selectedAgent, selectedRoom) { AutoResponder.reset() }

    // «…агент отвечает…» must not outlive the answer: once the responder is idle again the
    // reply is already in the list, so the line is replaced by a plain confirmation.
    LaunchedEffect(responderState) {
        if (responderState is AutoResponder.State.Idle) {
            val line = statusLine
            if (line != null && line.contains("агент отвечает")) statusLine = "Ответ получен."
        }
    }

    // A message typed for an agent that no longer exists used to live on after its deletion and
    // produced a raw 404 with an English hint about /agent/…/card. Drop the stale selection
    // instead, so the chat falls back to the whole-thread view.
    LaunchedEffect(selectedAgent, agents.size) {
        if (!selectedAgent.isNullOrBlank() && agents.none { it.agentId == selectedAgent }) {
            onSelectAgent(null)
        }
    }
    LaunchedEffect(selectedRoom, groups.size) {
        val id = selectedRoom
        if (id != null && groups.none { it.groupId == id }) selectedRoom = null
    }

    val room = selectedRoom?.takeIf { it.isNotBlank() }
    val messages by remember(room, selectedAgent) {
        when {
            room != null -> database.messageDao().getByGroupIdFlow(room)
            selectedAgent.isNullOrBlank() -> database.messageDao().getAllMessagesFlow()
            else -> database.messageDao().getByTaskIdFlow(OrchestratorBridge.taskIdFor(selectedAgent))
        }
    }.collectAsState(initial = emptyList())

    // Members come from the same DAO query the agent card uses, so joining or leaving a room shows
    // up here without waiting for a new message.
    val membersFlow: Flow<List<GroupMemberView>> = remember(room) {
        if (room == null) flowOf(emptyList()) else bridge.groupMembersFlow(room)
    }
    val members: List<GroupMemberView> by membersFlow.collectAsState(initial = emptyList())

    // Строки доставки живут после ленты: чтобы отличить «забрал, ждём ответ» от «ответил»,
    // нужно видеть, пришёл ли уже ответ участника после нашей отправки.
    val roomDeliveryLines = remember(deliveryStates, sentRoomSeq, sentRoomIds, sentRoomAt, messages) {
        if (sentRoomSeq <= 0L) emptyList()
        else sentRoomIds.mapIndexed { i, id ->
            val name = sentRoomNames.getOrNull(i)?.takeIf { it.isNotBlank() } ?: id
            val reply = messages.lastOrNull {
                it.sender == id && it.timestamp.toEpochMilli() > sentRoomAt
            }
            if (reply != null) {
                RoomDeliveryLine(
                    name = name,
                    text = "$name — ответил в ${HubDelivery.clock(reply.timestamp.toEpochMilli())}",
                    answered = true
                )
            } else {
                RoomDeliveryLine(
                    name = name,
                    text = "$name — ${HubDelivery.describeShort(id, sentRoomSeq)}",
                    answered = false
                )
            }
        }
    }

    // The floor is a snapshot (`TurnManager` keeps plain counters), so it is recomputed whenever
    // the room feed grows or the hub-wide stop flag changes — the two moments the answer differs.
    val lastMessageId = messages.lastOrNull()?.id ?: -1L
    LaunchedEffect(room, lastMessageId, turnState.status) {
        roomFloor = if (room == null) null
        else runCatching { bridge.roomFloorSnapshot(room) }.getOrNull()
    }
    val stopped = turnState.status == TurnManager.TurnStatus.STOPPED

    // «Комната = проект» (Ф4.2): счётчик токенов считается по самой переписке комнаты, а не
    // хранится отдельно — иначе он рано или поздно разойдётся с сообщениями.
    val roomTokens = remember(messages) { messages.sumOf { it.totalTokens } }

    // Пауза комнаты (Ф4.2) живёт в настройках и переживает перезапуск, поэтому экран читает её
    // при входе в комнату и обновляет сразу после нажатия кнопки.
    var roomPaused by remember(room) {
        mutableStateOf(room?.let { com.ridmark.agentbridgehub.data.RoomPrefs.isRoomPaused(it) } ?: false)
    }

    // TTS mode from «Настройки → Голос и распознавание»: `off` removes the «🔊» button,
    // `auto` reads every new agent reply once. The first snapshot after opening the chat only
    // sets the baseline, so history is not read aloud on entry.
    val ttsMode by VoicePrefs.ttsFlow.collectAsState()
    var ttsBaselineId by remember(room, selectedAgent) { mutableStateOf<Long?>(null) }
    LaunchedEffect(lastMessageId, ttsMode, room, selectedAgent) {
        val baseline = ttsBaselineId
        if (baseline == null) {
            ttsBaselineId = lastMessageId
            return@LaunchedEffect
        }
        if (ttsMode != VoicePrefs.TTS_AUTO) return@LaunchedEffect
        val last = messages.lastOrNull() ?: return@LaunchedEffect
        if (last.id <= baseline) return@LaunchedEffect
        ttsBaselineId = last.id
        if (last.sender.equals("user", ignoreCase = true) || last.content.isBlank()) return@LaunchedEffect
        if (!com.ridmark.agentbridgehub.voice.VoiceEngine.speak(last.content)) {
            statusIsError = true
            statusLine = "Синтез речи недоступен на этом телефоне."
        }
    }

    // Держим в поле зрения последнее сообщение: новое сообщение, смена собеседника и открытая
    // клавиатура одинаково требуют хвоста ленты. scrollToItem без анимации: анимация проигрывает
    // гонку растущему списку и оставляет ленту на полпути.
    LaunchedEffect(messages.size, lastMessageId, room, selectedAgent, imeVisible) {
        if (messages.isNotEmpty()) {
            runCatching { listState.scrollToItem(messages.lastIndex) }
        }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending) return
        val agent = selectedAgent?.takeIf { it.isNotBlank() }
        if (room == null && agent == null) return
        // An external agent answers through its own client, so neither the app's responder mode nor
        // a missing app API key has anything to do with it: say so instead of blaming the key.
        val agentIsExternal = agent != null &&
            agents.firstOrNull { it.agentId == agent }?.engine != AgentEngines.BUILTIN
        val agentIsBuiltin = agent != null &&
            agents.firstOrNull { it.agentId == agent }?.engine == AgentEngines.BUILTIN
        val roomHasBuiltin = members.any { m ->
            agents.firstOrNull { it.agentId == m.agentId }?.engine == AgentEngines.BUILTIN
        }
        sending = true
        scope.launch {
            val result = runCatching {
                if (room != null) bridge.sendFromRoom(room, text)
                else bridge.sendFromHub(agent.orEmpty(), text)
            }
            sending = false
            val hubResult = result.getOrNull()
            when {
                hubResult == null -> {
                    statusIsError = true
                    statusLine = "Не удалось отправить: " +
                        (result.exceptionOrNull()?.message ?: "неизвестная ошибка")
                }
                hubResult.isSuccess -> {
                    input = ""
                    statusIsError = false
                    when {
                        // The human's write path into a room: `sendFromRoom` resets the floor, so the
                        // agents get their word back and the reply counter starts from zero.
                        room != null -> {
                            val delivered = hubIntField(hubResult.json, "delivered") ?: 0
                            // Only external members poll the hub; a built-in member is answered by
                            // this app, so «не опрашивал хаб» would be a lie about it.
                            val external = members.filter { m ->
                                agents.none { it.agentId == m.agentId } ||
                                    agents.first { it.agentId == m.agentId }.engine != "BUILTIN"
                            }
                            sentRoomSeq = (hubIntField(hubResult.json, "seq") ?: 0).toLong()
                            sentRoomAt = System.currentTimeMillis()
                            sentRoomIds = external.map { it.agentId }
                            sentRoomNames = external.map {
                                it.displayName?.takeIf { n -> n.isNotBlank() } ?: it.agentId
                            }
                            statusLine = when {
                                // «СТОП ВСЁ» gates the agent path, so a round would be empty.
                                stopped ->
                                    "Отправлено в комнату — доставлено участникам: $delivered. " +
                                        "Агенты остановлены (СТОП ВСЁ) — авто-ответ не запускается."
                                LlmStore.autoReplyActive() || roomHasBuiltin -> {
                                    AutoResponder.replyToRoom(room, bridge)
                                    "Отправлено в комнату — доставлено участникам: $delivered. " +
                                        "Агенты отвечают…"
                                }
                                !roomHasBuiltin ->
                                    "Отправлено в комнату — доставлено участникам: $delivered. " +
                                        "Агенты здесь внешние: ответ появится, когда они заберут сообщение."
                                LlmStore.responderMode() == LlmStore.ResponderMode.BUILTIN ->
                                    "Отправлено в комнату — доставлено участникам: $delivered. " +
                                        "Авто-ответ не сработает: " + autoReplyHint() + "."
                                else ->
                                    "Отправлено в комнату — доставлено участникам: $delivered. " +
                                        "Отвечает внешний агент."
                            }
                        }
                        agentIsExternal -> {
                            // External agents answer through their own client, so the app's responder
                            // mode and its API key are irrelevant here — say what actually happens.
                            sentSeq = (hubIntField(hubResult.json, "seq") ?: 0).toLong()
                            sentAgent = agent.orEmpty()
                            statusLine = "Отправлено агенту «$agent» — сообщение в очереди доставки."
                        }
                        agentIsBuiltin -> {
                            // A built-in agent is answered by this app, whatever the global
                            // «кто отвечает» mode says: that mode governs *external* responders,
                            // and before this branch a built-in agent stayed silent for days.
                            statusLine = "Отправлено агенту «$agent» — агент отвечает…"
                            AutoResponder.reply(agent.orEmpty(), bridge)
                        }
                        LlmStore.autoReplyActive() -> {
                            // Mode A: the app answers as the agent (see core/AutoResponder).
                            statusLine = "Отправлено агенту «$agent» — агент отвечает…"
                            AutoResponder.reply(agent.orEmpty(), bridge)
                        }
                        LlmStore.responderMode() == LlmStore.ResponderMode.BUILTIN -> {
                            statusLine = "Отправлено агенту «$agent» — сохранено в Room и поставлено " +
                                "в очередь доставки. Авто-ответ не сработает: " + autoReplyHint() + "."
                        }
                        else -> {
                            statusLine = "Отправлено агенту «$agent» — отвечает внешний агент."
                        }
                    }
                }
                else -> {
                    statusIsError = true
                    statusLine = "Ошибка ${hubResult.code}: ${hubErrorText(hubResult.json)}"
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        AgentFilterRow(
            agents = agents,
            // A room selection hides the agent selection: the two targets are exclusive.
            selectedAgent = if (room == null) selectedAgent else null,
            onSelectAgent = { key ->
                selectedRoom = null
                onSelectAgent(key)
                statusLine = null
            }
        )

        if (groups.isNotEmpty()) {
            RoomFilterRow(
                groups = groups,
                selectedRoom = room,
                onSelectRoom = { groupId ->
                    val next = if (selectedRoom == groupId) null else groupId
                    selectedRoom = next
                    if (next != null) onSelectAgent(null)
                    statusLine = null
                }
            )
        }

        if (room != null) {
            RoomPanel(
                roomId = room,
                groupName = groups.firstOrNull { it.groupId == room }?.name ?: room,
                forceCollapsed = imeVisible,
                members = members,
                floor = roomFloor,
                stopped = stopped,
                paused = roomPaused,
                activity = activity,
                roomTokens = roomTokens,
                onTogglePause = {
                    val id = room
                    if (id != null) {
                        roomPaused = com.ridmark.agentbridgehub.data.RoomPrefs.toggleRoom(id)
                        statusIsError = false
                        statusLine = if (roomPaused) {
                            "Комната на паузе: агенты не отвечают, человек может писать."
                        } else {
                            "Пауза снята — комната снова принимает ответы агентов."
                        }
                    }
                },
                onToggleAgentPause = { agentId ->
                    val pausedNow = com.ridmark.agentbridgehub.data.RoomPrefs.toggleAgent(agentId)
                    statusIsError = false
                    statusLine = if (pausedNow) {
                        "Агент $agentId на паузе — отвечать не будет."
                    } else {
                        "Агент $agentId снова может отвечать."
                    }
                },
                onSetMode = { agentId, mode ->
                    scope.launch {
                        val result = runCatching {
                            bridge.setMemberMode(room, agentId, mode)
                        }.getOrNull()
                        statusIsError = result?.ok != true
                        statusLine = if (result?.ok == true) {
                            "Режим участника изменён: $agentId → ${modeShortLabel(mode)}."
                        } else {
                            "Не удалось изменить режим: ${result?.message ?: "ошибка"}"
                        }
                    }
                },
                onStopAll = {
                    bridge.stopAllAgents()
                    statusIsError = false
                    statusLine = "СТОП ВСЁ: агенты остановлены во всех комнатах."
                },
                onResume = {
                    bridge.resumeAgents()
                    statusIsError = false
                    statusLine = "Агенты возобновлены — комната снова принимает их реплики."
                }
            )
        }

        if (messages.isNotEmpty() && !imeVisible) {
            val spentTokens = messages.sumOf { it.totalTokens }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Сообщений: ${messages.size} · токенов: " +
                        (if (spentTokens > 0) spentTokens.toString() else "не измерено"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                if (room != null || !selectedAgent.isNullOrBlank()) {
                    HubTextButton(
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        onClick = {
                            // `room` is the group id of the opened room (or null).
                            val scopeGroup = room
                            val scopeTask = selectedAgent?.takeIf { it.isNotBlank() }
                                ?.let { OrchestratorBridge.taskIdFor(it) }
                            scope.launch {
                                val result = bridge.compactHistory(scopeGroup, scopeTask, null)
                                statusIsError = !result.isSuccess
                                statusLine = when {
                                    !result.isSuccess -> "Сжать историю не удалось: ${result.code}"
                                    result.json.contains("\"compacted\":false") ->
                                        "Сжимать нечего: активных сообщений меньше лимита."
                                    else -> "История сжата: старые сообщения в архиве, сводка — в ленте."
                                }
                            }
                        }
                    ) {
                        Text("Сжать", style = MaterialTheme.typography.labelSmall)
                    }
                }
                HubTextButton(
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    onClick = {
                        searchOpen = !searchOpen
                        if (!searchOpen) searchQuery = ""
                    }
                ) {
                    Text(
                        text = if (searchOpen) "Поиск ✕" else "Поиск",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                HubTextButton(
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    onClick = { confirmClear = true }
                ) {
                    Text(
                        text = if (room == null && selectedAgent.isNullOrBlank()) {
                            "Очистить всё"
                        } else {
                            "Очистить"
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        // Поиск по переписке: поле показывается по кнопке «Поиск» в строке счётчика, чтобы не
        // отнимать высоту у самой ленты. Имена авторов берём оттуда же, откуда подписи пузырей.
        val senderNames: Map<String, String> = remember(members, agents) {
            (members.map { it.agentId to it.displayName } + agents.map { it.agentId to it.displayName })
                .mapNotNull { (id, name) ->
                    name?.takeIf { it.isNotBlank() }?.let { id to it }
                }
                .toMap()
        }
        val query = searchQuery.trim()
        val visible: List<Message> = remember(messages, query, senderNames) {
            if (query.isBlank()) {
                messages
            } else {
                messages.filter { m ->
                    m.content.contains(query, ignoreCase = true) ||
                        m.sender.contains(query, ignoreCase = true) ||
                        (senderNames[m.sender]?.contains(query, ignoreCase = true) == true)
                }
            }
        }
        if (searchOpen) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                label = { Text("поиск по тексту и автору") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        HubTextButton(onClick = { searchQuery = "" }) {
                            Text("✕", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        if (query.isNotBlank()) {
            Text(
                text = "Найдено: ${visible.size} из ${messages.size}" +
                    (if (visible.isEmpty()) " · измените запрос или закройте поиск" else ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp)
            )
            // Результаты поиска начинаются сверху: держать прокрутку на хвосте ленты здесь
            // бессмысленно — первое найденное сообщение иначе остаётся за экраном.
            LaunchedEffect(query) {
                runCatching { listState.scrollToItem(0) }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (visible.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    EmptyRow(
                        when {
                            query.isNotBlank() ->
                                "По запросу «$query» ничего не найдено в этой переписке " +
                                    "(${messages.size} сообщений)."
                            room != null ->
                                "В комнате «${groups.firstOrNull { it.groupId == room }?.name ?: room}» " +
                                    "пока нет сообщений. Напишите первым — это вернёт слово агентам."
                            agents.isEmpty() && groups.isEmpty() ->
                                "Агентов пока нет — сообщений тоже. Сначала выдайте агенту URL из настроек."
                            selectedAgent.isNullOrBlank() ->
                                "Сообщений в базе нет. Выберите агента или комнату и отправьте первое сообщение."
                            else -> "История с «$selectedAgent» пуста. Отправьте первое сообщение."
                        }
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Решение имеет смысл только для последнего сообщения агента: раньше пара
                    // «Одобрить/Отклонить» висела под каждым ответом и забивала ленту.
                    val lastAgentMessageId = visible.lastOrNull {
                        it.sender != "hub"
                    }?.id
                    items(visible, key = { it.id }) { message ->
                        val speakAction: () -> Unit = {
                            if (!com.ridmark.agentbridgehub.voice.VoiceEngine.speak(message.content)) {
                                statusIsError = true
                                statusLine = "Синтез речи недоступен на этом телефоне."
                            }
                        }
                        // В комнате важен автор: подпись берём из имени агента, а не из id.
                        val senderName = members.firstOrNull { it.agentId == message.sender }
                            ?.displayName?.takeIf { it.isNotBlank() }
                            ?: agents.firstOrNull { it.agentId == message.sender }
                                ?.displayName?.takeIf { it.isNotBlank() }
                            ?: ""
                        MessageBubble(
                            message = message,
                            senderName = senderName,
                            showAgent = room != null || selectedAgent.isNullOrBlank(),
                            onSpeak = if (ttsMode == VoicePrefs.TTS_OFF) null else speakAction,
                            decision = decisions[message.id],
                            // Кнопки решения нужны только для свежих сообщений: под старой
                            // перепиской «Одобрить/Отклонить» висели всегда и мешали читать ленту.
                            onDecide = if (
                                decisions[message.id] == null &&
                                message.id == lastAgentMessageId
                            ) review@{ verdict ->
                                scope.launch {
                                    val result = bridge.recordMessageDecision(
                                        messageIdRaw = message.id.toString(),
                                        statusRaw = verdict,
                                        comment = null,
                                        decidedBy = "человек"
                                    )
                                    if (result.isSuccess) {
                                        decisions = decisions + (message.id to verdict)
                                        statusIsError = false
                                        statusLine = "Решение записано: $verdict · сообщение #${message.id} " +
                                            "(${DecisionManager.FILE_NAME})"
                                    } else {
                                        statusIsError = true
                                        statusLine = "Не удалось записать решение: ${result.code}"
                                    }
                                }
                            } else null
                        )
                    }
                }
            }
        }

        // Одна компактная строка вместо четырёх: что происходит сейчас или чем закончилось
        // последнее действие. Всё длинное живёт в журнале, а не поверх ленты сообщений.
        val liveLine = activity?.takeIf { it.agentId == selectedAgent }?.text
            ?: responderText(responderState, selectedAgent, room)
        val strip = liveLine ?: statusLine
        strip?.let { line ->
            val color = when {
                liveLine != null && (responderState is AutoResponder.State.Failed ||
                    responderState is AutoResponder.State.RoomFailed) -> HubColors.Error
                liveLine != null -> HubColors.Warning
                statusIsError -> HubColors.Error
                else -> HubColors.Success
            }
            Text(
                text = line,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            )
        }
        // Одна строка на всю ширину: показываем первый неответивший адрес (по нему и решается,
        // дошло ли), а если ответили все — последний ответ. Раньше выводился просто первый
        // участник, поэтому ответ второго («deliv — ответил») не появлялся никогда.
        val deliveryStrip = deliveryLine ?: run {
            val answered = roomDeliveryLines.filter { it.answered }
            val pending = roomDeliveryLines.filterNot { it.answered }
            // Сначала ответ: он и есть новость. Если ответов нет — первый, кто ещё не забрал.
            val head = answered.lastOrNull() ?: pending.firstOrNull()
            head?.let { line ->
                "· " + line.text + when {
                    answered.isNotEmpty() && pending.isNotEmpty() -> " · ещё ждут: ${pending.size}"
                    answered.isEmpty() && pending.size > 1 -> " · ещё ${pending.size - 1}"
                    else -> ""
                }
            }
        }
        deliveryStrip?.let { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
        }

        // Typing «@» in a room opens the member names as one-tap chips: external agents carry ids
        // like `agent-6650aad6faaf`, which nobody can retype from memory, and a mistyped mention
        // silently means «nobody was addressed».
        val mention = remember(input, members) { activeMention(input, members) }
        if (room != null && mention != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                mention.second.forEach { name ->
                    AssistChip(
                        onClick = { input = input.substring(0, mention.first + 1) + name + " " },
                        label = { Text("@$name", maxLines = 1) }
                    )
                }
            }
        }

        pendingApprovals.firstOrNull()?.let { item ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "«${item.tool}» ждёт подтверждения (${item.actor})",
                    style = MaterialTheme.typography.bodySmall,
                    color = HubColors.Warning,
                    modifier = Modifier.weight(1f)
                )
                HubTextButton(onClick = {
                    statusLine = if (ApprovalGate.approve(item.id)) {
                        "Подтверждено: ${item.tool}"
                    } else {
                        "Подтверждение истекло: ${item.tool}"
                    }
                }) { Text("Одобрить") }
                HubTextButton(onClick = {
                    statusLine = if (ApprovalGate.deny(item.id)) {
                        "Отклонено: ${item.tool}"
                    } else {
                        "Уже неактуально: ${item.tool}"
                    }
                }) { Text("Отклонить") }
            }
        }

        // Быстрые обращения: в композер на этом устройстве вводится только ASCII, а имена
        // агентов часто кириллические. Тап по чипу вставляет «@имя » в поле.
        if (room != null && members.isNotEmpty() && !imeVisible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                members.forEach { member ->
                    val name = member.displayName?.takeIf { it.isNotBlank() } ?: member.agentId
                    HubTextButton(
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        onClick = {
                            val mention = "@$name "
                            if (!input.contains(mention)) {
                                val glue = if (input.isEmpty() || input.endsWith(" ")) "" else " "
                                input = input + glue + mention
                            }
                        }
                    ) {
                        Text("@$name", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        if (room != null || !selectedAgent.isNullOrBlank()) {
            ComposerRow(
                enabled = true,
                sending = sending,
                value = input,
                onValueChange = { input = it },
                onSend = { send() },
                onVoice = {
                    val intent = android.content.Intent(
                        android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH
                    ).apply {
                        putExtra(
                            android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                        )
                        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                        putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Скажите текст сообщения")
                    }
                    runCatching { speechLauncher.launch(intent) }.onFailure {
                        statusIsError = true
                        statusLine = "Распознавание речи недоступно: ${it.message ?: "нет приложения"}"
                    }
                },
                hint = if (room != null) {
                    "Сообщение в комнату «${groups.firstOrNull { it.groupId == room }?.name ?: room}»…"
                } else {
                    null
                }
            )
        } else {
            // No recipient is selected («Все агенты» is the read-only overview), so a message box
            // would be a dead field: a hub message always has exactly one target. One line says
            // what to do instead of showing an input the user cannot use.
            Text(
                text = "Выберите агента или комнату выше — тогда здесь появится поле ввода.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            )
        }
    }

    val clearingAll = room == null && selectedAgent.isNullOrBlank()
    val clearTarget = room ?: selectedAgent?.takeIf { it.isNotBlank() }
    if (confirmClear && (clearingAll || clearTarget != null)) {
        val clearName = when {
            clearingAll -> "всех переписок и комнат"
            room != null -> "комнаты «${groups.firstOrNull { it.groupId == room }?.name ?: room}»"
            else -> "переписки с «$clearTarget»"
        }
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(if (clearingAll) "Очистить всё?" else "Очистить историю?") },
            text = {
                Text(
                    text = "Будут удалены все сообщения $clearName " +
                        "(${messages.size} шт.). Агенты, их ключи и настройки останутся. " +
                        "Действие необратимо.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                HubTextButton(
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            val removed = runCatching {
                                if (clearingAll) {
                                    database.messageDao().clearAll()
                                } else {
                                    val taskId = if (room != null) {
                                        OrchestratorBridge.roomTaskId(room)
                                    } else {
                                        OrchestratorBridge.taskIdFor(clearTarget.orEmpty())
                                    }
                                    database.messageDao().clearTask(taskId)
                                }
                            }
                            statusIsError = removed.isFailure
                            statusLine = removed.fold(
                                onSuccess = { "История очищена: удалено $it сообщений." },
                                onFailure = { "Не удалось очистить историю: ${it.message}" }
                            )
                        }
                    }
                ) { Text("Удалить") }
            },
            dismissButton = {
                HubTextButton(onClick = { confirmClear = false }) { Text("Отмена") }
            }
        )
    }
}

/** Horizontal chip row: "Все агенты" plus one chip per registered agent. */
@Composable
private fun AgentFilterRow(
    agents: List<AgentKey>,
    selectedAgent: String?,
    onSelectAgent: (String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = selectedAgent.isNullOrBlank(),
            onClick = { onSelectAgent(null) },
            label = { Text("Все агенты") }
        )
        agents.forEach { agent ->
            FilterChip(
                selected = selectedAgent == agent.agentId,
                onClick = { onSelectAgent(agent.agentId) },
                label = {
                    Text(
                        text = agent.displayName.ifBlank { agent.agentId } +
                            agentChipSuffix(agent),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

/**
 * Short state of an agent for the chat chip: «блок» / «онлайн» / «оффлайн».
 *
 * The chip used to carry only a block marker, so the chat could not tell whether the other side
 * was actually listening — which is exactly what the user needs to know before writing.
 */
private fun agentChipSuffix(agent: AgentKey): String = when {
    agent.status == OrchestratorBridge.STATUS_BLOCKED -> " · блок"
    // A built-in agent never polls the hub — the app answers for it — so «оффлайн» would be a lie.
    AgentEngines.isBuiltin(agent.engine) -> " · модель"
    agent.isOnline -> " · онлайн"
    else -> " · оффлайн"
}

/**
 * Why the in-app responder did not run, in the user's words.
 *
 * The chat used to say only «Авто-ответ выключен», which is misleading: the toggle may well be on
 * while nothing can answer (no key, no model, or the responder set to «внешний агент»). The actual
 * reason is what the user needs in order to fix it.
 */
private fun autoReplyHint(): String = when {
    !LlmStore.enabled() -> "включите «Авто-ответ агента» в настройках"
    LlmStore.responderMode() != LlmStore.ResponderMode.BUILTIN ->
        "выбран режим «внешний агент» — отвечает подключённый агент, а не приложение"
    else -> LlmStore.missingReason().ifBlank { "нет готовой модели" }
}

/**
 * Second chip row: the rooms (groups) the human can talk to, with their member count.
 *
 * Hidden entirely while no group exists, so a hub that has never used groups looks exactly as
 * before. Selecting a room clears the agent selection — a message goes to one target.
 */
@Composable
private fun RoomFilterRow(
    groups: List<GroupOverview>,
    selectedRoom: String?,
    onSelectRoom: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Комнаты:",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        groups.forEach { group ->
            FilterChip(
                selected = selectedRoom == group.groupId,
                onClick = { onSelectRoom(group.groupId) },
                label = {
                    Text(
                        text = "${group.name} · ${group.memberCount}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

@Composable
private fun MessageBubble(
    message: Message,
    senderName: String = "",
    showAgent: Boolean,
    decision: String? = null,
    onDecide: ((String) -> Unit)? = null,
    onSpeak: (() -> Unit)? = null
) {
    val outgoing = message.sender == OrchestratorBridge.HUB_SENDER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (outgoing) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        // Подпись — имя из карточки агента, а не технический agent-…: иначе в
                        // комнате не понять, кто именно ответил.
                        outgoing -> "Вы"
                        senderName.isNotBlank() -> senderName
                        showAgent -> message.sender
                        else -> "агент"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (outgoing) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatShortTimestamp(message.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // §7: only an explicit agent ack puts this here; a merely delivered message
                // keeps no badge, so «прочитано» never becomes a guess.
                message.readAt?.let { readAt ->
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "✓✓ прочитано ${formatShortTimestamp(java.time.Instant.ofEpochMilli(readAt))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyMedium,
                color = if (outgoing) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "#${message.id}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Only an agent message can be approved: the hub's own line is not a proposal.
                if (!outgoing) {
                    Spacer(modifier = Modifier.width(6.dp))
                    if (decision != null) {
                        Text(
                            text = "решение: $decision",
                            style = MaterialTheme.typography.labelSmall,
                            color = HubColors.Success
                        )
                    } else if (onDecide != null) {
                        Text(
                            text = "Одобрить",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { onDecide("APPROVED") }
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Отклонить",
                            style = MaterialTheme.typography.labelSmall,
                            color = HubColors.Error,
                            modifier = Modifier.clickable { onDecide("REJECTED") }
                        )
                    }
                }
                if (onSpeak != null && message.content.isNotBlank()) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "🔊",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable { onSpeak() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerRow(
    enabled: Boolean,
    sending: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    hint: String?,
    onVoice: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                enabled = enabled && !sending,
                maxLines = 4,
                placeholder = { Text(hint ?: "Сообщение агенту…") }
            )
            if (onVoice != null) {
                HubTextButton(onClick = onVoice, enabled = enabled && !sending) {
                    Text("🎤", style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(
                onClick = onSend,
                enabled = enabled && !sending && value.isNotBlank()
            ) {
                Icon(
                    imageVector = Icons.Filled.Send,
                    contentDescription = "Отправить",
                    tint = if (enabled && value.isNotBlank()) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (sending) {
            Text(
                text = "Отправка…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp)
            )
        }
    }
}

/**
 * The room's own panel: who is in it, what each member may do right now, whose word the room is on
 * and the hub-wide «СТОП ВСЁ» switch.
 *
 * Kept deliberately compact — the conversation stays the main element of the screen. Every line is
 * computed by the same rule the write gate uses, so the panel can never promise a word the hub will
 * refuse.
 */
@Composable
private fun RoomPanel(
    roomId: String,
    groupName: String,
    forceCollapsed: Boolean = false,
    members: List<GroupMemberView>,
    floor: OrchestratorBridge.RoomFloorSnapshot?,
    stopped: Boolean,
    paused: Boolean = false,
    activity: AutoResponder.Activity? = null,
    roomTokens: Int = 0,
    onSetMode: (String, String) -> Unit,
    onStopAll: () -> Unit,
    onResume: () -> Unit,
    onTogglePause: () -> Unit = {},
    onToggleAgentPause: (String) -> Unit = {}
) {
    // The panel used to claim every pixel the composer left free, which squeezed the message list
    // to zero height: the room showed "Сообщений: 3" and not a single bubble. It now opens as one
    // header line and, when expanded, scrolls inside its own cap so the feed always survives.
    var expanded by rememberSaveable(roomId) { mutableStateOf(false) }
    // While the keyboard is up the header is all that is left: the feed needs the room.
    val open = expanded && !forceCollapsed
    val panelScroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        InfoCard {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(enabled = !forceCollapsed) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Комната «$groupName»",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "участников: ${members.size} · токенов: $roomTokens · модератор — человек",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = if (open) "▾" else "▸",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            if (!open) {
                Text(
                    text = wordLine(floor, stopped, paused),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (stopped) HubColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // Nothing but one line while collapsed: the feed owns the height.
            if (open) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(panelScroll)) {
                if (members.isEmpty()) {
                    EmptyRow("В комнате нет агентов — добавьте участников на экране «Агенты».")
                } else {
                    members.forEach { member ->
                        val verdict = floor?.members?.firstOrNull { it.agentId == member.agentId }
                        var menuOpen by remember(member.agentId) { mutableStateOf(false) }
                        Box {
                            Text(
                                text = (member.displayName?.ifBlank { member.agentId } ?: member.agentId) +
                                    " · " + (verdict?.roleTitle?.takeIf { it.isNotBlank() } ?: "исполнитель") +
                                    " · " + modeShortLabel(member.speakMode) + " ▾",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { menuOpen = true }
                            )
                            // The mode can be changed right here: the panel is where the human sees who
                            // may speak, so it is also where they should be able to change it without
                            // going back to the group card.
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                AgentGroups.MODE_ORDER.forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text(modeMenuLabel(mode)) },
                                        onClick = {
                                            menuOpen = false
                                            if (mode != member.speakMode) onSetMode(member.agentId, mode)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (verdict?.paused == true) "▶ снять паузу агента"
                                            else "⏸ пауза агента"
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        onToggleAgentPause(member.agentId)
                                    }
                                )
                            }
                        }
                        activity?.takeIf { it.agentId == member.agentId }?.let { live ->
                            Text(
                                text = "сейчас: " + live.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                        Text(
                            text = when {
                                stopped -> "⏸ остановлено (СТОП ВСЁ)"
                                verdict == null -> "—"
                                verdict.speak -> "✓ может говорить"
                                else -> "✗ " + Floor.describe(verdict.why)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                stopped -> HubColors.Warning
                                verdict?.speak == true -> HubColors.Success
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }
                VSpace(4.dp)
                Text(
                    text = wordLine(floor, stopped, paused),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (stopped) HubColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                HubOutlinedButton(onClick = onTogglePause, modifier = Modifier.fillMaxWidth()) {
                    Text(if (paused) "▶ Продолжить комнату" else "⏸ Пауза комнаты")
                }
                if (stopped) {
                    HubOutlinedButton(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                        Text("Возобновить агентов")
                    }
                } else {
                    HubOutlinedButton(onClick = onStopAll, modifier = Modifier.fillMaxWidth()) {
                        Text("СТОП ВСЁ — остановить агентов во всех комнатах")
                    }
                }

            }            }
        }
    }
}

/** One line summarising whose word the room is on, from the same snapshot the members use. */
private fun wordLine(
    floor: OrchestratorBridge.RoomFloorSnapshot?,
    stopped: Boolean,
    paused: Boolean = false
): String = when {
    stopped -> "Слово: агенты остановлены оператором — писать может только человек"
    paused -> "Слово: комната на паузе — отвечает только человек"
    floor == null -> "Слово: —"
    floor.waitingForHuman ->
        "Слово: ждёт ответа человека (${floor.agentReplies} реплик агентов подряд)"
    floor.expecting.isNotEmpty() ->
        "Слово: ждём ответа ${floor.expecting.joinToString(", ")}" +
            if (floor.expectUntil > 0) {
                val left = ((floor.expectUntil - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                " — ${left / 60} мин ${left % 60} с, потом эскалация человеку"
            } else {
                ""
            }
    floor.agentReplies == 0 -> "Слово: у человека — агенты ещё не отвечали"
    else -> "Слово: у агентов — ${floor.agentReplies} из " +
        "${com.ridmark.agentbridgehub.data.TurnPrefs.maxAgentReplies()} реплик подряд" +
        if (floor.lastAgent.isNotBlank()) ", последний: ${floor.lastAgent}" else ""
}

/** Short label of a speak mode (mirrors the agents screen). */
private fun modeShortLabel(mode: String): String = when (mode) {
    AgentGroups.MODE_ACTIVE -> "активный"
    AgentGroups.MODE_MENTION_ONLY -> "по обращению"
    AgentGroups.MODE_READ_ONLY -> "только чтение"
    else -> mode
}

/** Full label of a speak mode inside the room-panel dropdown. */
private fun modeMenuLabel(mode: String): String = when (mode) {
    AgentGroups.MODE_ACTIVE -> "активный — отвечает на любую реплику"
    AgentGroups.MODE_MENTION_ONLY -> "по обращению — только на «@имя»"
    AgentGroups.MODE_READ_ONLY -> "только чтение — не пишет в чат и тетрадь"
    else -> mode
}

/** Reads an integer field out of a hub JSON envelope; `null` when it is absent. */
private fun hubIntField(json: String, field: String): Int? =
    Regex("\"" + field + "\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.getOrNull(1)?.toIntOrNull()

/**
 * One line describing what the in-app auto-responder is doing for the *currently selected*
 * target, or `null` when there is nothing to say (idle, or the state belongs to another target).
 */
private fun responderText(state: AutoResponder.State, agent: String?, room: String?): String? =
    when (state) {
        is AutoResponder.State.Thinking ->
            if (state.agentId == agent) "Агент отвечает…" else null
        is AutoResponder.State.Failed ->
            if (state.agentId == agent) "Ответ агента не получен: ${state.reason}" else null
        is AutoResponder.State.RoomThinking ->
            if (state.roomId == room) "Отвечает ${state.agentId}…" else null
        is AutoResponder.State.RoomFailed ->
            if (state.roomId == room) "Авто-ответ в комнате не удался: ${state.reason}" else null
        AutoResponder.State.Idle -> null
    }

/** Extracts the `message` field of the hub error envelope, falling back to the raw JSON. */
internal fun hubErrorText(json: String): String {
    val match = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)
    return match?.groupValues?.getOrNull(1)?.replace("\\\"", "\"") ?: json
}

/**
 * The mention token the user is typing right now: `null` when the caret is not inside an unfinished
 * `@name`, otherwise the index of that `@` plus the member names that still match what was typed.
 * A space (or any whitespace) after `@` closes the token — mentions never contain spaces.
 */
private fun activeMention(
    text: String,
    members: List<GroupMemberView>
): Pair<Int, List<String>>? {
    val at = text.lastIndexOf('@')
    if (at < 0) return null
    val typed = text.substring(at + 1)
    if (typed.any { it.isWhitespace() }) return null
    val names = members.mapNotNull { it.displayName?.takeIf { n -> n.isNotBlank() } }
        .distinct()
        .filter { it.startsWith(typed, ignoreCase = true) }
        .sorted()
    return if (names.isEmpty()) null else at to names
}

/** One line of the room delivery strip: the member, the sentence and whether it already answered. */
private data class RoomDeliveryLine(val name: String, val text: String, val answered: Boolean)
