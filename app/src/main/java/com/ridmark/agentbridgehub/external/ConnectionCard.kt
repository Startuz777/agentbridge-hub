package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.core.HubJson

/**
 * Connection Card for one agent: everything an external agent needs in order to talk to the hub.
 *
 * Built from the live Room record of the agent, so the card always reflects the real
 * registration state (status, registration time, last heartbeat) and the real endpoints.
 * Only long-polling and SSE exist — there is no WebSocket endpoint, so none is advertised.
 */
data class ConnectionCard(
    /** Agent identity taken from the `/agent/{key}` path segment. */
    val agentKey: String,

    /** Human readable agent name. */
    val displayName: String,

    /** `ACTIVE`, `BLOCKED` or `NEW`. */
    val status: String,

    /** Masked hub key (never the raw secret). */
    val hubKeyMasked: String,

    val registeredAtEpochMs: Long,
    val lastSeenAtEpochMs: Long,
    val isOnline: Boolean,

    val localUrl: String,
    /** LAN base URL. Falls back to [localUrl] when [lanAvailable] is false. */
    val lanUrl: String,
    /** False when this device has no LAN address (no Wi-Fi): [lanUrl] is then loopback only. */
    val lanAvailable: Boolean = true,
    /** Empty when reachable over LAN, otherwise the reason, ready to show to the user. */
    val lanNote: String = "",

    val healthUrl: String,
    val cardUrl: String,
    val pollUrl: String,
    val sseUrl: String,
    val messagesUrl: String,
    val registerUrl: String,

    val sampleLongPollCurl: String,
    val sampleSseCurl: String,
    val samplePostCurl: String,

    /** Ready-to-paste system instruction for the agent. */
    val systemInstruction: String,

    /** Brief description of the connection mode. */
    val modeDescription: String = "Long-Polling / SSE via port 8080",

    /**
     * Rooms this agent belongs to, already rendered as a JSON array (Commit 31): for each room its
     * speak mode, whether the agent may speak **now**, and the reason when it may not. Empty when
     * the agent is in no group, in which case the field is omitted and the card is unchanged.
     */
    val rooms: String = "",

    /** Область прав ключа (Ф5): `operator` — полный доступ, `agent` — внешний исполнитель. */
    val scope: String = "operator"
) {

    /** Renders the card as a single JSON object. */
    fun toJson(): String = buildString {
        append('{')
        append("\"agentKey\":").append(HubJson.esc(agentKey)).append(',')
        append("\"displayName\":").append(HubJson.esc(displayName)).append(',')
        append("\"status\":").append(HubJson.esc(status)).append(',')
        append("\"hubKeyMasked\":").append(HubJson.esc(hubKeyMasked)).append(',')
        append("\"registeredAt\":").append(registeredAtEpochMs).append(',')
        append("\"lastSeenAt\":").append(lastSeenAtEpochMs).append(',')
        append("\"online\":").append(isOnline).append(',')
        append("\"localUrl\":").append(HubJson.esc(localUrl)).append(',')
        append("\"lanUrl\":").append(HubJson.esc(lanUrl)).append(',')
        // Compatible addition only: existing fields keep their names and meanings.
        append("\"lanAvailable\":").append(lanAvailable).append(',')
        append("\"lanNote\":").append(HubJson.esc(lanNote)).append(',')
        append("\"scope\":").append(HubJson.esc(scope)).append(',')
        // Rooms and their floor state — omitted entirely for an agent that is in no group.
        if (rooms.isNotEmpty()) {
            append("\"rooms\":").append(rooms).append(',')
        }
        append("\"endpoints\":{")
        append("\"health\":").append(HubJson.esc(healthUrl)).append(',')
        append("\"card\":").append(HubJson.esc(cardUrl)).append(',')
        append("\"poll\":").append(HubJson.esc(pollUrl)).append(',')
        append("\"sse\":").append(HubJson.esc(sseUrl)).append(',')
        append("\"messages\":").append(HubJson.esc(messagesUrl)).append(',')
        append("\"register\":").append(HubJson.esc(registerUrl))
        append("},")
        append("\"sampleLongPollCurl\":").append(HubJson.esc(sampleLongPollCurl)).append(',')
        append("\"sampleSseCurl\":").append(HubJson.esc(sampleSseCurl)).append(',')
        append("\"samplePostCurl\":").append(HubJson.esc(samplePostCurl)).append(',')
        append("\"systemInstruction\":").append(HubJson.esc(systemInstruction)).append(',')
        append("\"modeDescription\":").append(HubJson.esc(modeDescription))
        append('}')
    }
}
