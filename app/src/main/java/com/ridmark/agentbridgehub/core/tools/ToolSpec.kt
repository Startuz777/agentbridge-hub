package com.ridmark.agentbridgehub.core.tools

import kotlinx.serialization.json.JsonObject

/**
 * What a tool is allowed to touch, and how much the human has to be involved.
 *
 * The registry declares the risk, never the model: a model that «thinks» its call is harmless
 * cannot lower the bar. [HIGH] means the call is not executed until a human approves this exact
 * invocation (Ф1 rule: «подтверждение для риск-уровня высокий»).
 */
enum class ToolRisk {
    /** Reads hub state or its own workspace; no approval. */
    LOW,

    /** Writes inside the workspace or talks to the network; executed and journaled, no approval. */
    MEDIUM,

    /** Runs a real command or changes the phone; blocked until a human approves the exact call. */
    HIGH
}

/**
 * One tool as the model sees it: a name, a description and a JSON schema for the arguments.
 *
 * [externalAllowed] is `false` everywhere on purpose — external agents get messages and tasks,
 * never tools (ROADMAP risk table: «утечка данных через внешних агентов»).
 */
data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: JsonObject,
    val risk: ToolRisk = ToolRisk.LOW,
    val category: String = "hub",
    val externalAllowed: Boolean = false
)

/** A call parsed out of a provider response. [argumentsJson] stays raw text on purpose. */
data class ToolCallRequest(
    val id: String,
    val name: String,
    val argumentsJson: String
)

/**
 * The outcome of one call.
 *
 * [detail] is the text handed back to the model (real output, truncated); [summary] is the one
 * line written to the journal and shown in the UI. A failure carries the reason in [error] and
 * the same text is used as [detail], so the model can correct itself instead of guessing.
 */
data class ToolOutcome(
    val ok: Boolean,
    val summary: String,
    val detail: String = "",
    val error: String? = null
) {
    companion object {
        fun ok(summary: String, detail: String = summary) = ToolOutcome(true, summary, detail)

        fun fail(error: String, summary: String = error.take(300)) =
            ToolOutcome(false, summary, error, error)
    }
}
