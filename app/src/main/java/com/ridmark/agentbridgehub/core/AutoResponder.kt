package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.core.tools.AgentRuntime
import com.ridmark.agentbridgehub.core.tools.ToolContext
import com.ridmark.agentbridgehub.core.tools.ToolRegistry
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.data.ToolsPrefs
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.network.ChatMessage
import com.ridmark.agentbridgehub.network.ChatRequest
import com.ridmark.agentbridgehub.network.HttpClientFactory
import com.ridmark.agentbridgehub.network.LlmClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional in-app answering agent ("Mode A").
 *
 * Until now the hub only *stored* the messages written in the chat: answering required a client
 * on the other side (something polling `/poll` or `/sse`). This object closes that gap inside the
 * app — after a hub-authored message it asks the configured LLM for a reply and stores it as a
 * message authored by the agent, so the conversation answers itself.
 *
 * The HTTP call runs on a process-wide scope, so navigating away from the chat (or turning the
 * screen off) does not cancel a reply that is already in flight. Failures are surfaced through
 * [state] instead of being thrown into the UI — a broken provider key must not crash anything.
 */
object AutoResponder {

    /** What the chat screen shows next to the composer while a reply is being produced. */
    sealed interface State {
        data object Idle : State
        data class Thinking(val agentId: String) : State
        data class Failed(val agentId: String, val reason: String) : State

        /** The responder is answering as one member of a room (Commit 33). */
        data class RoomThinking(val roomId: String, val agentId: String) : State

        /** A room round stopped with an error; the room panel shows [reason] verbatim. */
        data class RoomFailed(val roomId: String, val reason: String) : State
    }

    /**
     * How much of the conversation is sent to the provider.
     *
     * Public so the chat screen can say it out loud: a long stored history costs nothing extra,
     * because only this many messages ever reach the model.
     */
    const val HISTORY_LIMIT = 20

    /**
     * One provider answer with the token usage it reported.
     *
     * The usage is carried together with the text so the caller can store both in one message:
     * `total_tokens` may be absent (some OpenAI-compatible servers omit `usage`), in which case
     * every field stays 0 and the UI shows "не измерено" instead of inventing a number.
     */
    data class Answer(
        val text: String,
        val promptTokens: Int = 0,
        val completionTokens: Int = 0,
        val totalTokens: Int = 0
    )

    /**
     * Output budget used when a caller does not pass one (the provider screen always passes the
     * provider's own value — a reasoning model needs far more than a chat model).
     */
    private const val MAX_TOKENS = LlmStore.DEFAULT_MAX_TOKENS

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Agents with a reply in flight, so a double tap cannot start two parallel completions. */
    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Rooms with a round in flight — a second human message must not start a parallel round. */
    private val roomsInFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val _state = MutableStateFlow<State>(State.Idle)

    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * What the agent is doing *right now* inside a turn — «вызывает fs.write», «выполняет
     * shell.exec». Cleared in `finally`, so a stale line can never survive the turn.
     */
    data class Activity(val agentId: String, val text: String)

    /** Live tool progress of the answering agent, or `null` when no tool is running. */
    val activity = MutableStateFlow<Activity?>(null)

    /** Clears a previous failure / stale spinner (e.g. when the user switches agent). */
    fun reset() {
        _state.value = State.Idle
    }

    /**
     * Produces and stores one reply of [agentId] to the current conversation.
     *
     * Returns immediately; the result appears in [state] and, on success, as a new message in
     * Room (which is what the chat screen already observes).
     */
    fun reply(agentId: String, bridge: OrchestratorBridge) {
        if (agentId.isBlank()) return
        // Пауза агента (Ф4.2) — решение человека, а не сбой: ответ не запрашивается вовсе.
        if (com.ridmark.agentbridgehub.data.RoomPrefs.isAgentPaused(agentId)) {
            _state.value = State.Failed(agentId, "агент на паузе — снимите паузу в комнате или в чате")
            return
        }
        if (!inFlight.add(agentId)) return
        scope.launch {
            _state.value = State.Thinking(agentId)
            try {
                val history = bridge.conversation(agentId, HISTORY_LIMIT)
                if (history.isEmpty()) {
                    throw IllegalStateException("в истории нет сообщений — отвечать не на что")
                }
                val answer = completeWithFallback(bridge, agentId) { config -> oneOnOneMessages(config, history) }
                val stored = bridge.postAgentReply(
                    agentKey = agentId,
                    content = answer.text,
                    promptTokens = answer.promptTokens,
                    completionTokens = answer.completionTokens,
                    totalTokens = answer.totalTokens
                )
                if (!stored.isSuccess) {
                    throw IllegalStateException("ответ получен, но не сохранён (HTTP ${stored.code})")
                }
                _state.value = State.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                HubLog.error("llm", "Авто-ответ $agentId не удался: ${t.message ?: t.javaClass.simpleName}")
                _state.value = State.Failed(agentId, t.message ?: t.javaClass.simpleName)
            } finally {
                inFlight.remove(agentId)
            }
        }
    }

