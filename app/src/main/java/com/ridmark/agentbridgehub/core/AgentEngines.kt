package com.ridmark.agentbridgehub.core

/**
 * Who answers for an agent.
 *
 * The user's request was blunt: «зачем нам провайдеры с их моделями, если я не могу добавить их в
 * чат?» A provider on its own was only a setting for the in-app responder; an agent was only ever
 * something external that polls the hub. This splits the two:
 *
 *  - [EXTERNAL] — the agent runs elsewhere (another app, a laptop, another Minis chat) and polls the
 *    hub itself with its key. Nothing changes for it.
 *  - [BUILTIN]  — the app itself answers for this agent through one of its providers, so a cloud
 *    model becomes a full participant: it appears in the chat, can be put in a room, gets a role,
 *    and needs no connection package at all.
 *
 * An unknown value falls back to [EXTERNAL] — never to a built-in model — so a bad row can never
 * silently turn an external agent into an app-answered one.
 */
object AgentEngines {

    const val EXTERNAL = "EXTERNAL"
    const val BUILTIN = "BUILTIN"

    /** Picker order; the first entry is the default for a new agent. */
    val ORDER = listOf(EXTERNAL, BUILTIN)

    fun fromId(id: String?): String = if (id == BUILTIN) BUILTIN else EXTERNAL

    fun isBuiltin(id: String?): Boolean = fromId(id) == BUILTIN

    /** Short label for the UI. */
    fun label(engine: String): String = when (fromId(engine)) {
        BUILTIN -> "облачная модель"
        else -> "внешний агент"
    }

    /** One line explaining the choice, shown next to the picker. */
    fun hint(engine: String): String = when (fromId(engine)) {
        BUILTIN ->
            "отвечает само приложение выбранной моделью; подключать ничего не нужно, " +
                "но должен быть включён «Авто-ответ агента»"
        else -> "агент работает в другом приложении и сам опрашивает хаб по своему ключу"
    }
}
