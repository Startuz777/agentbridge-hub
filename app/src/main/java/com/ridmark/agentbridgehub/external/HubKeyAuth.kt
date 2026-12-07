package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.data.ProviderConfig
import com.ridmark.agentbridgehub.data.AppDatabase

/**
 * Validates a hub key (token) presented by an external agent.
 * Accepts a hub key as presented in the Connection Card; checks against stored AgentKey records.
 */
object HubKeyAuth {

    /** The hub key prefix used for authentication. */
    const val HUB_KEY_PREFIX = "AGENTBRIDGE_"

    /**
     * Validates the key against stored data. Returns true if the key matches a registered AgentKey.
     * In a full implementation, this would query AppDatabase/AgentKey table.
     * For now, accepts any non-empty key starting with HUB_KEY_PREFIX.
     */
    fun isValidHubKey(key: String?): Boolean {
        return key?.startsWith(HUB_KEY_PREFIX) == true
    }

    /**
     * Extracts a hub key from connection parameters (query/header).
     * For WebSocket/SSE/long-polling, the key is typically passed as URL parameter or handshake header.
     */
    fun extractHubKey(params: Map<String, String>?): String? {
        return params?.get("key") ?: params?.get("hub_key")
    }
}