    /**
     * Answers in a room, as each member that currently holds the word (Commit 33).
     *
     * The room's own rule decides who may answer and when to stop: the floor is re-read before
     * every reply, and once [Floor.MAX_AGENT_REPLIES] agent messages have gone through in a row the
     * floor flips to «waiting for the human» and no member has `speak == true` any more. The loop
     * is therefore bounded by that same constant — the app cannot start an endless agent-to-agent
     * conversation, and one human message costs at most that many provider requests. A hub-wide
     * «СТОП ВСЁ» stops the round immediately (the snapshot reports `stopped`).
     *
     * Returns immediately; the replies appear in Room, which the room feed already observes.
     */
    fun replyToRoom(groupId: String, bridge: OrchestratorBridge) {
        if (groupId.isBlank()) return
        if (!roomsInFlight.add(groupId)) return
        scope.launch {
            try {
                val roomName = bridge.groupName(groupId)
                var replies = 0
                val turnCap = com.ridmark.agentbridgehub.data.TurnPrefs.maxAgentReplies()
                while (replies < turnCap) {
                    val floor = bridge.roomFloorSnapshot(groupId)
                    // Пауза комнаты останавливает раунд так же, как общий «СТОП ВСЁ», но
                    // остальные комнаты продолжают работать.
                    if (floor.stopped || floor.paused) break
                    // Внешний агент отвечает сам, через свой клиент: приложение не имеет права
                    // подставлять за него собственный ответ. Встроенных вычисляем заранее —
                    // agentEngine приостанавливающая, внутрь firstOrNull её не позвать.
                    val builtin = floor.members.associate { member ->
                        member.agentId to AgentEngines.isBuiltin(bridge.agentEngine(member.agentId))
                    }
                    val speaker = floor.members.firstOrNull {
                        it.speak && builtin[it.agentId] == true
                    } ?: break
                    _state.value = State.RoomThinking(groupId, speaker.agentId)
                    val history = bridge.roomConversation(groupId, HISTORY_LIMIT)
                    if (history.isEmpty()) break
                    val answer = completeWithFallback(bridge, speaker.agentId) { config ->
                        roomMessages(
                            config = config,
                            history = history,
                            speakerId = speaker.agentId,
                            speakerName = speaker.displayName.ifBlank { speaker.agentId },
                            speakerRole = speaker.roleTitle,
                            roomName = roomName,
                            members = floor.members.map { member ->
                                member.displayName.ifBlank { member.agentId } +
                                    " (" + member.roleTitle + ")"
                            }
                        )
                    }
                    val stored = bridge.postToRoom(
                        groupId = groupId,
                        content = answer.text,
                        sender = speaker.agentId,
                        human = false,
                        promptTokens = answer.promptTokens,
                        completionTokens = answer.completionTokens,
                        totalTokens = answer.totalTokens
                    )
                    if (!stored.isSuccess) {
                        throw IllegalStateException(
                            "ответ получен, но не сохранён (HTTP ${stored.code})"
                        )
                    }
                    replies++
                }
                _state.value = State.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                HubLog.error("llm", "Авто-ответ в комнате $groupId не удался: ${t.message ?: t.javaClass.simpleName}")
                _state.value = State.RoomFailed(groupId, t.message ?: t.javaClass.simpleName)
            } finally {
                roomsInFlight.remove(groupId)
            }
        }
    }

    /**
     * One tiny request used by the «Проверить» button in the settings, so the user can validate a
     * key without sending a chat message. Throws with the provider message on failure.
     */
    suspend fun testConnection(): String {
        val config = LlmStore.responderConfigs().firstOrNull()
            ?: throw IllegalStateException("не настроено: ${LlmStore.missingReason()}")
        return testConnection(
            baseUrl = config.baseUrl,
            model = config.model,
            apiKey = config.apiKey,
            maxTokens = config.maxTokens,
            temperature = config.temperature,
            reasoning = config.reasoning
        )
    }

