package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.AgentGroup
import com.ridmark.agentbridgehub.data.AgentGroupMember
import com.ridmark.agentbridgehub.data.AgentGroupView
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.AttachedFile
import com.ridmark.agentbridgehub.data.GroupMemberView
import com.ridmark.agentbridgehub.data.GroupOverview
import com.ridmark.agentbridgehub.data.HubKeyStore
import com.ridmark.agentbridgehub.data.KeyEvent
import com.ridmark.agentbridgehub.data.MemoryNote
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.data.TaskEvent
import com.ridmark.agentbridgehub.data.TaskLock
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
        resolveAgent(agentKey)?.status

    /** The stored record of an agent, or `null` when it never registered. */
    suspend fun agentRecord(agentKey: String): AgentKey? =
        resolveAgent(agentKey)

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
        // Идентичность агента — ключ, который он предъявляет. Сначала ищем привязку по хешу
        // ключа: так агент, созданный в хабе (у него есть id и свежий ключ), не превращается
        // в дубль при первом же обращении. По agentId ищем только старые записи, где клиент
        // приходил по читаемому имени вида /agent/agentMinisQA/...
        val existing = resolveAgent(agentKey)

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
            db.agentKeyDao().touch(existing.agentId, now, true)
        }
        return null
    }

    /**
     * Агент, которому принадлежит предъявленный ключ.
     *
     * Порядок важен: привязка по хешу ключа — основная (так работают агенты, созданные в хабе
     * и получившие id), поиск по agentId — совместимость со старыми клиентами, которые
     * приходили по читаемому имени.
     */
    suspend fun resolveAgent(presented: String): AgentKey? =
        db.agentKeyDao().getByHubKeyHash(HubKeys.hash(presented))
            ?: db.agentKeyDao().getByAgentId(presented)

    /** Registers (or re-activates) an agent and returns the stored record. */
    suspend fun registerAgent(agentKey: String, hubKey: String, ip: String): AgentKey {
        HubLog.info("agent", "Регистрация $agentKey с $ip")
        val now = Instant.now()
        val existing = resolveAgent(agentKey)
        val masked = HubKeys.masked(hubKey)
        val boundHash = existing?.hubKeyHash.orEmpty()
        val record = AgentKey(
            id = existing?.id ?: 0L,
            agentId = existing?.agentId ?: agentKey,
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
            isOnline = true,
            // Регистрация «снаружи» — всегда ограниченная область: агент не получает настройки.
            scope = existing?.scope ?: "agent"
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
    suspend fun createAgent(
        displayName: String,
        engine: String = AgentEngines.EXTERNAL,
        providerId: String = ""
    ): CreatedAgent {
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
            isOnline = false,
            // Встроенному агенту нужен полный доступ (он работает внутри хаба), внешнему — нет.
            scope = if (AgentEngines.isBuiltin(engine)) "operator" else "agent",
            engine = AgentEngines.fromId(engine),
            providerId = if (AgentEngines.isBuiltin(engine)) providerId.trim() else ""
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
     * Sets the team role of an agent — the user's «координатор / исполнитель 1 / наблюдатель».
     *
     * The role is not decoration: it decides who may hand out the floor (`@имя` from a coordinator
     * gives another member the word) and whether the agent may write at all (an observer never
     * does). An unknown role id falls back to a plain executor, never to a coordinator.
     *
     * Returns `false` when the id is unknown.
     */
    suspend fun setRole(agentId: String, roleKind: String, roleTitle: String): Boolean {
        val existing = db.agentKeyDao().getByAgentId(agentId) ?: return false
        db.agentKeyDao().upsert(
            existing.copy(
                roleKind = AgentRoles.fromId(roleKind),
                roleTitle = roleTitle.trim().take(ROLE_TITLE_MAX)
            )
        )
        return true
    }

    /**
     * Sets how an agent is answered: `EXTERNAL` (it polls the hub itself) or `BUILTIN` (the app
     * answers for it through a provider of this app).
     *
     * A `BUILTIN` agent with no provider id follows whatever model is active, so switching the
     * engine is never a dead end. The provider id is dropped when the engine goes back to
     * `EXTERNAL` — a stale binding would otherwise reappear if it were switched again.
     */
    suspend fun setAgentEngine(agentId: String, engine: String, providerId: String): Boolean {
        val existing = db.agentKeyDao().getByAgentId(agentId) ?: return false
        val builtin = AgentEngines.isBuiltin(engine)
        db.agentKeyDao().upsert(
            existing.copy(
                engine = AgentEngines.fromId(engine),
                providerId = if (builtin) providerId.trim() else ""
            )
        )
        return true
    }

    /** Engine of an agent (`AgentEngines`); an unknown agent counts as an external one. */
    suspend fun agentEngine(agentId: String): String = runCatching {
        AgentEngines.fromId(db.agentKeyDao().getByAgentId(agentId)?.engine)
    }.getOrDefault(AgentEngines.EXTERNAL)

    /** Provider a built-in agent answers with, or empty when it follows the active model. */
    suspend fun agentProviderId(agentId: String): String = runCatching {
        db.agentKeyDao().getByAgentId(agentId)?.providerId.orEmpty()
    }.getOrDefault("")

    /**
     * Removes an agent from the registry and cleans up **everything** it left behind.
     *
     * Earlier this kept the agent's `tasks`/`messages` history and its key journal as a "journal",
     * but nothing could ever read them again once the hub key was gone: the task counter only grew,
     * the chat history belonged to nobody, and the journal rows were pure orphans. All of it now
     * goes with the agent, together with its **personal notebook** and its **group memberships**
     * (which would otherwise leave dead entries in every member list). Shared records the agent
     * wrote into a group notebook stay: they belong to that group's history, not to the agent.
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
        runCatching {
            db.memoryNoteDao().deleteByAgent(agentId, MemoryNotebook.SCOPE_PRIVATE)
        }
        runCatching {
            db.agentGroupDao().deleteMembershipsOf(agentId)
        }
        // The internal bookkeeping that used to outlive the agent: its task row, its conversation
        // and its key journal. No foreign key ties them to `agents`, so nothing else would ever
        // remove them.
        runCatching { db.messageDao().clearTask(taskIdFor(agentId)) }
        runCatching { db.taskDao().deleteTask(taskIdFor(agentId)) }
        runCatching { db.keyEventDao().deleteByAgentId(agentId) }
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
    /** Агенты одним снимком — для API и бэкапа. */
    suspend fun agents(limit: Int = 200): List<AgentKey> =
        runCatching { db.agentKeyDao().all(limit) }.getOrDefault(emptyList())

    /** Полный архив данных (Ф5): база, настройки, рабочее пространство, навыки. */
    suspend fun backupArchive(): java.io.File {
        val ctx = com.ridmark.agentbridgehub.core.Backup.context()
            ?: throw IllegalStateException("нет контекста приложения для бэкапа")
        return com.ridmark.agentbridgehub.core.Backup.export(ctx, db).getOrThrow()
    }

    /** Агент, которому выдан предъявленный ключ; null — ключ не привязан (Ф5). */
    suspend fun agentByKey(rawKey: String): AgentKey? = runCatching {
        if (rawKey.isBlank()) null
        else db.agentKeyDao().getByHubKeyHash(HubKeys.hash(rawKey))
    }.getOrNull()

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

    // ------------------------------------------------------------ Ф0: project API

    /**
     * `GET /api/v1/projects/{pid}/tasks` — the task rows of one project, newest first.
     *
     * Read-only and honest: an unknown project simply has no rows, which the caller turns into an
     * empty list rather than an error (a client that polls a fresh project must not see 404).
     */
    suspend fun listTasks(projectId: String, limit: Int): HubResult {
        val tasks = try {
            db.taskDao().getByProject(projectId, limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName))
        }
        val json = buildString {
            append('{')
            append("\"projectId\":").append(HubJson.esc(projectId)).append(',')
            append("\"count\":").append(tasks.size).append(',')
            append("\"tasks\":[")
            tasks.forEachIndexed { i, t ->
                if (i > 0) append(',')
                append('{')
                append("\"taskId\":").append(HubJson.esc(t.taskId)).append(',')
                append("\"status\":").append(HubJson.esc(t.status)).append(',')
                append("\"seq\":").append(t.seqNum).append(',')
                append("\"createdAt\":").append(t.createdAt.toEpochMilli()).append(',')
                append("\"updatedAt\":").append(t.updatedAt.toEpochMilli())
                append('}')
            }
            append("]}")
        }
        return HubResult.ok(json)
    }

    /**
     * `GET /api/v1/projects/{pid}` — the project's own counters, nothing else.
     *
     * `files` is deliberately hub-wide: the file vault has no project column yet (Ф3 adds the
     * workspace), and claiming a per-project file count would be a lie.
     */
    suspend fun projectSummary(projectId: String): HubResult {
        val agents = runCatching { db.agentKeyDao().getByProject(projectId) }.getOrDefault(emptyList())
        val tasks = runCatching { db.taskDao().getByProject(projectId, 200) }.getOrDefault(emptyList())
        val messages = runCatching { db.messageDao().countActiveByProject(projectId) }.getOrDefault(0)
        val files = runCatching { db.fileDao().count() }.getOrDefault(0)
        val json = buildString {
            append('{')
            append("\"projectId\":").append(HubJson.esc(projectId)).append(',')
            append("\"agents\":").append(agents.size).append(',')
            append("\"tasks\":").append(tasks.size).append(',')
            append("\"activeTasks\":").append(tasks.count { it.status != STATUS_COMPLETED }).append(',')
            append("\"messages\":").append(messages).append(',')
            append("\"filesHubWide\":").append(files)
            append('}')
        }
        return HubResult.ok(json)
    }

    /** True when at least one agent or task already belongs to [projectId]. */
    suspend fun projectExists(projectId: String): Boolean {
        if (projectId == DEFAULT_PROJECT) return true
        val hasAgent = runCatching { db.agentKeyDao().getByProject(projectId) }.getOrDefault(emptyList()).isNotEmpty()
        if (hasAgent) return true
        return runCatching { db.taskDao().getByProject(projectId, 1) }.getOrDefault(emptyList()).isNotEmpty()
    }

    // ---------------------------------------------------------------- Ф0: locks

    /**
     * `POST /locks` — one holder per target at a time, with an expiry.
     *
     * An active lock is a `409` that names the current holder; an expired one is released first,
     * so a crashed process can never block a task forever. The row is kept after release (with
     * `isActive = 0`) so the history «кто держал» survives.
     */
    suspend fun acquireLock(owner: String, targetId: String, lockType: String, ttlSec: Long): HubResult {
        val holder = owner.trim()
        val target = targetId.trim()
        if (holder.isEmpty() || target.isEmpty()) {
            return HubResult.badRequest(
                HubJson.error("missing_fields", "\"owner\" and one of \"taskId\"/\"targetId\" are required")
            )
        }
        val dao = db.taskLockDao()
        val now = Instant.now()
        val ttl = ttlSec.coerceIn(MIN_LOCK_TTL_SEC, MAX_LOCK_TTL_SEC)
        val current = try {
            dao.getActiveLock(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName))
        }
        if (current != null) {
            if (current.expiresAt.isAfter(now)) {
                return HubResult.conflict(
                    "{\"error\":\"lock_held\",\"message\":\"target is locked\"," +
                        "\"lockId\":${current.id},\"owner\":${HubJson.esc(current.owner)}," +
                        "\"expiresAt\":${current.expiresAt.toEpochMilli()}}"
                )
            }
            runCatching { dao.deactivate(current.id) }
        }
        val expiresAt = now.plusSeconds(ttl)
        val id = try {
            dao.upsert(
                TaskLock(
                    taskId = target,
                    owner = holder,
                    lockType = lockType.ifBlank { "task" },
                    acquiredAt = now,
                    expiresAt = expiresAt,
                    isActive = true
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName))
        }
        val json = "{\"ok\":true,\"lockId\":$id,\"owner\":${HubJson.esc(holder)}," +
            "\"target\":${HubJson.esc(target)},\"lockType\":${HubJson.esc(lockType.ifBlank { "task" })}," +
            "\"expiresAt\":${expiresAt.toEpochMilli()}}"
        return HubResult.ok(json)
    }

    /**
     * `DELETE /locks/{id}` — releases one lock.
     *
     * A caller that names itself as `?owner=` may only release its own lock; without `owner` the
     * hub key alone is enough (the human's key). An already released lock answers `released:false`
     * instead of an error, so a retry is idempotent.
     */
    suspend fun releaseLock(lockIdRaw: String, owner: String?): HubResult {
        val id = lockIdRaw.toLongOrNull()
            ?: return HubResult.badRequest(HubJson.error("bad_lock_id", "lock id must be numeric"))
        val dao = db.taskLockDao()
        val row = try {
            dao.byId(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName))
        } ?: return HubResult.notFound(HubJson.error("lock_not_found", "no lock with id $id"))
        val asked = owner?.trim().orEmpty()
        if (asked.isNotEmpty() && row.owner != asked) {
            return HubResult.forbidden(
                HubJson.error("not_lock_owner", "lock $id is held by \"${row.owner}\"")
            )
        }
        val released = if (row.isActive) dao.deactivate(id) > 0 else false
        return HubResult.ok(
            "{\"ok\":true,\"lockId\":$id,\"released\":$released,\"owner\":${HubJson.esc(row.owner)}}"
        )
    }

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
                append("\"room\":").append(HubJson.esc(message.groupId)).append(',')
                // Additive field: 0 for anything not produced by the in-app responder, which is
                // the only writer that can know the provider's usage.
                append("\"tokens\":{")
                append("\"prompt\":").append(message.promptTokens).append(',')
                append("\"completion\":").append(message.completionTokens).append(',')
                append("\"total\":").append(message.totalTokens)
                append('}')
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
        // every member. The blocked-agent check above already ran, so a blocked member never
        // reaches this point.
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
            if (!mayWriteInRooms(agentKey, membership.speakMode)) {
                return HubResult.forbidden(
                    HubJson.error(
                        "read_only_member",
                        "the agent is READ_ONLY in group \"$room\": it reads the room but does not speak"
                    )
                )
            }
            // Commit 31: the rules of the word. The same verdict the agent saw in its delivery
            // event is applied here, so an agent is never told "you may answer" and then refused.
            val verdict = roomVerdictFor(room, agentKey, membership.speakMode, lastRoomMessage(room))
            if (!verdict.speak) {
                return roomRefusal(room, verdict)
            }
            // A sender name is a display detail, not a permission: an agent must not be able to
            // pass itself off as the human and reset the room's floor by writing "sender":"hub".
            val roomSender = if (sender == HUB_SENDER) agentKey else sender
            return postToRoom(room, content, roomSender, human = false)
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
            DEFAULT_PROJECT, taskId, seq.toInt(), DecisionStatus.APPROVED, agentKey,
            persist = false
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
     * [human] decides two things: a message written from the app resets the room's floor (the
     * human is always outside the queue, see [TurnManager.noteHumanMessage]), while an agent
     * message goes through the counter that stops two agents from ping-ponging
     * ([TurnManager.noteAgentMessage]). The flag is passed explicitly instead of being derived
     * from [sender], because a sender name is client-supplied and must not carry a permission.
     *
     * The author does not get its own message back, exactly like the 1-on-1 queue: an agent's
     * inbox must not echo what it just said, or a simple polling client answers itself forever.
     *
     * Every other member receives the message together with this room's floor verdict — `speak`
     * (may it answer now), `why` (the reason when it may not) and `waitingForHuman` — computed
     * from the very same rule the write gate applies.
     *
     * Returns `202 {"accepted":true,"seq":N,"room":"grp-…","delivered":K,"agentReplies":M,
     * "waitingForHuman":false}`. `404 group_not_found` / `400 empty_message` otherwise.
     */
    suspend fun postToRoom(
        groupId: String,
        content: String,
        sender: String = HUB_SENDER,
        human: Boolean = false,
        promptTokens: Int = 0,
        completionTokens: Int = 0,
        totalTokens: Int = 0
    ): HubResult {
        val text = content.trim()
        if (text.isEmpty()) {
            return HubResult.badRequest(
                HubJson.error("empty_message", "message content must not be blank")
            )
        }
        HubLog.info("room", "Запись в комнату $groupId от $sender (${text.length} симв.)")
        db.agentGroupDao().getById(groupId)
            ?: return HubResult.notFound(
                HubJson.error("group_not_found", "group \"$groupId\" does not exist")
            )

        val members = runCatching { db.agentGroupDao().members(groupId) }.getOrDefault(emptyList())
        // Ф4.2: после записи в комнату внешние участники попадают под ожидание — если не
        // ответят до срока, комната сама скажет человеку (RoomWatch.tick).
        val externalMembers = members.mapNotNull { member ->
            val record = runCatching { db.agentKeyDao().getByAgentId(member.agentId) }.getOrNull()
            record?.agentId?.takeIf { !AgentEngines.isBuiltin(it) }
        }
        val roomTaskId = roomTaskId(groupId)
        val now = Instant.now()

        // Two writers cannot slip into the same room at the same instant: the room is a task-like
        // resource for the lock manager that already existed in the project but had never been
        // used. The lock is released right after the row is stored, so it only guards the write.
        val lockHolder = if (human) HUB_SENDER else sender
        val locked = roomLocks.acquireLock(roomTaskId, lockHolder, now.plusSeconds(ROOM_LOCK_SECONDS))
        if (!locked) {
            return HubResult.conflict(
                HubJson.error("room_busy", "another message is being written to this room; retry")
            )
        }
        val seq = try {
            db.messageDao().upsert(
                Message(
                    projectId = DEFAULT_PROJECT,
                    taskId = roomTaskId,
                    content = text,
                    sender = sender,
                    timestamp = now,
                    groupId = groupId,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    totalTokens = totalTokens
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(
                HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName)
            )
        } finally {
            roomLocks.releaseLock(roomTaskId, lockHolder)
        }

        // The floor moves *before* the events are rendered: the second agent reply in a row is the
        // one that puts the room into "waiting for the human", and its recipients must already see
        // speak:false instead of a stale "go ahead".
        val turn = if (human) {
            TurnManager.noteHumanMessage(groupId)
            TurnManager.room(groupId)
        } else {
            TurnManager.noteAgentMessage(groupId, sender)
        }

        // Only the author's own liveness is refreshed: a room write says nothing about the other
        // members being online, and flipping them online from here would fake heartbeats.
        if (!human) {
            runCatching { db.agentKeyDao().touch(sender, now, true) }
        }

        val stored = Message(
            id = seq,
            projectId = DEFAULT_PROJECT,
            taskId = roomTaskId,
            content = text,
            timestamp = now,
            sender = sender,
            groupId = groupId
        )

        var delivered = 0
        for (member in members) {
            if (member.agentId == sender) continue
            val verdict = roomVerdictFor(groupId, member.agentId, member.speakMode, stored)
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
                    room = groupId,
                    speak = verdict.speak,
                    why = verdict.why,
                    waitingForHuman = turn.waitingForHuman
                )
            )
            delivered++
        }

        // Ф4.2: ответ внешнего участника снимает его из ожидания, а остальные, наоборот,
        // попадают под новый срок — эскалация считается от последней реплики в комнате.
        if (!AgentEngines.isBuiltin(sender) && sender.startsWith("agent-")) {
            RoomWatch.satisfied(groupId, sender)
        }
        val stillExpected = externalMembers.filter { it != sender }
        if (stillExpected.isNotEmpty()) RoomWatch.expect(groupId, stillExpected)

        return HubResult.accepted(
            buildString {
                append('{')
                append("\"accepted\":true,")
                append("\"seq\":").append(seq).append(',')
                append("\"room\":").append(HubJson.esc(groupId)).append(',')
                append("\"delivered\":").append(delivered).append(',')
                append("\"agentReplies\":").append(turn.agentReplies).append(',')
                append("\"waitingForHuman\":").append(turn.waitingForHuman)
                append('}')
            }
        )
    }

    /**
     * The human's write path into a room — the counterpart of [sendFromHub] for a shared feed.
     *
     * It goes through [postToRoom] with `human = true`, so a message typed in the app and a message
     * posted by an agent land in the same row and reach the same members; the human is also the one
     * who hands the room back to the agents (the floor counter resets on every human message).
     */
    suspend fun sendFromRoom(
        groupId: String,
        content: String,
        sender: String = HUB_SENDER
    ): HubResult = postToRoom(groupId, content, sender, human = true)

    // ---------------------------------------------------------- the rules of the word

    /**
     * Mutual exclusion for room writes — the project's long-unused [TaskLockManager], wired in at
     * last. The lock lives only for the duration of one insert, so it cannot wedge a room.
     */
    private val roomLocks = TaskLockManager()

    /** The newest message of a room, or `null` when nobody has spoken there yet. */
    private suspend fun lastRoomMessage(groupId: String): Message? = runCatching {
        db.messageDao().getByGroupId(groupId, 1).firstOrNull()
    }.getOrNull()

    /** Display name of an agent, falling back to its id when the row is gone. */
    private suspend fun displayNameOf(agentId: String): String = runCatching {
        db.agentKeyDao().getByAgentId(agentId)?.displayName?.takeIf { it.isNotBlank() } ?: agentId
    }.getOrDefault(agentId)

    /**
     * The agent that currently holds the word among the members with a permanent one.
     *
     * FIFO: members are read in the order they joined the room, and the first one that is not the
     * sender of [last] is at the head. `MENTION_ONLY` members are never in this queue — they are
     * addressed by name instead, which is what lets an explicitly called agent answer at once
     * instead of waiting behind a silent permanent speaker.
     */
    private suspend fun activeTurnHolder(groupId: String, last: Message?): String {
        val members = runCatching { db.agentGroupDao().members(groupId) }.getOrDefault(emptyList())
        return members.firstOrNull {
            it.speakMode == AgentGroups.MODE_ACTIVE && it.agentId != last?.sender
        }?.agentId.orEmpty()
    }

    /** The verdict for [agentId] in [groupId] given the current floor state and the last message. */
    private suspend fun roomVerdictFor(
        groupId: String,
        agentId: String,
        mode: String,
        last: Message?
    ): Floor.Verdict {
        // A role can only take rights away: an observer is read-only in every room, whatever its
        // own mode says. The mode itself stays untouched in the database, so clearing the role
        // restores exactly what the operator had configured.
        val role = roleKindOf(agentId)
        val effectiveMode = if (AgentRoles.canSpeak(role)) mode else AgentGroups.MODE_READ_ONLY
        // Handing out the floor is a coordinator's right: the human always has it, an agent only
        // with the LEAD role. A plain executor may still address someone with «@имя», but its
        // mention does not open the floor for them.
        val mentioned = last != null &&
            last.sender != agentId &&
            mayAssignFrom(last.sender) &&
            Floor.mentions(last.content, listOf(agentId, displayNameOf(agentId)))
        val turn = TurnManager.room(groupId)
        return Floor.verdict(
            mode = effectiveMode,
            mentioned = mentioned,
            waitingForHuman = turn.waitingForHuman,
            stopped = TurnManager.isStopped(),
            turnHolder = if (effectiveMode == AgentGroups.MODE_ACTIVE) activeTurnHolder(groupId, last) else "",
            agentId = agentId,
            // Пауза комнаты и пауза агента одинаково лишают слова: обе — решение человека.
            paused = com.ridmark.agentbridgehub.data.RoomPrefs.isRoomPaused(groupId) ||
                com.ridmark.agentbridgehub.data.RoomPrefs.isAgentPaused(agentId)
        )
    }

    /** Role of an agent (`AgentRoles`); an unknown agent counts as a plain executor. */
    private suspend fun roleKindOf(agentId: String): String = runCatching {
        AgentRoles.fromId(db.agentKeyDao().getByAgentId(agentId)?.roleKind)
    }.getOrDefault(AgentRoles.MEMBER)

    /** Display role of an agent: the operator's label, or the role's default name. */
    private suspend fun roleTitleOf(agentId: String): String = runCatching {
        val stored = db.agentKeyDao().getByAgentId(agentId)?.roleTitle.orEmpty()
        stored.takeIf { it.isNotBlank() } ?: AgentRoles.defaultTitle(roleKindOf(agentId))
    }.getOrDefault(AgentRoles.defaultTitle(AgentRoles.MEMBER))

    /** The human always may hand out the floor; among agents only a coordinator may. */
    private suspend fun mayAssignFrom(sender: String): Boolean =
        sender == HUB_SENDER || AgentRoles.canAssign(roleKindOf(sender))

    /** True when the agent may write in rooms at all: the mode allows it and the role is not OBSERVER. */
    private suspend fun mayWriteInRooms(agentId: String, mode: String): Boolean =
        AgentGroups.canWrite(mode) && AgentRoles.canSpeak(roleKindOf(agentId))

    /**
     * Turns a refusal into the answer the agent gets.
     *
     * `READ_ONLY` keeps its historical `403 read_only_member`; every other refusal is a `409`,
     * because the request itself is valid — the room simply is not ready for it right now. The
     * body carries `why`, the readable reason, and `turn`, the member that currently holds the
     * word, so an agent can wait instead of retrying blindly.
     */
    private fun roomRefusal(groupId: String, verdict: Floor.Verdict): HubResult {
        val code = if (verdict.why == Floor.WHY_READ_ONLY) {
            "read_only_member"
        } else {
            verdict.why.ifEmpty { "cannot_speak" }
        }
        val json = buildString {
            append('{')
            append("\"error\":").append(HubJson.esc(code)).append(',')
            append("\"room\":").append(HubJson.esc(groupId)).append(',')
            append("\"why\":").append(HubJson.esc(verdict.why)).append(',')
            append("\"turn\":").append(HubJson.esc(verdict.turn)).append(',')
            append("\"message\":").append(HubJson.esc(Floor.describe(verdict.why)))
            append('}')
        }
        return if (verdict.why == Floor.WHY_READ_ONLY) HubResult.forbidden(json)
        else HubResult.conflict(json)
    }

    /**
     * Floor state of every room the agent belongs to, as a ready JSON array for the connection
     * card: the mode it holds there, whether it may speak now, and why not when it may not.
     */
    suspend fun roomFloorJson(agentKey: String): String {
        val groupIds = runCatching { db.agentGroupDao().groupIdsOf(agentKey) }.getOrDefault(emptyList())
        if (groupIds.isEmpty()) return ""
        val entries = groupIds.mapNotNull { groupId ->
            val group = runCatching { db.agentGroupDao().getById(groupId) }.getOrNull() ?: return@mapNotNull null
            val membership = runCatching { db.agentGroupDao().member(groupId, agentKey) }.getOrNull()
                ?: return@mapNotNull null
            val verdict = roomVerdictFor(groupId, agentKey, membership.speakMode, lastRoomMessage(groupId))
            buildString {
                append('{')
                append("\"room\":").append(HubJson.esc(groupId)).append(',')
                append("\"name\":").append(HubJson.esc(group.name)).append(',')
                append("\"mode\":").append(HubJson.esc(membership.speakMode)).append(',')
                append("\"speak\":").append(verdict.speak).append(',')
                append("\"why\":").append(HubJson.esc(verdict.why)).append(',')
                append("\"turn\":").append(HubJson.esc(verdict.turn)).append(',')
                append("\"agentReplies\":").append(TurnManager.room(groupId).agentReplies).append(',')
                append("\"waitingForHuman\":").append(TurnManager.room(groupId).waitingForHuman)
                append('}')
            }
        }
        return entries.joinToString(",", prefix = "[", postfix = "]")
    }

    /** One member of a room with its floor verdict — the shape the room panel renders. */
    data class RoomMemberFloor(
        val agentId: String,
        val displayName: String,
        val mode: String,
        val speak: Boolean,
        val why: String,
        /** Display role of the member (`AgentRoles`), shown in the panel and given to the agent. */
        val roleTitle: String = "",
        /** Человек приостановил именно этого агента или всю комнату (Ф4.2). */
        val paused: Boolean = false
    )

    /**
     * The floor of one room as the room panel shows it.
     *
     * It is a snapshot rather than a flow: the panel recomputes it whenever the room feed grows or
     * the hub-wide stop flag changes, which is exactly when the answer can differ. [stopped] is
     * the hub-wide «СТОП ВСЁ» flag, repeated here so the panel can say *why* nobody may speak.
     */
    data class RoomFloorSnapshot(
        val roomId: String,
        val stopped: Boolean,
        val agentReplies: Int,
        val lastAgent: String,
        val waitingForHuman: Boolean,
        val members: List<RoomMemberFloor>,
        /** Комната на паузе (Ф4.2) — отдельно от hub-wide [stopped], чтобы панель сказала почему. */
        val paused: Boolean = false,
        /** Внешние участники, ответа которых комната ждёт, и срок ожидания (Ф4.2). */
        val expecting: List<String> = emptyList(),
        val expectUntil: Long = 0L
    )

    /**
     * Current floor of [groupId] for the room panel — computed with the very same rule the write
     * gate applies ([roomVerdictFor]), so what the screen shows and what an agent is told agree.
     */
    suspend fun roomFloorSnapshot(groupId: String): RoomFloorSnapshot {
        val members = runCatching { db.agentGroupDao().members(groupId) }.getOrDefault(emptyList())
        val last = lastRoomMessage(groupId)
        val turn = TurnManager.room(groupId)
        return RoomFloorSnapshot(
            roomId = groupId,
            stopped = TurnManager.isStopped(),
            paused = com.ridmark.agentbridgehub.data.RoomPrefs.isRoomPaused(groupId),
            expecting = RoomWatch.pending(groupId)?.agents?.toList().orEmpty(),
            expectUntil = RoomWatch.pending(groupId)?.deadline ?: 0L,
            agentReplies = turn.agentReplies,
            lastAgent = turn.lastAgent,
            waitingForHuman = turn.waitingForHuman,
            members = members.map { member ->
                val verdict = roomVerdictFor(groupId, member.agentId, member.speakMode, last)
                RoomMemberFloor(
                    agentId = member.agentId,
                    displayName = displayNameOf(member.agentId),
                    mode = member.speakMode,
                    speak = verdict.speak,
                    why = verdict.why,
                    roleTitle = roleTitleOf(member.agentId),
                    paused = com.ridmark.agentbridgehub.data.RoomPrefs.isAgentPaused(member.agentId) ||
                        com.ridmark.agentbridgehub.data.RoomPrefs.isRoomPaused(groupId)
                )
            }
        )
    }

    /**
     * «СТОП ВСЁ» — the operator stops every agent in the hub.
     *
     * The stop is a gate on the **agent** write path only: the human keeps writing (the app path
     * never consults it), and rooms answer `409 stopped` until [resumeAgents] is called. Agents in
     * 1-on-1 threads are unaffected — the floor belongs to rooms.
     */
    fun stopAllAgents() = TurnManager.stopAll()

    /** Lifts the hub-wide stop (and any "paused for user" state) so agents may speak again. */
    fun resumeAgents() = TurnManager.reset()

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
        // The room's floor dies with the room: keeping a "waiting for the human" counter for a
        // group id that no longer exists would only leak memory and confuse /health diagnostics.
        TurnManager.resetRoom(groupId)
        return GroupResult.ok("группа «${group.name}» удалена, записей тетради: $notes")
    }

    /** Groups with their member counts — the management list on the «Агенты» screen. */
    fun groupsFlow(): Flow<List<GroupOverview>> = db.agentGroupDao().overviewFlow()

    /** Display name of a group, falling back to its id when the row is gone. */
    suspend fun groupName(groupId: String): String =
        runCatching { db.agentGroupDao().getById(groupId)?.name?.takeIf { it.isNotBlank() } }
            .getOrNull() ?: groupId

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
            if (!mayWriteInRooms(agentKey, mode)) {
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
     * Live conversation of a room, oldest first — the context the in-app responder sends to the
     * provider when it answers as one of the members.
     *
     * Read from the same rows the room feed renders, so what the agent "sees" in the prompt is
     * exactly what the human sees on screen.
     */
    suspend fun roomConversation(groupId: String, limit: Int = 20): List<Message> =
        db.messageDao().getByGroupId(groupId, limit).reversed()

    /**
     * Stores a message authored by the agent itself (the in-app auto-responder) and refreshes
     * the task row.
     *
     * Shares the storage rules with [handleMessage] but deliberately does **not** publish a
     * delivery event: the agent's queue is its inbox, and echoing an agent's own answer back
     * would make any simple polling client answer itself forever.
     */
    suspend fun postAgentReply(
        agentKey: String,
        content: String,
        promptTokens: Int = 0,
        completionTokens: Int = 0,
        totalTokens: Int = 0
    ): HubResult {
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
                    timestamp = now,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    totalTokens = totalTokens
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
        // The orchestrator only knows the id and the status, so it must not rebuild the row from
        // scratch: doing that used to reset the human title, assignee, priority and due date that
        // the board had just set. Copy the stored row and touch only the fields it owns.
        val row = (existing ?: Task(
            projectId = DEFAULT_PROJECT,
            taskId = taskId,
            createdAt = now
        )).copy(
            status = status,
            seqNum = seq,
            lastRefreshAt = now,
            updatedAt = now
        )
        db.taskDao().upsert(row)
        if (existing == null || existing.status != status) {
            // Same trail the board and the tools write, so «кто перевёл» has one answer.
            runCatching {
                db.taskEventDao().insert(
                    TaskEvent(
                        taskId = taskId,
                        at = now,
                        actor = "оркестратор",
                        fromStatus = existing?.status,
                        toStatus = status,
                        note = if (existing == null) "задача оркестратора" else "статус от оркестратора"
                    )
                )
            }
        }
    }



    // --------------------------------------------------------------- compaction

    /**
     * Folds the old part of one conversation into a single summary row.
     *
     * What the brief (§10) asked for: `SUMMARY` messages plus an `is_archived` flag. The summary is
     * written by the hub itself (no model call, so it costs nothing and cannot fail on a provider),
     * and every folded row gets `isArchived = 1` — kept in the journal, invisible to the chat and
     * to the model. Nothing is ever deleted by this action.
     */
    suspend fun compactHistory(groupId: String?, taskId: String?, keepRaw: String?): HubResult {
        val scopeTask = when {
            !groupId.isNullOrBlank() -> roomTaskId(groupId)
            !taskId.isNullOrBlank() -> taskId
            else -> return HubResult.badRequest(
                HubJson.error("bad_scope", "pass groupId (room) or taskId")
            )
        }
        val keep = keepRaw?.toIntOrNull()?.coerceIn(COMPACT_KEEP_MIN, COMPACT_KEEP_MAX)
            ?: COMPACT_KEEP_MESSAGES
        val active = runCatching { db.messageDao().getActiveAsc(scopeTask, COMPACT_SCAN_LIMIT) }
            .getOrElse { return HubResult.unavailable(HubJson.error("storage_failure", it.message ?: "read failed")) }
        if (active.size <= keep + 1) {
            return HubResult.ok(
                "{\"compacted\":false,\"reason\":\"too_short\",\"active\":" + active.size +
                    ",\"keep\":" + keep + "}"
            )
        }
        val folded = active.dropLast(keep)
        val cutoff = folded.last().id
        val now = Instant.now()
        val summary = buildString {
            append("📝 Сводка истории (архив): ").append(folded.size).append(" сообщ.\n")
            append("Последние ").append(keep).append(" сообщений оставлены как есть.\n")
            folded.forEach { message ->
                val who = when {
                    message.sender == HUB_SENDER -> "хаб"
                    message.sender == "user" -> "человек"
                    else -> message.sender
                }
                val line = message.content.replace('\n', ' ').trim()
                append("- ").append(who).append(": ").append(line.take(SUMMARY_LINE_CHARS))
                append('\n')
            }
        }.trim()
        val summaryId = try {
            db.messageDao().upsert(
                Message(
                    projectId = DEFAULT_PROJECT,
                    taskId = scopeTask,
                    content = summary,
                    sender = HUB_SENDER,
                    timestamp = now,
                    groupId = groupId ?: ""
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HubResult.unavailable(HubJson.error("storage_failure", e.message ?: e.javaClass.simpleName))
        }
        val archived = try {
            db.messageDao().archiveUpTo(scopeTask, cutoff)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            0
        }
        HubLog.info("hub", "Сжатие истории $scopeTask: сводка #$summaryId, в архив $archived")
        return HubResult.ok(
            "{\"compacted\":true,\"archived\":" + archived + ",\"keep\":" + keep +
                ",\"summaryMessageId\":" + summaryId + "}"
        )
    }

    /** `GET /compact` is not a thing; this is what the chat shows before compacting. */
    suspend fun compactionStats(groupId: String?, taskId: String?): Pair<Int, Int> {
        val scopeTask = when {
            !groupId.isNullOrBlank() -> roomTaskId(groupId)
            !taskId.isNullOrBlank() -> taskId
            else -> return 0 to 0
        }
        val active = runCatching { db.messageDao().getActiveAsc(scopeTask, COMPACT_SCAN_LIMIT) }
            .getOrDefault(emptyList())
        val archived = runCatching { db.messageDao().archivedCount(scopeTask) }.getOrDefault(0)
        return active.size to archived
    }

    // --------------------------------------------------------------- decisions

    /**
     * `POST /decisions?hubKey=…` with `{"messageId":12,"status":"APPROVED","comment":"…"}`.
     *
     * The decision belongs to the message's task, and the human who pressed the button is the
     * author; the route passes a fixed `"человек"` for the API case. The trail is appended to
     * `filesDir/memory/DECISIONS.md` (see [DecisionManager]).
     */
    suspend fun recordMessageDecision(
        messageIdRaw: String?,
        statusRaw: String?,
        comment: String?,
        decidedBy: String
    ): HubResult {
        val messageId = messageIdRaw?.trim()?.toLongOrNull()
            ?: return HubResult.badRequest(HubJson.error("bad_message", "messageId must be a number"))
        val message = db.messageDao().byId(messageId)
            ?: return HubResult.notFound(HubJson.error("message_not_found", "there is no message with id $messageId"))
        val status = DecisionStatus.parse(statusRaw)
            ?: return HubResult.badRequest(
                HubJson.error("bad_status", "status must be APPROVED, REJECTED or SUPERSEDED")
            )
        val decision = decisions.recordDecision(
            projectId = DEFAULT_PROJECT,
            taskId = message.taskId,
            seqNum = messageId.toInt(),
            status = status,
            decidedBy = decidedBy,
            comment = comment?.trim()?.takeIf { it.isNotEmpty() }
        )
        return HubResult.ok(decisionJson(decision))
    }

    /** `GET /decisions?hubKey=…` — newest first, plus the raw trail for a human reader. */
    suspend fun decisionsJson(limitRaw: String?): HubResult {
        val limit = limitRaw?.toIntOrNull()?.coerceIn(1, 200) ?: DECISION_LIST_LIMIT
        val rows = decisions.recent(limit)
        val json = buildString {
            append('{')
            append("\"count\":").append(rows.size).append(',')
            append("\"file\":").append(HubJson.esc(DecisionManager.FILE_NAME)).append(',')
            append("\"decisions\":[")
            rows.forEachIndexed { i, decision ->
                if (i > 0) append(',')
                append(decisionJson(decision, withMarkdown = true))
            }
            append("]}")
        }
        return HubResult.ok(json)
    }

    /** The whole DECISIONS.md, for the UI section that shows the trail. */
    fun decisionTrail(): String = decisions.readTrail()

    private fun decisionJson(decision: Decision, withMarkdown: Boolean = false): String = buildString {
        append('{')
        append("\"taskId\":").append(HubJson.esc(decision.taskId)).append(',')
        append("\"seq\":").append(decision.seqNum).append(',')
        append("\"status\":").append(HubJson.esc(decision.status.name)).append(',')
        append("\"decidedBy\":").append(HubJson.esc(decision.decidedBy)).append(',')
        append("\"decidedAt\":").append(decision.decidedAt.toEpochMilli()).append(',')
        append("\"comment\":").append(HubJson.esc(decision.comment))
        if (withMarkdown) {
            append(',')
            append("\"line\":").append(HubJson.esc(decision.toMarkdown()))
        }
        append('}')
    }

    // ------------------------------------------------------------------- files

    /**
     * §7 «прочитано»: records that [agentKey] actually read the given messages.
     *
     * A message is only marked when it really belongs to this agent — its own 1-on-1 thread
     * (`task-<agentKey>`) or a room the agent is a member of. Anything else is counted as
     * `skipped` instead of being silently accepted, so a client cannot mark another agent's
     * inbox as read. The first ack wins: [com.ridmark.agentbridgehub.data.MessageDao.markRead]
     * only touches rows with `readAt IS NULL`, so a re-sent ack does not rewrite history.
     */
    suspend fun markRead(agentKey: String, ids: List<Long>): HubResult {
        if (ids.isEmpty()) {
            return HubResult.badRequest(HubJson.error("missing_ids", "at least one message id is required"))
        }
        val ownThread = "task-$agentKey"
        val roomPrefix = "room-"
        val at = System.currentTimeMillis()
        var marked = 0
        var skipped = 0
        var missing = 0
        ids.distinct().take(200).forEach { id ->
            val row = runCatching { db.messageDao().byId(id) }.getOrNull()
            if (row == null) {
                missing++
                return@forEach
            }
            val mine = row.taskId == ownThread ||
                (row.sender == agentKey) ||
                (row.taskId.startsWith(roomPrefix) && runCatching {
                    db.agentGroupDao().member(row.taskId.removePrefix(roomPrefix), agentKey) != null
                }.getOrDefault(false))
            if (!mine) {
                skipped++
                return@forEach
            }
            val touched = runCatching { db.messageDao().markRead(id, at) }.getOrDefault(0)
            if (touched > 0) marked++
        }
        if (marked > 0) {
            HubLog.info("agent", "${agentKey}: отмечено прочитанным $marked сообщ.")
        }
        // `readAt` is the stored value, not the clock: a repeated ack must not look like a
        // fresh read (the DAO already refuses to overwrite it).
        val stored = runCatching { db.messageDao().byId(ids.first())?.readAt }.getOrNull()
        val json = "{\"marked\":" + marked + ",\"skipped\":" + skipped +
            ",\"missing\":" + missing +
            ",\"readAt\":" + (stored?.toString() ?: "null") + "}"
        return HubResult.ok(json)
    }

    /**
     * `GET /files?limit=N` — the hub's shared file vault.
     *
     * One vault for the whole hub: a file uploaded from the app or by any agent is visible to
     * every participant, because a hub is a shared workspace, not a mailbox. Nothing here is
     * agent-scoped, so no hub key of another agent is exposed — only the file metadata.
     */
    suspend fun listFiles(limitRaw: String?): HubResult {
        val limit = limitRaw?.toIntOrNull()?.coerceIn(1, 200) ?: FILE_LIST_LIMIT
        val rows = FileVault.list(db, limit)
        val json = buildString {
            append('{')
            append("\"count\":").append(rows.size).append(',')
            append("\"files\":[")
            rows.forEachIndexed { i, row ->
                if (i > 0) append(',')
                append(fileJson(row, withPreview = false))
            }
            append("]}")
        }
        return HubResult.ok(json)
    }

    /**
     * `POST /files?name=…` — the raw request body is the file.
     *
     * Raw bytes instead of multipart on purpose: an external agent is a script, and
     * `curl --data-binary @file` is the one upload form every shell already has. The body is
     * capped by [FileVault.MAX_BYTES] before anything touches the disk.
     */
    suspend fun saveFile(name: String?, mime: String?, bytes: ByteArray): HubResult {
        if (bytes.isEmpty()) {
            return HubResult.badRequest(HubJson.error("empty_file", "the request body must contain the file bytes"))
        }
        if (bytes.size.toLong() > FileVault.MAX_BYTES) {
            return HubResult.badRequest(
                HubJson.error("file_too_large", "a file must be at most ${FileVault.MAX_BYTES} bytes")
            )
        }
        val saved = FileVault.save(db, name ?: "file.bin", mime, bytes)
            ?: return HubResult.unavailable(HubJson.error("storage_failure", "the file could not be stored"))
        // §10: an uploaded image is OCR-ed straight away so agents get `text` without asking twice.
        // Auto-OCR unless the operator switched it off; the lazy path in FileVault still
        // recognises a stored image on first read, so the setting only changes when it runs.
        val wantsOcr = saved.isImage && com.ridmark.agentbridgehub.data.VoicePrefs.ocrAuto()
        val row = if (wantsOcr) FileVault.runOcr(db, saved) else saved
        return HubResult.ok(fileJson(row, withPreview = false))
    }

    /** The stored row behind `GET /files/{id}` — the route streams the bytes itself. */
    suspend fun fileRow(idRaw: String?): AttachedFile? =
        FileVault.find(db, idRaw?.toLongOrNull() ?: -1L)

    /**
     * Recognised text of an image (lazily OCR-ed on first call), or the head of a text file.
     *
     * `GET /files/{id}?text=true` and the «Файлы хаба» screen both go through here, so the two can
     * never disagree about what a file says.
     */
    suspend fun fileText(idRaw: String?): String? {
        val row = fileRow(idRaw) ?: return null
        return FileVault.textOf(db, row)
    }

    /** `DELETE /files/{id}` — removes the row and the bytes. */
    suspend fun deleteFile(idRaw: String?): HubResult {
        val id = idRaw?.toLongOrNull()
            ?: return HubResult.badRequest(HubJson.error("bad_id", "the file id must be a number"))
        if (!FileVault.delete(db, id)) {
            return HubResult.notFound(HubJson.error("file_not_found", "there is no file with id $id"))
        }
        return HubResult.ok("{\"deleted\":true,\"id\":$id}")
    }

    /** One file as JSON: metadata plus, for text, the head of the content. */
    private fun fileJson(row: AttachedFile, withPreview: Boolean): String = buildString {
        append('{')
        append("\"id\":").append(row.id).append(',')
        append("\"name\":").append(HubJson.esc(row.filename)).append(',')
        append("\"size\":").append(row.size).append(',')
        append("\"mime\":").append(HubJson.esc(row.mimeType)).append(',')
        append("\"isImage\":").append(row.isImage).append(',')
        append("\"url\":").append(HubJson.esc("/files/${row.id}?hubKey=<hubKey>"))
        append(",\"ocrDone\":").append(row.ocrDone)
        if (row.extractedText != null) {
            append(",\"ocrChars\":").append(row.extractedText.length)
        }
        if (withPreview) {
            append(',')
            append("\"text\":").append(HubJson.esc(FileVault.readText(row)))
        }
        append('}')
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
        room: String = "",
        speak: Boolean = true,
        why: String = Floor.WHY_NONE,
        waitingForHuman: Boolean = false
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
        // The rules of the word are only meaningful in a room: a 1-on-1 event keeps exactly the
        // shape it had before (room is the only addition), so an old client sees nothing new.
        if (room.isNotEmpty()) {
            append(',')
            append("\"speak\":").append(speak).append(',')
            append("\"why\":").append(HubJson.esc(why)).append(',')
            append("\"waitingForHuman\":").append(waitingForHuman)
        }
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

        /** Task status that no longer counts as active in the project summary. */
        const val STATUS_COMPLETED = "COMPLETED"

        /** Lock lifetime bounds for `POST /locks` (seconds). */
        const val MIN_LOCK_TTL_SEC = 10L
        const val MAX_LOCK_TTL_SEC = 86_400L

        /** How many journal entries the agent card shows / loads. */
        const val KEY_JOURNAL_LIMIT = 5

        /** Longest free-text role label an agent may carry (see [setRole]). */
        const val ROLE_TITLE_MAX = 40

        /** Hub key journal event names (see `data.KeyEvent`). */
        const val EVENT_CREATED = "CREATED"
        const val EVENT_ROTATED = "ROTATED"
        const val EVENT_DELETED = "DELETED"
        const val EVENT_BLOCKED = "BLOCKED"
        const val EVENT_UNBLOCKED = "UNBLOCKED"

        const val MAX_HISTORY = 100

        /** Compaction: default/maximum messages kept live, scan window, summary line budget. */
        const val COMPACT_KEEP_MESSAGES = 20
        const val COMPACT_KEEP_MIN = 2
        const val COMPACT_KEEP_MAX = 100
        const val COMPACT_SCAN_LIMIT = 2000
        const val SUMMARY_LINE_CHARS = 160

        /** Page size of the decision list (`GET /decisions`). */
        const val DECISION_LIST_LIMIT = 50

        /** Default/maximum page of the file vault list (`GET /files`). */
        const val FILE_LIST_LIMIT = 100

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

        /** Lifetime of the short lock that guards one room write, in seconds. */
        private const val ROOM_LOCK_SECONDS = 10L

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
