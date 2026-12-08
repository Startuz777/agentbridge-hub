package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.AgentGroup
import com.ridmark.agentbridgehub.data.AgentGroupMember
import com.ridmark.agentbridgehub.data.AgentGroupView
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.GroupMemberView
import com.ridmark.agentbridgehub.data.GroupOverview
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
     * Removes an agent from the registry, drops its stored hub key and cleans up after it.
     *
     * The `tasks`/`messages` history is a journal and is deliberately kept, but two things must not
     * survive the agent: its **personal notebook**, which nobody could ever read again once the hub
     * key is gone (the `memory_notes` table has no foreign key, so the rows would be plain
     * orphans), and its **group memberships**, which would otherwise leave dead entries in every
     * member list. Shared records the agent wrote into a group notebook stay: they belong to that
     * group's history, not to the agent.
     *
     * A later `GET /agent/{id}/card` with any valid key therefore registers the id again as a brand
     * new agent (no previous binding is left to match against).
     *
     * Returns `true` when an agent was removed, `false` when the id was unknown.
     */
    suspend fun deleteAgent(agentId: String): Boolean {
        if (db.agentKeyDao().getByAgentId(agentId) == null) return false
        db.agentKeyDao().deleteAgent(agentId)
        HubKeyStore.remove(agentId)
        val notes = runCatching {
            db.memoryNoteDao().deleteByAgent(agentId, MemoryNotebook.SCOPE_PRIVATE)
        }.getOrDefault(0)
        val memberships = runCatching {
            db.agentGroupDao().deleteMembershipsOf(agentId)
        }.getOrDefault(0)
        // Logged after the row is gone: the journal has no foreign key, so this entry survives.
        logKeyEvent(
            agentId,
            EVENT_DELETED,
            "агент удалён из реестра, ключ удалён; личная тетрадь удалена (записей: $notes), " +
                "выход из групп: $memberships"
        )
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

    /**
     * `GET /agent/{key}/messages` — the message history one agent may read.
     *
     * Without [room] the answer is the **merged** feed of the agent's personal thread and of every
     * room it belongs to, so an agent sees one continuous conversation instead of two inboxes it
     * would have to poll separately. With [room] only that room is returned, and only for a member
     * of it — a non-member gets `403 not_a_group_member`, which is the same rule the write path
     * applies, so reading can never reach a room the agent cannot speak in.
     *
     * Messages come back oldest first (the order a chat-completions request expects); [limit]
     * applies to the merged list. Every message carries `room` — empty for a personal one — which
     * is a purely additive field.
     */
    suspend fun listMessages(agentKey: String, limit: Int, room: String? = null): HubResult {
        val taskId = taskIdFor(agentKey)
        val dao = db.messageDao()
        val requested = room?.trim().orEmpty()
        val groupIds = runCatching { db.agentGroupDao().groupIdsOf(agentKey) }.getOrDefault(emptyList())

        if (requested.isNotEmpty() && requested !in groupIds) {
            return HubResult.forbidden(
                HubJson.error(
                    "not_a_group_member",
                    "agent \"$agentKey\" is not a member of group \"$requested\""
                )
            )
        }

        val messages = try {
            when {
                requested.isNotEmpty() -> dao.getByGroupId(requested, limit).reversed()
                // `IN ()` is a SQLite syntax error, so an agent in no group reads its thread only.
                groupIds.isEmpty() -> dao.getByTaskId(taskId, limit).reversed()
                else -> dao.getByTaskIdAndGroups(taskId, groupIds, limit).reversed()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        val json = buildString {
            append('{')
            append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
            append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
            append("\"rooms\":[")
                .append(groupIds.joinToString(",") { HubJson.esc(it) })
                .append("],")
            append("\"messages\":[")
            messages.forEachIndexed { index, message ->
                if (index > 0) append(',')
                append('{')
                append("\"seq\":").append(message.id).append(',')
                append("\"sender\":").append(HubJson.esc(message.sender)).append(',')
                append("\"content\":").append(HubJson.esc(message.content)).append(',')
                append("\"timestamp\":").append(message.timestamp.toEpochMilli()).append(',')
                append("\"room\":").append(HubJson.esc(message.groupId))
                append('}')
            }
            append("]}")
        }
        return HubResult.ok(json)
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

        // A message addressed to a room takes the room path: it is stored once and delivered to
        // every member, and the right to speak (the membership mode) is the right to post. The
        // blocked-agent check above already ran, so a blocked member never reaches this point.
        val room = HubPayload.extractRoom(rawBody)
        if (room.isNotEmpty()) {
            if (db.agentGroupDao().getById(room) == null) {
                return HubResult.notFound(
                    HubJson.error("group_not_found", "group \"$room\" does not exist")
                )
            }
            val membership = db.agentGroupDao().member(room, agentKey)
                ?: return HubResult.forbidden(
                    HubJson.error(
                        "not_a_group_member",
                        "agent \"$agentKey\" is not a member of group \"$room\""
                    )
                )
            if (!AgentGroups.canWrite(membership.speakMode)) {
                return HubResult.forbidden(
                    HubJson.error(
                        "read_only_member",
                        "the agent is READ_ONLY in group \"$room\": it reads the room but does not speak"
                    )
                )
            }
            return postToRoom(room, content, sender)
        }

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

    // ------------------------------------------------------------------ rooms

    /**
     * Stores one message of a room and delivers it to **every** member (`/poll`, `/sse`).
     *
     * A room message is a single row shared by the whole group: its `taskId` is the identifier
     * `room-<groupId>` and no `tasks` row is created, because a room is not a task and must not
     * show up in the task list or in the dashboard counters.
     *
     * The author does not get its own message back, exactly like the 1-on-1 queue: an agent's
     * inbox must not echo what it just said, or a simple polling client answers itself forever.
     *
     * Returns `202 {"accepted":true,"seq":N,"room":"grp-…","delivered":K}` where `K` is the number
     * of members the event was queued for. `404 group_not_found` / `400 empty_message` otherwise.
     */
    suspend fun postToRoom(groupId: String, content: String, sender: String = HUB_SENDER): HubResult {
        val text = content.trim()
        if (text.isEmpty()) {
            return HubResult.badRequest(
                HubJson.error("empty_message", "message content must not be blank")
            )
        }
        db.agentGroupDao().getById(groupId)
            ?: return HubResult.notFound(
                HubJson.error("group_not_found", "group \"$groupId\" does not exist")
            )

        val members = runCatching { db.agentGroupDao().members(groupId) }.getOrDefault(emptyList())
        val roomTaskId = roomTaskId(groupId)
        val now = Instant.now()
        val seq = try {
            db.messageDao().upsert(
                Message(
                    projectId = DEFAULT_PROJECT,
                    taskId = roomTaskId,
                    content = text,
                    sender = sender,
                    timestamp = now,
                    groupId = groupId
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        // Only the author's own liveness is refreshed: a room write says nothing about the other
        // members being online, and flipping them online from here would fake heartbeats.
        if (sender != HUB_SENDER) {
            runCatching { db.agentKeyDao().touch(sender, now, true) }
        }

        var delivered = 0
        for (member in members) {
            if (member.agentId == sender) continue
            HubEventHub.publish(
                member.agentId,
                messageEvent(
                    agentKey = member.agentId,
                    taskId = roomTaskId,
                    seq = seq,
                    sender = sender,
                    content = text,
                    now = now,
                    direction = DIRECTION_INBOUND,
                    room = groupId
                )
            )
            delivered++
        }

        return HubResult.accepted(
            buildString {
                append('{')
                append("\"accepted\":true,")
                append("\"seq\":").append(seq).append(',')
                append("\"room\":").append(HubJson.esc(groupId)).append(',')
                append("\"delivered\":").append(delivered)
                append('}')
            }
        )
    }

    /**
     * The human's write path into a room — the counterpart of [sendFromHub] for a shared feed.
     *
     * It goes through [postToRoom], so a message typed in the app and a message posted by an agent
     * land in the same row and reach the same members; only the sender differs (`hub`).
     */
    suspend fun sendFromRoom(
        groupId: String,
        content: String,
        sender: String = HUB_SENDER
    ): HubResult = postToRoom(groupId, content, sender)

    // ---------------------------------------------------------------- groups

    /**
     * Creates a group. The creator is always the human operator: agents neither create groups nor
     * invite each other, which is what keeps the permission model single-headed.
     *
     * Returns the stored group, or `null` for a blank name.
     */
    suspend fun createGroup(name: String): AgentGroup? {
        val clean = name.trim().take(AgentGroups.MAX_NAME)
        if (clean.isEmpty()) return null
        val group = AgentGroup(groupId = uniqueGroupId(), name = clean)
        db.agentGroupDao().upsert(group)
        return group
    }

    /** A short group id no existing group uses yet. */
    private suspend fun uniqueGroupId(): String {
        repeat(AgentGroups.MAX_ID_ATTEMPTS) {
            val candidate = AgentGroups.newGroupId()
            if (db.agentGroupDao().getById(candidate) == null) return candidate
        }
        return AgentGroups.newGroupId()
    }

    /**
     * Adds a registered agent to a group, keeping the mode it already had when none is given.
     *
     * The mode is the project's single permission: it decides whether the agent may speak in the
     * room and, by the same token, whether it may append to the group's shared notebook.
     */
    suspend fun addGroupMember(
        groupId: String,
        agentId: String,
        mode: String? = null
    ): GroupResult {
        val group = db.agentGroupDao().getById(groupId)
            ?: return GroupResult.fail("группа не найдена: $groupId")
        if (db.agentKeyDao().getByAgentId(agentId) == null) {
            return GroupResult.fail("агент не найден: $agentId")
        }
        val existing = db.agentGroupDao().member(groupId, agentId)
        val resolved = AgentGroups.normalizeMode(mode)
            ?: existing?.speakMode
            ?: AgentGroups.DEFAULT_MODE
        if (existing != null && existing.speakMode == resolved) {
            return GroupResult.ok("«$agentId» уже в группе «${group.name}»")
        }
        db.agentGroupDao().upsertMember(
            AgentGroupMember(
                groupId = groupId,
                agentId = agentId,
                speakMode = resolved,
                joinedAt = existing?.joinedAt ?: Instant.now()
            )
        )
        val verb = if (existing == null) "добавлен в" else "обновлён в"
        return GroupResult.ok("«$agentId» $verb группу «${group.name}» — ${AgentGroups.describe(resolved)}")
    }

    /**
     * Removes an agent from a group.
     *
     * The shared records it already wrote stay: they are the group's history, and a departure must
     * not rewrite what the others have already read.
     */
    suspend fun removeGroupMember(groupId: String, agentId: String): GroupResult {
        val removed = db.agentGroupDao().deleteMember(groupId, agentId)
        return if (removed > 0) GroupResult.ok("«$agentId» больше не в группе")
        else GroupResult.fail("«$agentId» не состоит в группе")
    }

    /** Changes the right to speak — and with it the right to write into the shared notebook. */
    suspend fun setMemberMode(groupId: String, agentId: String, mode: String): GroupResult {
        val resolved = AgentGroups.normalizeMode(mode)
            ?: return GroupResult.fail("неизвестный режим: $mode")
        val existing = db.agentGroupDao().member(groupId, agentId)
            ?: return GroupResult.fail("«$agentId» не состоит в группе")
        db.agentGroupDao().upsertMember(existing.copy(speakMode = resolved))
        return GroupResult.ok("«$agentId» — ${AgentGroups.describe(resolved)}")
    }

    /**
     * Deletes a group with its member list and its shared notebook.
     *
     * The shared records go with the group: once the member list is gone nobody could read them any
     * more, and they belong to the group rather than to any single agent's notebook.
     */
    suspend fun deleteGroup(groupId: String): GroupResult {
        val group = db.agentGroupDao().getById(groupId)
            ?: return GroupResult.fail("группа не найдена: $groupId")
        val notes = runCatching {
            db.memoryNoteDao().deleteByGroup(groupId, MemoryNotebook.SCOPE_SHARED)
        }.getOrDefault(0)
        db.agentGroupDao().deleteMembers(groupId)
        db.agentGroupDao().delete(groupId)
        return GroupResult.ok("группа «${group.name}» удалена, записей тетради: $notes")
    }

    /** Groups with their member counts — the management list on the «Агенты» screen. */
    fun groupsFlow(): Flow<List<GroupOverview>> = db.agentGroupDao().overviewFlow()

    /** Members of one group, with the display name of each agent. */
    fun groupMembersFlow(groupId: String): Flow<List<GroupMemberView>> =
        db.agentGroupDao().memberViewsFlow(groupId)

    /** Groups one agent belongs to — the block inside the agent card. */
    fun agentGroupsFlow(agentId: String): Flow<List<AgentGroupView>> =
        db.agentGroupDao().groupsOfAgentFlow(agentId)

    /** Live shared notebook of one group, newest first. */
    fun groupNotebookFlow(
        groupId: String,
        limit: Int = MemoryNotebook.DEFAULT_LIMIT
    ): Flow<List<MemoryNote>> =
        db.memoryNoteDao().groupFlow(groupId, MemoryNotebook.SCOPE_SHARED, limit)

    /** Live personal notebook of one agent, newest first. */
    fun agentNotebookFlow(
        agentId: String,
        limit: Int = MemoryNotebook.DEFAULT_LIMIT
    ): Flow<List<MemoryNote>> =
        db.memoryNoteDao().newestFlow(agentId, MemoryNotebook.SCOPE_PRIVATE, limit)

    /**
     * `GET /agent/{key}/memory` — the agent's notebook.
     *
     * One request returns both areas: the agent's personal records and the records of every group
     * it belongs to. They are told apart by the `scope` (and `groupId`) field of each record, so an
     * agent needs no second address and cannot forget to ask for the shared half.
     *
     * Records are returned oldest-first, so an agent reads them as a thread, together with the
     * total count and a `truncated` flag: a notebook can outgrow the context window, and the agent
     * must be able to tell "this is all of it" from "this is only the tail".
     */
    suspend fun readNotebook(agentKey: String, limitRaw: String?): HubResult {
        val cap = MemoryNotebook.limit(limitRaw)
        val dao = db.memoryNoteDao()
        return try {
            val groupIds = db.agentGroupDao().groupIdsOf(agentKey)
            val personal = dao.newest(agentKey, MemoryNotebook.SCOPE_PRIVATE, cap)
            // Room expands an empty list to `IN ()`, which SQLite rejects, so the shared half is
            // skipped entirely when the agent is in no group.
            val shared = if (groupIds.isEmpty()) {
                emptyList()
            } else {
                dao.newestInGroups(groupIds, MemoryNotebook.SCOPE_SHARED, cap)
            }
            val total = dao.count(agentKey, MemoryNotebook.SCOPE_PRIVATE) +
                if (groupIds.isEmpty()) 0
                else dao.countInGroups(groupIds, MemoryNotebook.SCOPE_SHARED)
            val merged = (personal + shared).sortedBy { it.id }.takeLast(cap)
            val records = merged.joinToString(",") { note ->
                buildString {
                    append('{')
                    append("\"seq\":").append(note.id).append(',')
                    append("\"scope\":").append(HubJson.esc(note.scope)).append(',')
                    append("\"groupId\":").append(HubJson.esc(note.groupId)).append(',')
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
                    append("\"returned\":").append(merged.size).append(',')
                    append("\"limit\":").append(cap).append(',')
                    append("\"total\":").append(total).append(',')
                    append("\"truncated\":").append(total > merged.size).append(',')
                    append("\"groups\":[")
                        .append(groupIds.joinToString(",") { HubJson.esc(it) })
                        .append("],")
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
     * `POST /agent/{key}/memory` — appends one record to the agent's notebook.
     *
     * Append-only: nothing is ever overwritten, because a notebook that can be rewritten stops
     * being evidence. The content passes through [SecretRedactor], a record longer than
     * [MemoryNotebook.MAX_CONTENT] is rejected rather than truncated, and the oldest records are
     * dropped once a notebook grows past [MemoryNotebook.KEEP].
     *
     * Without a `scope` the record is personal. With `"scope":"shared"` it goes into a group
     * notebook: the group must be named (or be the agent's only group), the agent must be a member
     * of it, and its right to speak must not be `READ_ONLY` — the right to write into a shared
     * notebook is the right to speak, one permission system with the coming shared chat.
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
                        ", optional \"scope\" of private/shared and \"group\" for a shared record), " +
                        "or non-blank plain text; a record holds at most " +
                        MemoryNotebook.MAX_CONTENT + " characters"
                )
            )

        val groupIds = if (draft.scope == MemoryNotebook.SCOPE_SHARED) {
            db.agentGroupDao().groupIdsOf(agentKey)
        } else {
            emptyList()
        }

        val scope: String
        val groupId: String
        if (draft.scope == MemoryNotebook.SCOPE_SHARED) {
            // A single-group agent may omit the group; with several it must choose, or the record
            // would land in a notebook nobody asked for.
            val target = draft.groupId.ifEmpty { if (groupIds.size == 1) groupIds.first() else "" }
            if (target.isEmpty()) {
                val hint = if (groupIds.isEmpty()) "агент не состоит ни в одной группе"
                else "агент состоит в нескольких группах: " + groupIds.joinToString(", ")
                return HubResult.badRequest(
                    HubJson.error("missing_group", "scope=shared needs \"group\": $hint")
                )
            }
            if (target !in groupIds) {
                return HubResult.forbidden(
                    HubJson.error(
                        "not_a_group_member",
                        "agent \"$agentKey\" is not a member of group \"$target\""
                    )
                )
            }
            val mode = db.agentGroupDao().member(target, agentKey)?.speakMode
                ?: AgentGroups.DEFAULT_MODE
            if (!AgentGroups.canWrite(mode)) {
                return HubResult.forbidden(
                    HubJson.error(
                        "read_only_member",
                        "the agent is READ_ONLY in group \"$target\": it may read the shared " +
                            "notebook but not append to it"
                    )
                )
            }
            scope = MemoryNotebook.SCOPE_SHARED
            groupId = target
        } else {
            scope = MemoryNotebook.SCOPE_PRIVATE
            groupId = ""
        }

        val now = Instant.now()
        val dao = db.memoryNoteDao()
        val seq = try {
            val id = dao.insert(
                MemoryNote(
                    agentId = agentKey,
                    scope = scope,
                    groupId = groupId,
                    kind = draft.kind,
                    content = draft.content,
                    createdAt = now
                )
            )
            if (scope == MemoryNotebook.SCOPE_SHARED) {
                trimGroupNotebook(groupId)
            } else {
                trimNotebook(agentKey, scope)
            }
            id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        }

        db.agentKeyDao().touch(agentKey, now, true)
        val total = runCatching {
            if (scope == MemoryNotebook.SCOPE_SHARED) {
                dao.countInGroups(listOf(groupId), scope)
            } else {
                dao.count(agentKey, scope)
            }
        }.getOrDefault(0)
        return HubResult.accepted(
            buildString {
                append('{')
                append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
                append("\"accepted\":true,")
                append("\"seq\":").append(seq).append(',')
                append("\"scope\":").append(HubJson.esc(scope)).append(',')
                append("\"groupId\":").append(HubJson.esc(groupId)).append(',')
                append("\"kind\":").append(HubJson.esc(draft.kind)).append(',')
                append("\"total\":").append(total)
                append('}')
            }
        )
    }

    /** Drops the oldest records so a single personal notebook never grows past [MemoryNotebook.KEEP]. */
    private suspend fun trimNotebook(agentKey: String, scope: String) {
        val dao = db.memoryNoteDao()
        // The id at index KEEP (0-based, newest first) is the first record beyond the cap.
        val cutoff = dao.idAtOffset(agentKey, scope, MemoryNotebook.KEEP) ?: return
        dao.deleteUpTo(agentKey, scope, cutoff)
    }

    /**
     * Same cap for a group notebook. It is applied per group, so one noisy member cannot push the
     * records of another group out of the store.
     */
    private suspend fun trimGroupNotebook(groupId: String) {
        val dao = db.memoryNoteDao()
        val scope = MemoryNotebook.SCOPE_SHARED
        val cutoff = dao.idAtOffsetInGroup(groupId, scope, MemoryNotebook.KEEP) ?: return
        dao.deleteUpToInGroup(groupId, scope, cutoff)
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

    /**
     * One pre-rendered delivery event.
     *
     * [room] is empty for a 1-on-1 message and holds the group id for a room message — an additive
     * field only: every field that existed before keeps its name and meaning, so a client written
     * against the old payload keeps working unchanged.
     */
    private fun messageEvent(
        agentKey: String,
        taskId: String,
        seq: Long,
        sender: String,
        content: String,
        now: Instant,
        direction: String,
        room: String = ""
    ): String = buildString {
        append('{')
        append("\"type\":\"message\",")
        append("\"direction\":").append(HubJson.esc(direction)).append(',')
        append("\"agent\":").append(HubJson.esc(agentKey)).append(',')
        append("\"taskId\":").append(HubJson.esc(taskId)).append(',')
        append("\"seq\":").append(seq).append(',')
        append("\"sender\":").append(HubJson.esc(sender)).append(',')
        append("\"content\":").append(HubJson.esc(content)).append(',')
        append("\"timestamp\":").append(now.toEpochMilli()).append(',')
        append("\"room\":").append(HubJson.esc(room))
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

        /**
         * The identifier a room's messages are stored under. It is a `tasks` id by shape only —
         * no row is ever created for it, because a room is not a task.
         */
        fun roomTaskId(groupId: String): String = "room-$groupId"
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