    /**
     * Same probe, for a provider the user is still editing: the provider screen can validate an
     * address/model/key before they are saved and made active, which is the only way the "test"
     * button can be useful while filling the form in.
     *
     * The model settings are passed through as well, so the probe fails exactly where a real reply
     * would fail — a reasoning model given too small a budget answers with `content: null`.
     */
    suspend fun testConnection(
        baseUrl: String,
        model: String,
        apiKey: String,
        maxTokens: Int = MAX_TOKENS,
        temperature: Double = LlmStore.DEFAULT_TEMPERATURE,
        reasoning: String = "",
        protocol: String = "openai"
    ): String {
        if (baseUrl.isBlank()) throw IllegalStateException("не задан адрес провайдера")
        if (model.isBlank()) throw IllegalStateException("не задана модель")
        val client = HttpClientFactory.create()
        return try {
            val response = LlmClient.create(
                providerId = "probe",
                baseUrl = baseUrl,
                apiKey = apiKey,
                authType = "bearer",
                httpClient = client,
                protocol = protocol
            ).chat(
                ChatRequest(
                    model = model,
                    messages = listOf(ChatMessage("user", "Ответь одним словом: работает")),
                    temperature = temperature,
                    maxTokens = maxTokens,
                    reasoningEffort = reasoning.ifBlank { null }
                )
            )
            val choice = response.choices?.firstOrNull()
            choice?.message?.content?.trim().orEmpty()
                .ifBlank { "(провайдер вернул пустой ответ)" + emptyAnswerReason(choice?.message) }
        } finally {
            client.close()
        }
    }

    /**
     * Model ids offered by the configured provider (`GET /models`), sorted and de-duplicated.
     *
     * Used by the «Выбрать модель» picker so the user never has to guess an id. The list is
     * provider-specific (OpenRouter returns several hundred), so the UI filters it. Needs the
     * saved configuration; throws with a readable message otherwise.
     */
    suspend fun listModels(): List<String> {
        val config = LlmStore.config()
            ?: throw IllegalStateException("не настроено: ${LlmStore.missingReason()}")
        return listModels(config.baseUrl, config.apiKey)
    }

    /** Same list, for a provider the user is still editing (not saved or active yet). */
    suspend fun listModels(baseUrl: String, apiKey: String, protocol: String = "openai"): List<String> {
        if (baseUrl.isBlank()) throw IllegalStateException("не задан адрес провайдера")
        val client = HttpClientFactory.create()
        return try {
            LlmClient.create(
                providerId = "probe",
                baseUrl = baseUrl,
                apiKey = apiKey,
                authType = "bearer",
                httpClient = client,
                protocol = protocol
            )
                .listModels()
                .map { it.id }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        } finally {
            client.close()
        }
    }

    /**
     * One completion over every account the responder is allowed to use, in order.
     *
     * A group may hold several keys of the same provider (or accounts of different providers), and
     * a dead key must not take the responder down with it: the next account is tried, and only
     * when every one of them failed is the last error reported. The message list is rebuilt per
     * account because it carries that account's system prompt.
     */
    private suspend fun completeWithFallback(
        bridge: OrchestratorBridge,
        agentId: String,
        messages: (LlmStore.Config) -> List<ChatMessage>
    ): Answer {
        val configs = configsFor(bridge, agentId)
        if (configs.isEmpty()) {
            throw IllegalStateException("авто-ответ не настроен: ${LlmStore.missingReason()}")
        }
        var last: Throwable? = null
        configs.forEach { config ->
            try {
                return complete(bridge, agentId, config, messages(config))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                last = t
                com.ridmark.agentbridgehub.core.KeyUsageJournal.recordFail(config.providerId, t.message ?: t.toString())
            }
        }
        throw last ?: IllegalStateException("ни один аккаунт не ответил")
    }

    /**
     * One completion for an already-built message list; shared by the 1-on-1 and the room path.
     */
    /**
     * Configurations an agent may answer with.
     *
     * A `BUILTIN` agent answers through the provider it is bound to — that is exactly what lets a
     * cloud model of this app be an ordinary chat participant. When the binding is missing or
     * incomplete (no key, no model) it falls back to the active model/group, so an agent never goes
     * silent because of a half-set binding. An `EXTERNAL` agent keeps the old behaviour.
     */
    private suspend fun configsFor(
        bridge: OrchestratorBridge,
        agentId: String
    ): List<LlmStore.Config> {
        if (AgentEngines.isBuiltin(bridge.agentEngine(agentId))) {
            val bound = LlmStore.configOfId(bridge.agentProviderId(agentId))
            if (bound != null) return listOf(bound)
        }
        return LlmStore.responderConfigs()
    }

