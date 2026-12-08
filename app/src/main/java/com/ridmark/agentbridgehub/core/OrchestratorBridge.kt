package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.HubKeyStore
import com.ridmark.agentbridgehub.data.KeyEvent
import com.ridmark.agentbridgehub.data.MemoryNote
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.data.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.util.UUID

/**
 * Business layer of the hub: agents, tasks and messages on top of Room.
 *
 * The class is deliberately free of Ktor types — every method either returns a [HubResult]
 * (status code + JSON) or plain data, so the route layer stays a thin adapter and the whole
 * thing can be unit-tested without a server.
 *
 * Nothing here is hardcoded as a secret: hub keys only ever arrive from the caller and are
 * stored as SHA-256 digests ([HubKeys.hash]).
 */
class OrchestratorBridge(private val db: AppDatabase) {

    private val decisions = DecisionManager()

    // ---------------------------------------------------------------- agents

    /** Status of a registered agent, or `null` when the agent never registered. */
    suspend fun agentStatus(agentKey: String): String? =
        db.agentKeyDao().getByAgentId(agentKey)?.status

    /** The stored record of an agent, or `null` when it never registered. */
    suspend fun agentRecord(agentKey: String): AgentKey? =
        db.agentKeyDao().getByAgentId(agentKey)

    /**
     * Gate every agent-facing route except the card:
     *  - unknown agent  -> 404 (or auto-registration when [autoRegister]);
     *  - blocked agent  -> 403;
     *  - hub key that does not match the key bound at registration -> 401.
     *
     * Returns `null` when the request may proceed, otherwise the error to send back.
     */
    suspend fun authorizeAgent(
        agentKey: String,
        hubKey: String,
        ip: String,
        autoRegister: Boolean
    ): HubResult? {
        val now = Instant.now()
        val existing = db.agentKeyDao().getByAgentId(agentKey)

        if (existing == null) {
            if (!autoRegister) {
                return HubResult.notFound(
                    HubJson.error(
                        "agent_not_registered",
                        "agent \"$agentKey\" is not registered — GET /agent/$agentKey/card?hubKey=... first"
                    )
                )
            }
            registerAgent(agentKey, hubKey, ip)
            return null
        }

        if (existing.status == STATUS_BLOCKED) {
            return HubResult.forbidden(
                HubJson.error("agent_blocked", "agent \"$agentKey\" is blocked by the hub operator")
            )
        }

        val presented = HubKeys.hash(hubKey)
        if (existing.hubKeyHash.isNotEmpty() && existing.hubKeyHash != presented) {
            return HubResult.unauthorized(
                HubJson.error("hub_key_mismatch", "hub key does not match the key bound to this agent")
            )
        }
        if (existing.hubKeyHash.isEmpty()) {
            db.agentKeyDao().upsert(
                existing.copy(
                    keyId = HubKeys.masked(hubKey),
                    hubKeyHash = presented,
                    hubKeyMasked = HubKeys.masked(hubKey),
                    lastIp = ip,
                    lastSeenAt = now,
                    isOnline = true
                )
            )
        } else {
            db.agentKeyDao().touch(agentKey, now, true)
        }
        return null
    }

    /** Registers (or re-activates) an agent and returns the stored record. */
    suspend fun registerAgent(agentKey: String, hubKey: String, ip: String): AgentKey {
        val now = Instant.now()
        val existing = db.agentKeyDao().getByAgentId(agentKey)
        val masked = HubKeys.masked(hubKey)
        val boundHash = existing?.hubKeyHash.orEmpty()
        val record = AgentKey(
            id = existing?.id ?: 0L,
            agentId = agentKey,
            keyId = masked,
            projectId = existing?.projectId ?: DEFAULT_PROJECT,
            taskId = existing?.taskId ?: taskIdFor(agentKey),
            status = if (existing?.status == STATUS_BLOCKED) STATUS_BLOCKED else STATUS_ACTIVE,
            displayName = existing?.displayName?.takeIf { it.isNotBlank() } ?: agentKey,
            hubKeyHash = if (boundHash.isEmpty()) HubKeys.hash(hubKey) else boundHash,
            hubKeyMasked = masked,
            lastIp = ip,
            registeredAt = existing?.registeredAt ?: now,
            lastSeenAt = now,
            isOnline = true
        )
        db.agentKeyDao().upsert(record)
        return record
    }

