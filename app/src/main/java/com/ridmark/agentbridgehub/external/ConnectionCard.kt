package com.ridmark.agentbridgehub.external

/**
 * Connection Card per agent key: displayed in the UI for manual connection of external agents.
 * Includes URLs, token, sample requests, system instruction, and watcher scripts.
 */
data class ConnectionCard(
    /** Unique agent key / hub key. */
    val agentKey: String,

    /** Local bind URL (127.0.0.1). */
    val localUrl: String,

    /** LAN bind URL (auto-detected IP). */
    val lanUrl: String,

    /** Auth token for agent connections. */
    val token: String,

    /** Sample cURL request for long-polling. */
    val sampleLongPollCurl: String,

    /** Sample cURL request for SSE. */
    val sampleSseCurl: String,

    /** Ready-to-paste system instruction for the agent. */
    val systemInstruction: String,

    /**
     * Brief description of the connection mode.
     *
     * Only the endpoints that really exist on [ExternalAgentServer] are advertised:
     * long-polling (`/agent/{key}/poll`) and SSE (`/agent/{key}/sse`). There is no
     * WebSocket endpoint, so a `ws://.../ws` sample must never be offered again.
     */
    val modeDescription: String = "Long-Polling / SSE via port 8080"
)