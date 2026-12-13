package com.ridmark.agentbridgehub.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

@Entity(tableName = "projects")
data class Project(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val url: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "tasks")
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: String,
    val taskId: String,
    val seqNum: Long = 0L,
    val status: String = "PENDING",
    /** Human title of the task; the card shows it instead of a bare `task-<agent>` id. */
    val title: String = "",
    /** Who owns the work: an agent id, `human`, or empty when nobody was assigned yet. */
    val assignee: String = "",
    /** `low` / `normal` / `high` — used for sorting and the card badge. */
    val priority: String = "normal",
    /** Optional deadline, epoch millis; `null` means «без срока». */
    val dueAt: Long? = null,
    val httpCode: Int = -1,
    val balanceUsd: Double = 0.0,
    val freeDailyRequests: Int = 20,
    val freeMonthlyCredits: Int = 50,
    val usedDailyRequests: Int = 0,
    val usedMonthlyCredits: Int = 0,
    val lastRefreshAt: Instant = Instant.now(),
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
    val metadata: String? = null
)

/**
 * One message of a conversation.
 *
 * [groupId] tells the two kinds apart: empty means a personal 1-on-1 exchange (the agent's own
 * `task-<agentId>` thread, exactly as before), non-empty means a message of a **room** — a group
 * from `agent_groups` — where one row is the common feed of every member. A room message carries
 * `taskId = "room-<groupId>"`, a string identifier only: no row of `tasks` is created for a room,
 * because a room is not a task.
 */
@Entity(
    tableName = "messages",
    indices = [Index(value = ["groupId", "timestamp"])]
)
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: String,
    val taskId: String,
    val content: String,
    val timestamp: Instant = Instant.now(),
    val sender: String = "user",
    /** Group (room) the message belongs to; empty for a 1-on-1 conversation. */
    val groupId: String = "",
    /**
     * Token usage the provider reported for this message, or 0.
     *
     * Only the in-app responder ([com.ridmark.agentbridgehub.core.AutoResponder]) can know this:
     * it is the one that made the request. A message written by the human or by an external agent
     * therefore carries zeros. Storing it per message is what lets the chat and the storage screen
     * show what was actually spent instead of estimating.
     */
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    /**
     * True once the message was folded into a «Сводка истории» row (see
     * [com.ridmark.agentbridgehub.core.OrchestratorBridge.compactHistory]).
     *
     * Archived rows are never deleted: the journal stays complete, the chat and the model just
     * stop reading them. This is the `is_archived` column the brief asked for.
     */
    val isArchived: Boolean = false,
    /**
     * When the receiving external agent explicitly confirmed it read this message
     * (`POST /messages/{id}/ack`), epoch millis — `null` while it only knows the message exists.
     *
     * "Delivered" and "read" are different facts and the hub used to blur them; an agent that never
     * acks simply keeps `null`, and the chat then says «забрано», not «прочитано».
     */
    val readAt: Long? = null
)

/**
 * A registered external agent.
 *
 * [agentId] is the identity taken from the `/agent/{key}` path segment; [hubKeyHash] is the
 * SHA-256 digest of the hub key the agent bound on first registration, so the raw secret is
 * never persisted. [status] is `ACTIVE`, `BLOCKED` or `NEW` (see `OrchestratorBridge`).
 */