    /**
     * Creates an agent from the hub UI and returns its record together with the freshly
     * generated plaintext hub key.
     *
     * The plaintext key is handed back exactly once (for the one-time copy dialog); only its
     * SHA-256 digest and a masked form are persisted — same rule as [registerAgent]. The new
     * agent starts offline and flips to online on its first `/card` or `/register` call that
     * carries this key (the digest is already bound, so the agent must present this exact key).
     */
    suspend fun createAgent(displayName: String): CreatedAgent {
        val key = HubKeys.generate()
        val now = Instant.now()
        val agentId = uniqueAgentId()
        val masked = HubKeys.masked(key)
        val record = AgentKey(
            agentId = agentId,
            keyId = masked,
            projectId = DEFAULT_PROJECT,
            taskId = taskIdFor(agentId),
            status = STATUS_ACTIVE,
            displayName = displayName.trim().ifBlank { agentId },
            hubKeyHash = HubKeys.hash(key),
            hubKeyMasked = masked,
            lastIp = "",
            registeredAt = now,
            lastSeenAt = now,
            isOnline = false
        )
        db.agentKeyDao().upsert(record)
        // Keep the plaintext key in the Keystore-backed store so the connection package can be
        // copied later — the Room row still holds only the digest and the masked form.
        HubKeyStore.put(agentId, key)
        logKeyEvent(agentId, EVENT_CREATED, "агент создан, ключ выдан")
        return CreatedAgent(record, key)
    }

    /**
     * Rotates the hub key of [agentId]: generates a fresh key, rebinds the stored digest and
     * the masked form, and overwrites the plaintext in the encrypted [HubKeyStore].
     *
     * Identity is untouched — `agentId`, `projectId`, `taskId` and `registeredAt` keep their
     * values, so the agent's task and chat history survive the rotation. Only the key changes,
     * which means the previous key stops being accepted: [authorizeAgent] compares the
     * presented key against the freshly stored digest and answers
     * `401 hub_key_mismatch` from then on.
     *
     * Returns the updated record plus the new plaintext key (for the one-time reveal/copy),
     * or `null` when no such agent exists.
     */
    suspend fun rotateKey(agentId: String): CreatedAgent? {
        val existing = db.agentKeyDao().getByAgentId(agentId) ?: return null
        val key = HubKeys.generate()
        val masked = HubKeys.masked(key)
        val updated = existing.copy(
            keyId = masked,
            hubKeyHash = HubKeys.hash(key),
            hubKeyMasked = masked
        )
        db.agentKeyDao().upsert(updated)
        HubKeyStore.put(agentId, key)
        logKeyEvent(agentId, EVENT_ROTATED, "ключ ротирован, прежний больше не принимается")
        return CreatedAgent(updated, key)
    }

    /**
     * Removes an agent from the registry and drops its stored hub key.
     *
     * Only the `agents` row and the encrypted key entry disappear: the task and message
     * history in `tasks`/`messages` is a journal and is deliberately kept. A later
     * `GET /agent/{id}/card` with any valid key therefore registers the id again as a brand
     * new agent (no previous binding is left to match against).
     *
     * Returns `true` when an agent was removed, `false` when the id was unknown.
     */
    suspend fun deleteAgent(agentId: String): Boolean {
        if (db.agentKeyDao().getByAgentId(agentId) == null) return false
        db.agentKeyDao().deleteAgent(agentId)
        HubKeyStore.remove(agentId)
        // Logged after the row is gone: the journal has no foreign key, so this entry survives.
        logKeyEvent(agentId, EVENT_DELETED, "агент удалён из реестра, ключ удалён")
        return true
    }