    private suspend fun complete(
        bridge: OrchestratorBridge,
        agentId: String,
        config: LlmStore.Config,
        messages: List<ChatMessage>
    ): Answer {
        val client = HttpClientFactory.create()
        return try {
            val api = LlmClient.create(config, client)
            if (ToolsPrefs.enabled() && ToolRegistry.specs.isNotEmpty()) {
                // Ф1: the agent may act. The loop is bounded, journals every call and stops on
                // «СТОП ВСЁ»; a provider that rejects tools fails here and is retried without them
                // below, so turning tools on can never make an otherwise working chat silent.
                val context = ToolContext(
                    bridge = bridge,
                    actor = agentId,
                    projectId = bridge.agentRecord(agentId)?.projectId.orEmpty()
                )
                try {
                    val turn = AgentRuntime.run(
                        config = config,
                        messages = messages,
                        context = context,
                        chat = { request -> api.chat(request) },
                        onStatus = { activity.value = Activity(agentId, it) },
                        isCancelled = { TurnManager.isStopped() }
                    )
                    com.ridmark.agentbridgehub.core.KeyUsageJournal.recordOk(
                        config.providerId, turn.promptTokens.toLong(), turn.completionTokens.toLong()
                    )
                    return Answer(
                        text = turn.text,
                        promptTokens = turn.promptTokens,
                        completionTokens = turn.completionTokens,
                        totalTokens = turn.totalTokens
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    HubLog.warn("llm", "инструменты недоступны, повтор без tools: ${e.message}")
                } finally {
                    activity.value = null
                }
            }
            val response = api.chat(
                ChatRequest(
                    model = config.model,
                    messages = messages,
                    temperature = config.temperature,
                    maxTokens = config.maxTokens,
                    reasoningEffort = config.reasoning.ifBlank { null }
                )
            )
            val choice = response.choices?.firstOrNull()
            val text = choice?.message?.content?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("провайдер вернул пустой ответ" + emptyAnswerReason(choice?.message))
            // Some OpenAI-compatible servers omit `usage`; then the answer simply carries no
            // measurement and the UI reports it as such instead of showing a zero that looks real.
            val usage = response.usage
            com.ridmark.agentbridgehub.core.KeyUsageJournal.recordOk(
                config.providerId,
                (usage?.promptTokens ?: 0).toLong(),
                (usage?.completionTokens ?: 0).toLong()
            )
            Answer(
                text = text,
                promptTokens = usage?.promptTokens ?: 0,
                completionTokens = usage?.completionTokens ?: 0,
                totalTokens = usage?.totalTokens ?: 0
            )
        } finally {
            client.close()
        }
    }

    /** 1-on-1: everything written in the app is the user, everything else is the agent. */
    private fun oneOnOneMessages(config: LlmStore.Config, history: List<Message>): List<ChatMessage> =
        buildList {
            add(ChatMessage("system", AgentPrompt.compose(config.systemPrompt)))
            history.forEach { message ->
                val role = if (message.sender == OrchestratorBridge.HUB_SENDER) "user" else "assistant"
                add(ChatMessage(role, message.content))
            }
        }

    /**
     * Room: the speaker's own messages are `assistant`, every other voice — the human and the other
     * agents — is `user` and carries the name of whoever said it, so the model can tell the
     * participants apart instead of answering one anonymous thread.
     */
    private fun roomMessages(
        config: LlmStore.Config,
        history: List<Message>,
        speakerId: String,
        speakerName: String,
        speakerRole: String,
        roomName: String,
        members: List<String>
    ): List<ChatMessage> = buildList {
        add(
            ChatMessage(
                "system",
                AgentPrompt.compose(
                    persona = config.systemPrompt,
                    extra = "Ты — агент «$speakerName» (id $speakerId), роль: " +
                        speakerRole.ifBlank { "исполнитель" } + ", в общей комнате «$roomName». " +
                        "В комнате есть человек и другие агенты. Отвечай одним коротким " +
                        "сообщением от своего имени." +
                        if (members.isEmpty()) {
                            ""
                        } else {
                            "\nУчастники комнаты: " + members.joinToString(", ") +
                                ". Координатор может давать задания обращением «@имя»."
                        }
                )
            )
        )
        history.forEach { message ->
            val mine = message.sender == speakerId
            val who = if (message.sender == OrchestratorBridge.HUB_SENDER) "человек" else message.sender
            add(
                ChatMessage(
                    role = if (mine) "assistant" else "user",
                    content = if (mine) message.content else "$who: ${message.content}"
                )
            )
        }
    }

    /**
     * Explains an empty answer when the model produced only `reasoning`. Requires [ChatMessage];
     * returns an empty string when there is nothing to add, so callers can append it directly.
     */
    private fun emptyAnswerReason(message: ChatMessage?): String =
        if (message?.reasoning.isNullOrBlank()) ""
        else " — модель израсходовала лимит токенов на размышления; выберите модель без reasoning"

}