@Entity(tableName = "agents")
data class AgentKey(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val agentId: String,
    val keyId: String,
    val projectId: String,
    val taskId: String,
    val status: String = "NEW",
    /** Human readable name; defaults to [agentId]. */
    val displayName: String = "",
    /** SHA-256 of the hub key bound at registration (never the key itself). */
    val hubKeyHash: String = "",
    /** Masked hub key, safe to render in the dashboard and in the connection card. */
    val hubKeyMasked: String = "",
    /** Last IP the agent was seen from. */
    val lastIp: String = "",
    /** When the agent first registered (epoch ms; 0 for rows migrated from schema v3). */
    val registeredAt: Instant = Instant.now(),
    /** Last heartbeat / request from the agent. */
    val lastSeenAt: Instant = Instant.now(),
    /** True while the agent is talking to a running hub; cleared when the hub stops. */
    val isOnline: Boolean = false,
    /**
     * Team role of the agent — one of `LEAD` / `MEMBER` / `OBSERVER` (see `AgentRoles`).
     *
     * Stored as a plain string so the entity does not depend on the `core` package; an unknown
     * value is treated as `MEMBER` by `AgentRoles.fromId`, never as a coordinator.
     */
    val roleKind: String = "MEMBER",
    /** Free-text role label shown to the human and given to the agent, e.g. «Исполнитель 1». */
    val roleTitle: String = "",
    /**
     * Who answers for this agent: `EXTERNAL` (it polls the hub itself, like an agent in another
     * app) or `BUILTIN` (the app answers for it through a provider — a cloud model of this app).
     *
     * Stored as a plain string so the entity does not depend on the `core` package; anything
     * unknown is treated as `EXTERNAL` by `AgentEngines.fromId`, never as a built-in model.
     */
    val engine: String = "EXTERNAL",
    /**
     * Provider a `BUILTIN` agent answers with (an id from `LlmStore`). Empty means «use whatever
     * model is active», which is how every agent behaved before the engine field existed.
     */
    val providerId: String = "",
    /**
     * Область прав ключа (Ф5): `operator` — полный доступ (человек, встроенные агенты),
     * `agent` — внешний исполнитель: переписка, свои задачи и отчёты, но не файлы хаба,
     * не настройки и не мосты.
     */
    val scope: String = "operator"
)

/**
 * One entry of the hub key journal (schema v5).
 *
 * [event] is one of `CREATED`, `ROTATED`, `DELETED`, `BLOCKED`, `UNBLOCKED` (see
 * `OrchestratorBridge`); [detail] is a short human-readable note that never contains a key or
 * its tail — only a mask or a reason. There is deliberately **no** foreign key on `agents`:
 * the journal must outlive the agent row it describes, which is why the entity carries the
 * `agentId` as a plain string.
 */
@Entity(tableName = "key_events")
data class KeyEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val agentId: String,
    val event: String,
    val at: Instant = Instant.now(),
    /** Short note for the UI; never a secret. */
    val detail: String = ""
)

@Entity(tableName = "provider_configs")
data class ProviderConfig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val providerId: String,
    val config: String,
    val enabled: Boolean = false
)

@Entity(tableName = "memory_docs")
data class MemoryDoc(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val docId: String,
    val content: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

/**
 * One record of an agent notebook («единая нить»).
 *
 * The notebook belongs to the agent whose hub key reads it, so the key is the identity: a foreign
 * key gets `401 hub_key_mismatch` before it can ever reach these rows. Append-only by design —
 * there is no update path, because a thread that can be rewritten stops being evidence.
 *
 * Two areas live in one table: a personal record (`scope = private`, read and written only by
 * [agentId]) and a shared one (`scope = shared`, owned by the group in [groupId] and read by every
 * member of that group). [agentId] always names the author, so a shared record keeps its author
 * even after that agent is deleted — the group history is not rewritten by a departure.
 */
@Entity(
    tableName = "memory_notes",
    indices = [
        Index(value = ["agentId", "scope"]),
        Index(value = ["groupId", "scope"])
    ]
)
data class MemoryNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** Author of the record: the agent whose hub key appended it. */
    val agentId: String,
    /** `private` (owner only) or `shared` (the notebook of a group) — see `MemoryNotebook`. */
    val scope: String = "private",
    /** Group owning a `shared` record; empty for a `private` one. */
    val groupId: String = "",
    /** `note` | `summary` | `handoff` — see `MemoryNotebook.KINDS`. */
    val kind: String = "note",
    /** Already passed through `SecretRedactor` before it is stored. */
    val content: String,
    val createdAt: Instant = Instant.now()
)

/**
 * A group of agents — the «комната» of the shared notebook and (next) of the shared chat.
 *
 * One entity serves both on purpose: the member list decides who reads a shared notebook *and*
 * who may speak in the room, so there is a single permission system instead of two.
 *
 * [createdBy] is always the human operator: agents cannot create groups or invite each other.
 */