    /** A short URL-safe id that no existing agent uses yet. */
    private suspend fun uniqueAgentId(): String {
        repeat(MAX_ID_ATTEMPTS) {
            val candidate = newAgentId()
            if (db.agentKeyDao().getByAgentId(candidate) == null) return candidate
        }
        return newAgentId()
    }

    private fun newAgentId(): String =
        "agent-" + UUID.randomUUID().toString().replace("-", "").take(ID_SUFFIX_LENGTH)

    /** Heartbeat: bumps last-seen/online without touching the registration time. */
    suspend fun touch(agentKey: String): Boolean {
        val existing = db.agentKeyDao().getByAgentId(agentKey) ?: return false
        if (existing.status == STATUS_BLOCKED) return false
        db.agentKeyDao().touch(agentKey, Instant.now(), true)
        return true
    }

    /** Blocks or unblocks an agent (used by the dashboard). */
    suspend fun setBlocked(agentKey: String, blocked: Boolean): Boolean {
        val existing = db.agentKeyDao().getByAgentId(agentKey) ?: return false
        val wasBlocked = existing.status == STATUS_BLOCKED
        db.agentKeyDao().updateStatus(agentKey, if (blocked) STATUS_BLOCKED else STATUS_ACTIVE)
        db.agentKeyDao().touch(agentKey, existing.lastSeenAt, false)
        if (wasBlocked != blocked) {
            logKeyEvent(
                agentKey,
                if (blocked) EVENT_BLOCKED else EVENT_UNBLOCKED,
                if (blocked) "агент заблокирован оператором" else "агент разблокирован оператором"
            )
        }
        return true
    }

    // -------------------------------------------------------------- key journal

    /** Newest journal entries of one agent (max [limit]), newest first. */
    suspend fun keyEvents(agentKey: String, limit: Int = KEY_JOURNAL_LIMIT): List<KeyEvent> =
        db.keyEventDao().getByAgentId(agentKey, limit)

    /** Live version of [keyEvents] — the agent card refreshes itself after every event. */
    fun keyEventsFlow(agentKey: String, limit: Int = KEY_JOURNAL_LIMIT): Flow<List<KeyEvent>> =
        db.keyEventDao().getByAgentIdFlow(agentKey, limit)

    /**
     * Appends one entry to the key journal.
     *
     * A failing journal must never break the action it describes, so storage errors are
     * swallowed — the key rotation itself has already been committed at this point.
     */
    private suspend fun logKeyEvent(agentId: String, event: String, detail: String) {
        runCatching {
            db.keyEventDao().insert(
                KeyEvent(agentId = agentId, event = event, at = Instant.now(), detail = detail)
            )
        }
    }

    /** Called when the hub stops: nobody is connected any more. */
    suspend fun markAllOffline() {
        db.agentKeyDao().markAllOffline()
    }

    /**
     * Heartbeat decay used by the running hub: flips every agent whose last contact is older
     * than [OFFLINE_THRESHOLD_MS] to offline, so a crashed or disconnected agent does not keep
     * showing as online forever.
     *
     * Returns the number of agents that were flipped.
     */
    suspend fun decayOffline(thresholdMs: Long = OFFLINE_THRESHOLD_MS): Int =
        db.agentKeyDao().markOfflineIfStale(thresholdMs, System.currentTimeMillis())

    // ------------------------------------------------------------- snapshots

    /** Snapshot used by `GET /agent/{key}/poll` when no event arrived in time. */
    suspend fun pending(agentKey: String): String {
        val taskId = taskIdFor(agentKey)
        val messages = db.messageDao().getByTaskId(taskId, MAX_HISTORY)
        val tasks = db.taskDao().getByTaskId(taskId, 1)
        val status = tasks.firstOrNull()?.status ?: STATUS_NONE
        val inbox = messages.count { it.sender != agentKey }
        return buildString {
            append('{')
            append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
            append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
            append("\"status\":").append(HubJson.esc(status)).append(',')
            append("\"messages\":").append(messages.size).append(',')
            append("\"pending\":").append(inbox)
            append('}')
        }
    }

