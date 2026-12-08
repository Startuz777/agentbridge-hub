package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.network.ChatMessage
import com.ridmark.agentbridgehub.network.ChatRequest
import com.ridmark.agentbridgehub.network.HttpClientFactory
import com.ridmark.agentbridgehub.network.OpenAiCompatibleClient
import com.ridmark.agentbridgehub.network.ProviderConfig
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
    }

    /** How much of the conversation is sent to the provider. */
    private const val HISTORY_LIMIT = 20

    /** Upper bound of the generated answer; also keeps the request body well-formed. */
    private const val MAX_TOKENS = 800

    /**
     * Budget of the «Проверить» probe. Reasoning models spend tokens on `reasoning` before they
     * emit `content`; with the old 16-token budget they always returned `content: null` and the
     * check looked broken even though the key was fine.
     */
    private const val TEST_MAX_TOKENS = 512

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Agents with a reply in flight, so a double tap cannot start two parallel completions. */
    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val _state = MutableStateFlow<State>(State.Idle)

    val state: StateFlow<State> = _state.asStateFlow()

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
        if (!inFlight.add(agentId)) return
        scope.launch {
            _state.value = State.Thinking(agentId)
            try {
                val config = LlmStore.config()
                    ?: throw IllegalStateException("авто-ответ не настроен: ${LlmStore.missingReason()}")
                val history = bridge.conversation(agentId, HISTORY_LIMIT)
                if (history.isEmpty()) {
                    throw IllegalStateException("в истории нет сообщений — отвечать не на что")
                }
                val answer = complete(config, history)
                val stored = bridge.postAgentReply(agentId, answer)
                if (!stored.isSuccess) {
                    throw IllegalStateException("ответ получен, но не сохранён (HTTP ${stored.code})")
                }
                _state.value = State.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.value = State.Failed(agentId, t.message ?: t.javaClass.simpleName)
            } finally {
                inFlight.remove(agentId)
            }
        }
    }

    /**
     * One tiny request used by the «Проверить» button in the settings, so the user can validate a
     * key without sending a chat message. Throws with the provider message on failure.
     */
    suspend fun testConnection(): String {
        val config = LlmStore.config()
            ?: throw IllegalStateException("не настроено: ${LlmStore.missingReason()}")
        val client = HttpClientFactory.create()
        return try {
            val response = OpenAiCompatibleClient(config.asProviderConfig(), client).chat(
                ChatRequest(
                    model = config.model,
                    messages = listOf(ChatMessage("user", "Ответь одним словом: работает")),
                    maxTokens = TEST_MAX_TOKENS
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
        val client = HttpClientFactory.create()
        return try {
            OpenAiCompatibleClient(config.asProviderConfig(), client)
                .listModels()
                .map { it.id }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        } finally {
            client.close()
        }
    }

    /** Builds the OpenAI-compatible request from the conversation and returns the answer text. */
    private suspend fun complete(config: LlmStore.Config, history: List<Message>): String {
        val client = HttpClientFactory.create()
        return try {
            val messages = buildList {
                add(ChatMessage("system", config.systemPrompt))
                history.forEach { message ->
                    // Everything written in the app belongs to the user; everything else is the agent.
                    val role = if (message.sender == OrchestratorBridge.HUB_SENDER) "user" else "assistant"
                    add(ChatMessage(role, message.content))
                }
            }
            val response = OpenAiCompatibleClient(config.asProviderConfig(), client).chat(
                ChatRequest(model = config.model, messages = messages, maxTokens = MAX_TOKENS)
            )
            val choice = response.choices?.firstOrNull()
            choice?.message?.content?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("провайдер вернул пустой ответ" + emptyAnswerReason(choice?.message))
        } finally {
            client.close()
        }
    }

    /**
     * Explains an empty answer when the model produced only `reasoning`. Requires [ChatMessage];
     * returns an empty string when there is nothing to add, so callers can append it directly.
     */
    private fun emptyAnswerReason(message: ChatMessage?): String =
        if (message?.reasoning.isNullOrBlank()) ""
        else " — модель израсходовала лимит токенов на размышления; выберите модель без reasoning"

    private fun LlmStore.Config.asProviderConfig() = ProviderConfig(
        providerId = "openai-compatible",
        baseUrl = baseUrl,
        apiKey = apiKey,
        authType = "bearer"
    )
}