@Entity(tableName = "agent_groups")
data class AgentGroup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** Public id (`grp-xxxxxxxx`) — what the API, the notebook records and the UI refer to. */
    val groupId: String,
    val name: String,
    /** The human operator; only they hand out the right to speak. */
    val createdBy: String = "human",
    val createdAt: Instant = Instant.now()
)

/**
 * Membership of one agent in one group.
 *
 * [speakMode] is the *single* permission: it decides whether the agent may answer in the room and,
 * by the same token, whether it may append to the group's shared notebook (see
 * `AgentGroups.canWrite`). `READ_ONLY` members read everything and write nothing.
 */
@Entity(
    tableName = "agent_group_members",
    indices = [
        Index(value = ["groupId", "agentId"], unique = true),
        Index(value = ["agentId"])
    ]
)
data class AgentGroupMember(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val groupId: String,
    val agentId: String,
    /** `ACTIVE` | `MENTION_ONLY` | `READ_ONLY` — see `AgentGroups`. */
    val speakMode: String = "MENTION_ONLY",
    val joinedAt: Instant = Instant.now()
)

@Entity(tableName = "attached_files")
data class AttachedFile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val filePath: String,
    val filename: String,
    val size: Long,
    val mimeType: String,
    val isImage: Boolean = false,
    /**
     * Text recognised on an image by the on-device OCR (§10). `null` for non-images and for
     * images where nothing was found — the difference between "not an image" and
     * "no text" is carried by [ocrDone] instead of a sentinel string.
     */
    val extractedText: String? = null,
    /** True once OCR has run on this image, whatever came out of it. */
    val ocrDone: Boolean = false
)

@Entity(tableName = "prompt_templates")
data class PromptTemplate(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val templateId: String,
    val promptText: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

/**
 * One recorded invocation of a tool (Ф0 roadmap: «журнал вызовов инструментов»).
 *
 * The row is written through the single helper [com.ridmark.agentbridgehub.core.ToolCallJournal],
 * so there is exactly one writer and the shape never drifts. Until Ф1 brings the tool registry the
 * journal is filled by the actions that already are tool calls — a dispatch through
 * `POST /bridges/execute` (Termux / Shizuku / Tasker) is one. An empty journal therefore means
 * "nothing was invoked yet", not "the feature is a stub".
 *
 * [argsJson] and [resultSummary] are truncated before they are stored: the journal must never
 * become a second copy of a payload or a place where a secret leaks. [error] stays `null` when the
 * call succeeded.
 */
@Entity(tableName = "tool_calls", indices = [Index(value = ["createdAt"])])
data class ToolCallLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** Tool name, e.g. `bridges.termux` or (after Ф1) `shell.exec`. */
    val tool: String,
    /** Who asked: an agent id, `hub` (a UI action) or `user`. */
    val actor: String,
    /** Project the call belongs to; empty means hub-wide. */
    val projectId: String = "",
    /** Arguments, JSON-ish and truncated. */
    val argsJson: String = "",
    /** True when the tool reported success. */
    val success: Boolean = false,
    /** Short, human readable outcome (never the whole output). */
    val resultSummary: String = "",
    /** Error text when [success] is false. */
    val error: String? = null,
    /** How long the call took, milliseconds. 0 when it was not measured. */
    val durationMs: Long = 0L,
    val createdAt: Instant = Instant.now()
)

@Entity(tableName = "task_locks")
data class TaskLock(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: String,
    val owner: String,
    val lockType: String = "task",
    val acquiredAt: Instant = Instant.now(),
    val expiresAt: Instant,
    val isActive: Boolean = true
)

@Entity(tableName = "bridge_configs")
data class BridgeConfig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bridgeType: String,
    val targetAddress: String,
    val configJson: String,
    val isEnabled: Boolean = true,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "app_settings")
data class AppSettings(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val settingKey: String,
    val settingValue: String,
    val updatedAt: Instant = Instant.now()
)

/**
 * История переходов задачи (Ф4.1): кто, когда и из какого статуса в какой перевёл.
 * Пишется сервисом задач, а не UI, поэтому одинаково видна и человеку, и агенту.
 */
@Entity(tableName = "task_events", indices = [Index("taskId")])
data class TaskEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val at: Instant,
    val actor: String,
    val fromStatus: String?,
    val toStatus: String?,
    val note: String = ""
)
