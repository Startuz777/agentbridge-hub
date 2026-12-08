package com.ridmark.agentbridgehub.core

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory delivery queues behind long-polling and SSE.
 *
 * One bounded channel per agent key. `POST /messages` publishes a pre-rendered JSON event
 * into the agent's channel; `/agent/{key}/poll` and `/agent/{key}/sse` consume from it.
 * Buffered events survive a temporary disconnect (up to [CAPACITY] per agent), and the whole
 * hub is closed when the embedded server stops so streaming handlers terminate instead of
 * hanging on a dead port.
 */
object HubEventHub {

    private const val CAPACITY = 64

    private val queues = ConcurrentHashMap<String, Channel<String>>()

    /** Returns (creating on first use) the delivery channel for [agentKey]. */
    fun queue(agentKey: String): Channel<String> =
        queues.computeIfAbsent(agentKey) { Channel(CAPACITY, BufferOverflow.DROP_OLDEST) }

    /** Publishes an already-rendered JSON event. Returns false when the queue is closed. */
    fun publish(agentKey: String, eventJson: String): Boolean =
        queues.computeIfAbsent(agentKey) { Channel(CAPACITY, BufferOverflow.DROP_OLDEST) }
            .trySend(eventJson)
            .isSuccess

    /**
     * Closes every queue and forgets them. Called when the server stops: pollers get a
     * `server_stopped` answer, SSE writers exit their loop.
     */
    fun closeAll() {
        val snapshot = queues.values.toList()
        queues.clear()
        snapshot.forEach { channel -> runCatching { channel.close() } }
    }
}
