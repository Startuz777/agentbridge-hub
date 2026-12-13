package com.ridmark.agentbridgehub.core.tools

import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.network.ChatMessage
import com.ridmark.agentbridgehub.network.ChatRequest
import com.ridmark.agentbridgehub.network.ChatResponse

/**
 * The agent loop (Ф1): модель → `tool_calls` → исполнение → результат → модель.
 *
 * The loop is bounded on purpose and every bound is visible:
 *  - [Limits.maxSteps] caps how many model round-trips one answer may cost;
 *  - each tool call has its own timeout inside [ToolRegistry];
 *  - [isCancelled] is polled before every model request, so «СТОП ВСЁ» stops the work between
 *    steps (a call already running finishes, its result is journaled);
 *  - the model receives the **real** tool output, including failures, so it can correct itself;
 *    a failed call is never silently dropped.
 *
 * The runtime does not own any provider client: [chat] is passed in, which keeps this class free
 * of protocol details and lets the same loop run over OpenAI-compatible, Anthropic or Gemini
 * clients (adapters land with the provider work).
 */
object AgentRuntime {

    data class Limits(
        val maxSteps: Int = 6,
        val maxToolCalls: Int = 12
    )

    data class Result(
        val text: String,
        val promptTokens: Int,
        val completionTokens: Int,
        val totalTokens: Int,
        val steps: Int,
        val toolCalls: Int,
        val stopped: Boolean
    )

    /**
     * Runs one turn.
     *
     * @param chat provider call, already bound to its client and model.
     * @param messages the built conversation (system + history); never modified in place.
     * @param onStatus called with a short human-readable line before each tool call, so the chat
     *        can show «вызывает shell.exec…» instead of a frozen spinner.
     */
    suspend fun run(
        config: LlmStore.Config,
        messages: List<ChatMessage>,
        context: ToolContext,
        chat: suspend (ChatRequest) -> ChatResponse,
        limits: Limits = Limits(),
        toolsEnabled: Boolean = true,
        onStatus: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Result {
        val history = messages.toMutableList()
        val wire = if (toolsEnabled) ToolRegistry.wireSpecs() else emptyList()
        if (wire.isNotEmpty()) history.add(0, ChatMessage(role = "system", content = TOOL_INSTRUCTION))
        // Skills (Ф3) are agent-specific: attached instructions go in front of everything else.
        val skills = com.ridmark.agentbridgehub.core.skills.SkillStore.instructionsFor(context.actor)
        if (skills.isNotBlank()) history.add(0, ChatMessage(role = "system", content = skills))
        var promptTokens = 0
        var completionTokens = 0
        var totalTokens = 0
        var steps = 0
        var calls = 0
        var lastText = ""

        while (steps < limits.maxSteps) {
            if (isCancelled()) {
                return Result(
                    text = lastText.ifBlank { "остановлено: получена команда «СТОП ВСЁ»" },
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    totalTokens = totalTokens,
                    steps = steps,
                    toolCalls = calls,
                    stopped = true
                )
            }
            steps++
            val response = chat(
                ChatRequest(
                    model = config.model,
                    messages = history.toList(),
                    temperature = config.temperature,
                    maxTokens = config.maxTokens,
                    reasoningEffort = config.reasoning.ifBlank { null },
                    tools = wire.ifEmpty { null },
                    toolChoice = if (wire.isEmpty()) null else "auto"
                )
            )
            response.usage?.let { usage ->
                promptTokens += usage.promptTokens ?: 0
                completionTokens += usage.completionTokens ?: 0
                totalTokens += usage.totalTokens ?: 0
            }
            val choice = response.choices?.firstOrNull()
                ?: throw IllegalStateException("провайдер вернул пустой ответ")
            val message = choice.message
            val requested = message.toolCalls.orEmpty()
            if (requested.isEmpty()) {
                val text = message.content?.trim().orEmpty()
                if (text.isEmpty()) {
                    throw IllegalStateException(
                        "провайдер вернул пустой ответ" + reasoningNote(message)
                    )
                }
                lastText = text
                if (calls == 0 && wire.isNotEmpty()) {
                    // Honest diagnostic: the model saw the tools and still answered with plain
                    // text. Without this line the chat looks like tools are broken.
                    HubLog.warn(
                        "tools",
                        "${context.actor}: модель не вызвала ни один инструмент " +
                            "(предложено ${wire.size}); ответ текстом"
                    )
                }
                return Result(
                    text = text,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    totalTokens = totalTokens,
                    steps = steps,
                    toolCalls = calls,
                    stopped = false
                )
            }

            // The assistant turn that asked for the tools must be echoed back verbatim before the
            // results, otherwise providers reject the follow-up request as malformed.
            history.add(
                ChatMessage(
                    role = "assistant",
                    content = message.content,
                    toolCalls = requested
                )
            )
            for (call in requested) {
                if (calls >= limits.maxToolCalls) {
                    history.add(
                        ChatMessage(
                            role = "tool",
                            content = "лимит вызовов инструментов исчерпан (${limits.maxToolCalls})",
                            toolCallId = call.id,
                            name = call.function.name
                        )
                    )
                    break
                }
                calls++
                onStatus("вызывает ${call.function.name}")
                HubLog.info("tools", "${context.actor}: ${call.function.name} ${call.function.arguments.take(160)}")
                val outcome = ToolRegistry.execute(
                    context = context,
                    call = ToolCallRequest(
                        id = call.id,
                        name = call.function.name,
                        argumentsJson = call.function.arguments
                    )
                )
                val body = buildString {
                    append(if (outcome.ok) outcome.detail else "ОШИБКА: ${outcome.error ?: outcome.detail}")
                    if (length > 12_000) {
                        val cut = substring(0, 12_000)
                        clear()
                        append(cut).append("\n… (результат обрезан)")
                    }
                }
                history.add(
                    ChatMessage(
                        role = "tool",
                        content = body,
                        toolCallId = call.id,
                        name = call.function.name
                    )
                )
            }
        }

        return Result(
            text = lastText.ifBlank {
                "остановлено: достигнут лимит шагов (${limits.maxSteps}); " +
                    "инструменты вызваны $calls раз(а)"
            },
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            totalTokens = totalTokens,
            steps = steps,
            toolCalls = calls,
            stopped = false
        )
    }

    /**
     * Models otherwise answer "я не имею доступа к инструментам" even when the tools are
     * attached: without an explicit instruction most of them never emit a tool call.
     */
    private const val TOOL_INSTRUCTION =
        "You have function-calling tools. If the user asks for an action or a fact a tool " +
            "can provide (files, hub state, shell command, Android UI), call that tool " +
            "instead of answering that you have no access. Tool arguments are a JSON object. " +
            "After the tool result, answer the user briefly and factually."

    private fun reasoningNote(message: ChatMessage): String =
        if (message.reasoning.isNullOrBlank()) ""
        else " — модель израсходовала лимит токенов на размышления; выберите модель без reasoning"
}