    /** Counters for `GET /health` and the dashboard. */
    suspend fun counts(): HubCounts = HubCounts(
        agents = db.agentKeyDao().count(),
        tasks = db.taskDao().count(),
        messages = db.messageDao().count()
    )

    /** Recent messages of one agent, newest first. */
    suspend fun listMessages(agentKey: String, limit: Int): String {
        val taskId = taskIdFor(agentKey)
        val messages = db.messageDao().getByTaskId(taskId, limit)
        return buildString {
            append("{\"agent\":").append(HubJson.esc(agentKey)).append(',')
            append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
            append("\"messages\":[")
            messages.forEachIndexed { index, message ->
                if (index > 0) append(',')
                append('{')
                append("\"seq\":").append(message.id).append(',')
                append("\"sender\":").append(HubJson.esc(message.sender)).append(',')
                append("\"content\":").append(HubJson.esc(message.content)).append(',')
                append("\"timestamp\":").append(message.timestamp.toEpochMilli())
                append('}')
            }
            append("]}")
        }
    }

    // -------------------------------------------------------------- messages

    /**
     * Validates and stores a message coming from an agent, then queues it for delivery
     * through `/poll` and `/sse`.
     */
    suspend fun handleMessage(agentKey: String, rawBody: String?): HubResult {
        if (isBlocked(agentKey)) {
            return HubResult.forbidden(
                HubJson.error("agent_blocked", "agent \"$agentKey\" is blocked by the hub operator")
            )
        }
        val content = HubPayload.extractContent(rawBody)
            ?: return HubResult.badRequest(
                HubJson.error(
                    "invalid_payload",
                    "body must be a JSON object with a non-blank \"content\" field, or non-blank plain text"
                )
            )

        val taskId = taskIdFor(agentKey)
        val sender = HubPayload.extractSender(rawBody, agentKey)
        val now = Instant.now()

        val seq = try {
            db.messageDao().upsert(
                Message(
                    projectId = DEFAULT_PROJECT,
                    taskId = taskId,
                    content = content,
                    sender = sender,
                    timestamp = now
                )
            )
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        upsertTask(taskId, STATUS_RUNNING, seq, now)
        db.agentKeyDao().touch(agentKey, now, true)

        // No event is published here on purpose: the delivery queue is the agent's *inbox*, so
        // handing an agent its own message back makes a naive polling client answer itself in a
        // loop (observed on the device). The UI reads Room flows, so nothing is lost.

        val decision = decisions.recordDecision(
            DEFAULT_PROJECT, taskId, seq.toInt(), DecisionStatus.APPROVED, agentKey
        )
        return HubResult.accepted(
            buildString {
                append('{')
                append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
                append("\"accepted\":true,")
                append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
                append("\"seq\":").append(seq).append(',')
                append("\"decision\":").append(HubJson.esc(decision.status.name)).append(',')
                append("\"queued\":").append(true)
                append('}')
            }
        )
    }

    /**
     * `GET /agent/{key}/memory` — the agent's notebook.
     *
     * Records are returned oldest-first, so an agent reads them as a thread, together with the
     * total count and a `truncated` flag: a notebook can outgrow the context window, and the agent
     * must be able to tell "this is all of it" from "this is only the tail".
     *
     * Only the personal scope exists today; every record already carries a `scope` field, so the
     * shared (group) scope can be added without changing the client.
     */
    suspend fun readNotebook(agentKey: String, limitRaw: String?): HubResult {
        val scope = MemoryNotebook.SCOPE_PRIVATE
        val cap = MemoryNotebook.limit(limitRaw)
        val dao = db.memoryNoteDao()
        return try {
            val newest = dao.newest(agentKey, scope, cap)
            val total = dao.count(agentKey, scope)
            val records = newest.asReversed().joinToString(",") { note ->
                buildString {
                    append('{')
                    append("\"seq\":").append(note.id).append(',')
                    append("\"scope\":").append(HubJson.esc(note.scope)).append(',')
                    append("\"kind\":").append(HubJson.esc(note.kind)).append(',')
                    append("\"content\":").append(HubJson.esc(note.content)).append(',')
                    append("\"createdAtMs\":").append(note.createdAt.toEpochMilli())
                    append('}')
                }
            }
            HubResult.ok(
                buildString {
                    append('{')
                    append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
                    append("\"returned\":").append(newest.size).append(',')
                    append("\"limit\":").append(cap).append(',')
                    append("\"total\":").append(total).append(',')
                    append("\"truncated\":").append(total > newest.size).append(',')
                    append("\"protocol\":").append(HubJson.esc(MemoryNotebook.PROTOCOL_NOTE)).append(',')
                    append("\"records\":[").append(records).append(']')
                    append('}')
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }
    }

    /**
     * `POST /agent/{key}/memory` — appends one record to the agent's personal notebook.
     *
     * Append-only: nothing is ever overwritten, because a notebook that can be rewritten stops
     * being evidence. The content passes through [SecretRedactor], a record longer than
     * [MemoryNotebook.MAX_CONTENT] is rejected rather than truncated, and the oldest records are
     * dropped once the notebook grows past [MemoryNotebook.KEEP].
     */
    suspend fun appendMemory(agentKey: String, rawBody: String?): HubResult {
        if (isBlocked(agentKey)) {
            return HubResult.forbidden(
                HubJson.error("agent_blocked", "agent \"$agentKey\" is blocked by the hub operator")
            )
        }

        val draft = MemoryNotebook.parse(rawBody)
            ?: return HubResult.badRequest(
                HubJson.error(
                    "invalid_payload",
                    "body must be a JSON object with a non-blank \"content\" (optional \"kind\" of " +
                        MemoryNotebook.KINDS.joinToString("/") +
                        "), or non-blank plain text; a record holds at most " +
                        MemoryNotebook.MAX_CONTENT + " characters"
                )
            )

        val scope = MemoryNotebook.SCOPE_PRIVATE
        val now = Instant.now()
        val seq = try {
            val id = db.memoryNoteDao().insert(
                MemoryNote(
                    agentId = agentKey,
                    scope = scope,
                    kind = draft.kind,
                    content = draft.content,
                    createdAt = now
                )
            )
            trimNotebook(agentKey, scope)
            id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        db.agentKeyDao().touch(agentKey, now, true)
        val total = runCatching { db.memoryNoteDao().count(agentKey, scope) }.getOrDefault(0)
        return HubResult.accepted(
            buildString {
                append('{')
                append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
                append("\"accepted\":true,")
                append("\"seq\":").append(seq).append(',')
                append("\"scope\":").append(HubJson.esc(scope)).append(',')
                append("\"kind\":").append(HubJson.esc(draft.kind)).append(',')
                append("\"total\":").append(total)
                append('}')
            }
        )
    }

    /** Drops the oldest records so a single notebook never grows past [MemoryNotebook.KEEP]. */
    private suspend fun trimNotebook(agentKey: String, scope: String) {
        val dao = db.memoryNoteDao()
        // The id at index KEEP (0-based, newest first) is the first record beyond the cap.
        val cutoff = dao.idAtOffset(agentKey, scope, MemoryNotebook.KEEP) ?: return
        dao.deleteUpTo(agentKey, scope, cutoff)
    }

    /**
     * Stores a message authored inside the app (hub -> agent) and queues it for delivery.
     *
     * This is the write path behind the chat screen: the message lands in Room immediately
     * (so it appears in the UI through the DAO flows) and a matching event is pushed into the
     * agent's [HubEventHub] queue, which `GET /agent/{key}/poll` and `GET /agent/{key}/sse`
     * consume. The agent therefore sees exactly the same payload shape as an agent-authored
     * message, only with `"direction":"outbound"`.
     */
    suspend fun sendFromHub(
        agentKey: String,
        content: String,
        sender: String = HUB_SENDER
    ): HubResult {
        val text = content.trim()
        if (text.isEmpty()) {
            return HubResult.badRequest(
                HubJson.error("empty_message", "message content must not be blank")
            )
        }

        val agent = db.agentKeyDao().getByAgentId(agentKey)
            ?: return HubResult.notFound(
                HubJson.error(
                    "agent_not_registered",
                    "agent \"$agentKey\" is not registered — it must call GET /agent/$agentKey/card?hubKey=... first"
                )
            )
        if (agent.status == STATUS_BLOCKED) {
            return HubResult.forbidden(
                HubJson.error("agent_blocked", "agent \"$agentKey\" is blocked by the hub operator")
            )
        }

        val taskId = taskIdFor(agentKey)
        val now = Instant.now()
        val seq = try {
            db.messageDao().upsert(
                Message(
                    projectId = agent.projectId.ifBlank { DEFAULT_PROJECT },
                    taskId = taskId,
                    content = text,
                    sender = sender,
                    timestamp = now
                )
            )
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        upsertTask(taskId, STATUS_RUNNING, seq, now)

        val event = messageEvent(agentKey, taskId, seq, sender, text, now, DIRECTION_OUTBOUND)
        val queued = HubEventHub.publish(agentKey, event)

        return HubResult.accepted(
            buildString {
                append('{')
                append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
                append("\"accepted\":true,")
                append("\"direction\":").append(HubJson.esc(DIRECTION_OUTBOUND)).append(',')
                append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
                append("\"seq\":").append(seq).append(',')
                append("\"queued\":").append(queued)
                append('}')
            }
        )
    }

    /**
     * Conversation of one agent, oldest first — the order a chat-completions request expects.
     * Used by the in-app auto-responder ([AutoResponder]) to rebuild the context.
     */
    suspend fun conversation(agentKey: String, limit: Int = 20): List<Message> =
        db.messageDao().getByTaskId(taskIdFor(agentKey), limit).reversed()

    /**
     * Stores a message authored by the agent itself (the in-app auto-responder) and refreshes
     * the task row.
     *
     * Shares the storage rules with [handleMessage] but deliberately does **not** publish a
     * delivery event: the agent's queue is its inbox, and echoing an agent's own answer back
     * would make any simple polling client answer itself forever.
     */
    suspend fun postAgentReply(agentKey: String, content: String): HubResult {
        val text = content.trim()
        if (text.isEmpty()) {
            return HubResult.badRequest(HubJson.error("empty_message", "message content must not be blank"))
        }
        val agent = db.agentKeyDao().getByAgentId(agentKey)
            ?: return HubResult.notFound(
                HubJson.error("agent_not_registered", "agent \"$agentKey\" is not registered")
            )
        if (agent.status == STATUS_BLOCKED) {
            return HubResult.forbidden(
                HubJson.error("agent_blocked", "agent \"$agentKey\" is blocked by the hub operator")
            )
        }

        val taskId = taskIdFor(agentKey)
        val now = Instant.now()
        val seq = try {
            db.messageDao().upsert(
                Message(
                    projectId = agent.projectId.ifBlank { DEFAULT_PROJECT },
                    taskId = taskId,
                    content = text,
                    sender = agentKey,
                    timestamp = now
                )
            )
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        upsertTask(taskId, STATUS_RUNNING, seq, now)
        db.agentKeyDao().touch(agentKey, now, true)

        return HubResult.accepted(
            buildString {
                append('{')
                append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
                append("\"accepted\":true,")
                append("\"direction\":\"").append(DIRECTION_INBOUND).append("\",")
                append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
                append("\"seq\":").append(seq).append(',')
                append("\"queued\":false")
                append('}')
            }
        )
    }

    // ----------------------------------------------------------------- misc

    /** `{"status":"...","agent":"...","turn":N}` — hub-wide turn state. */
    fun status(): String {
        val state = TurnManager.state.value
        return "{\"status\":${HubJson.esc(state.status.name)},\"agent\":${HubJson.esc(state.currentAgent)},\"turn\":${state.consecutiveTurns}}"
    }

    private suspend fun isBlocked(agentKey: String): Boolean =
        db.agentKeyDao().getByAgentId(agentKey)?.status == STATUS_BLOCKED

    /** One row per agent task: reuses the existing row instead of appending a new one. */
    private suspend fun upsertTask(taskId: String, status: String, seq: Long, now: Instant) {
        val existing = db.taskDao().getByTaskId(taskId, 1).firstOrNull()
        db.taskDao().upsert(
            Task(
                id = existing?.id ?: 0L,
                projectId = existing?.projectId ?: DEFAULT_PROJECT,
                taskId = taskId,
                seqNum = seq,
                status = status,
                createdAt = existing?.createdAt ?: now,
                lastRefreshAt = now,
                updatedAt = now,
                metadata = existing?.metadata
            )
        )
    }

    private fun messageEvent(
        agentKey: String,
        taskId: String,
        seq: Long,
        sender: String,
        content: String,
        now: Instant,
        direction: String
    ): String = buildString {
        append('{')
        append("\"type\":\"message\",")
        append("\"direction\":").append(HubJson.esc(direction)).append(',')
        append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
        append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
        append("\"seq\":").append(seq).append(',')
        append("\"sender\":").append(HubJson.esc(sender)).append(',')
        append("\"content\":").append(HubJson.esc(content)).append(',')
        append("\"timestamp\":").append(now.toEpochMilli())
        append('}')
    }

    companion object {
        /** Default project every external agent is attached to. */
        const val DEFAULT_PROJECT = "default"

        /** Sender stamped on messages authored inside the app. */
        const val HUB_SENDER = "hub"

        /** `direction` of an event/message written by the hub (app UI) for an agent. */
        const val DIRECTION_OUTBOUND = "outbound"

        /** `direction` of a message an agent sent to the hub. */
        const val DIRECTION_INBOUND = "inbound"

        const val STATUS_NONE = "NONE"
        const val STATUS_ACTIVE = "ACTIVE"
        const val STATUS_BLOCKED = "BLOCKED"
        const val STATUS_RUNNING = "RUNNING"

        /** How many journal entries the agent card shows / loads. */
        const val KEY_JOURNAL_LIMIT = 5

        /** Hub key journal event names (see `data.KeyEvent`). */
        const val EVENT_CREATED = "CREATED"
        const val EVENT_ROTATED = "ROTATED"
        const val EVENT_DELETED = "DELETED"
        const val EVENT_BLOCKED = "BLOCKED"
        const val EVENT_UNBLOCKED = "UNBLOCKED"

        const val MAX_HISTORY = 100

        /**
         * An agent that has not contacted the hub for this long is flipped back to offline by
         * [decayOffline]. Chosen well above the longest long-poll (`timeout` max 55 s) so a
         * healthy agent that is merely waiting for work never looks dead.
         */
        const val OFFLINE_THRESHOLD_MS = 90_000L

        /** How often the running hub runs the offline decay (see `bridges.HubForegroundService`). */
        const val OFFLINE_DECAY_INTERVAL_MS = 30_000L

        /** How many times [uniqueAgentId] retries before accepting a (near-impossible) clash. */
        private const val MAX_ID_ATTEMPTS = 5

        /** Hex characters kept from the UUID when building a generated agent id. */
        private const val ID_SUFFIX_LENGTH = 12

        fun taskIdFor(agentKey: String): String = "task-$agentKey"
    }
}

/**
 * Result of [OrchestratorBridge.createAgent]: the persisted agent record plus the plaintext
 * hub key. The key is returned exactly once — the database only ever holds its SHA-256 digest
 * and masked form, so this is the only moment the caller can show or copy it.
 */
data class CreatedAgent(val record: AgentKey, val hubKey: String)

/** Counters shown on the dashboard and in `GET /health`. */
data class HubCounts(val agents: Int, val tasks: Int, val messages: Int)
