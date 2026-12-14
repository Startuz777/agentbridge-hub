package com.ridmark.agentbridgehub.external

import com.ridmark.agentbridgehub.core.HUB_DEFAULT_PORT
import com.ridmark.agentbridgehub.core.HubEventHub
import com.ridmark.agentbridgehub.core.HubJson
import com.ridmark.agentbridgehub.core.HubKeys
import com.ridmark.agentbridgehub.core.HubDelivery
import com.ridmark.agentbridgehub.core.HubResult
import com.ridmark.agentbridgehub.core.HubServerRuntime
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.core.FileVault
import com.ridmark.agentbridgehub.data.NetworkPrefs
import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.core.ToolCallJournal
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.contentLength
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveStream
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import android.util.Base64
import java.io.IOException

/**
 * Embedded Ktor (Netty) server exposed to external agents on port 8080.
 *
 * Routes (both the `/agent/{key}/...` form and a flat form that takes `?key=`):
 *
 * | method | path                       | meaning                                        |
 * |--------|----------------------------|------------------------------------------------|
 * | GET    | `/health`                  | readiness + counters, never blocks              |
 * | GET    | `/agent/{key}/card`        | live connection card; registers the agent       |
 * | POST   | `/agent/{key}/register`    | explicit registration                           |
 * | GET    | `/agent/{key}/poll`        | long-polling (`timeout` seconds)                |
 * | GET    | `/agent/{key}/sse`         | server-sent events with keep-alive              |
 * | GET    | `/agent/{key}/messages`    | history: own thread + every room (`?room=`)      |
 * | POST   | `/agent/{key}/messages`    | store a message (`{"room":"grp-…"}` for a room)  |
 *
 * There is **no** WebSocket endpoint, so none is advertised anywhere.
 *
 * A message posted with `"room"` is stored once and delivered to every member of that group; the
 * reply is `202 {"accepted":true,"seq":N,"room":"grp-…","delivered":K,"agentReplies":M,
 * "waitingForHuman":false}`. Without `room` the request behaves exactly as before (one agent, one
 * thread).
 *
 * Since Commit 31 a room also enforces the rules of the word: the delivery event says whether the
 * recipient may answer (`speak`), and a write that breaks a rule is refused with `409` —
 * `mention_required` (mode `MENTION_ONLY` and no `@name`), `not_your_turn` (another member holds
 * the word), `awaiting_human` (two agent replies in a row), `stopped` («СТОП ВСЁ») or `room_busy`
 * (another write in flight). `READ_ONLY` keeps its `403 read_only_member`. `GET /card` lists the
 * agent's rooms with the same verdict.
 *
 * Lifecycle: created and stopped by [com.ridmark.agentbridgehub.bridges.HubForegroundService].
 * Startup is non-blocking ([startAsync]) so the service thread is never parked inside Netty.
 */
class ExternalAgentServer(bridge: OrchestratorBridge? = null) {

    @Volatile
    private var bridgeOrchestrator: OrchestratorBridge? = bridge

    @Volatile
    private var stopAction: (() -> Unit)? = null

    @Volatile
    private var running: Boolean = false

    /**
     * LAN address of this device, resolved lazily so a Wi-Fi network coming up after the
     * server started is still picked up. `null` means there is genuinely no LAN address
     * (mobile data only) — never faked with `127.0.0.1`.
     */
    private val lanIp: String?
        get() = if (NetworkPrefs.lanEnabled()) LanIpDetector.getLanIp() else null

    val isRunning: Boolean get() = running

    val lanAddress: String? get() = lanIp

    /** Attaches the Room-backed bridge if the singleton was created without one. */
    fun attachBridge(bridge: OrchestratorBridge) {
        if (bridgeOrchestrator == null) {
            bridgeOrchestrator = bridge
        }
    }

    /**
     * Starts the server without blocking the calling thread.
     *
     * @return true when the engine started; false when it is already running or failed
     *         (the failure is published through [HubServerRuntime]).
     */
    fun startAsync(port: Int = HUB_DEFAULT_PORT): Boolean {
        if (running) return true
        HubServerRuntime.markStarting(port)
        return try {
            // Local-only mode binds loopback so nothing on the Wi-Fi can reach the hub; LAN mode
            // keeps the historical 0.0.0.0 binding.
            val engine = embeddedServer(Netty, port = port, host = NetworkPrefs.bindHost()) {
                hubModule(port)
            }
            engine.start(wait = false)
            stopAction = { engine.stop(gracePeriodMillis = 500, timeoutMillis = 3000) }
            running = true
            HubServerRuntime.markStarted(port, lanIp)
            true
        } catch (t: Throwable) {
            running = false
            stopAction = null
            HubServerRuntime.markFailed(t.message ?: t.javaClass.simpleName)
            false
        }
    }

    /** Stops the server, releases the port and unblocks every streaming handler. */
    fun stop() {
        try {
            stopAction?.invoke()
        } catch (t: Throwable) {
            // The engine is going away anyway — nothing useful to report.
        } finally {
            stopAction = null
            running = false
            // Wake up /poll and /sse so they answer instead of hanging on a dead port.
            HubEventHub.closeAll()
            HubServerRuntime.markStopped()
        }
    }

    // ------------------------------------------------------------------ routes

    private fun Application.hubModule(port: Int) {
        routing {
            get("/health") { call.health(port) }
            get("/debug/logs") { call.debugLogs() }
            get("/card") { call.card(port) }
            get("/poll") { call.poll() }
            get("/sse") { call.sse() }
            get("/messages") { call.listMessages() }
            post("/messages") { call.postMessage() }
            post("/ack") { call.ackMessages() }
            get("/memory") { call.getMemory() }
            post("/memory") { call.postMemory() }
            post("/register") { call.register() }
            // The file vault is hub-wide: the same hub key that opens /debug/logs opens it too.
            get("/files") { call.listFiles() }
            post("/files") { call.uploadFile() }
            get("/files/{id}") { call.downloadFile(call.parameters["id"] ?: "") }
            delete("/files/{id}") { call.removeFile(call.parameters["id"] ?: "") }
            // System bridges: what the phone reports, and one dispatch of an allowlisted action.
            get("/bridges") { call.bridgesStatus() }
            post("/bridges/execute") { call.bridgesExecute() }
            // §15: the human's verdict on one message, written to DECISIONS.md.
            get("/decisions") { call.decisionsList() }
            post("/decisions") { call.decisionRecord() }
            // §10: fold old messages into a summary, keep the journal (isArchived = 1).
            post("/compact") { call.compactHistory() }

            // ---------------------------------------------------- Ф0: namespaced API
            // `/api/v1/projects/{pid}/…` is the same contract as the flat routes above,
            // with the project named in the path. The flat routes stay (external clients in the
            // field already use them) — this block only adds, it never removes or renames.
            route("/api/v1") {
                get("/health") { call.health(port) }
                route("/projects/{pid}") {
                    get { call.projectSummary() }
                    get("/tasks") { call.projectTasks() }
                    get("/messages") { call.v1ListMessages() }
                    post("/messages") { call.v1PostMessage() }
                    post("/ack") { call.v1AckMessages() }
                    get("/memory") { call.v1GetMemory() }
                    post("/memory") { call.v1PostMemory() }
                    get("/files") { call.v1ListFiles() }
                    post("/files") { call.v1UploadFile() }
                    get("/files/{id}") { call.v1DownloadFile(call.parameters["id"] ?: "") }
                    delete("/files/{id}") { call.v1RemoveFile(call.parameters["id"] ?: "") }
                }
                // Locks coordinate work inside the hub; they are opened with the hub key, never
                // handed to an external agent as a tool.
                post("/locks") { call.acquireLock() }
                delete("/locks/{id}") { call.releaseLock(call.parameters["id"] ?: "") }
                // Tool surface (Ф1/Ф5): what the hub can do, what it did, and a direct call.
                get("/tools") { call.listTools() }
                get("/tools/journal") { call.toolJournal() }
                post("/tools/run") { call.runTool() }
                // Board + work state (Ф4.1). Same hub key as everything else; tasks are written
                // through TaskService so the history stays complete whichever side moved them.
                get("/tasks") { call.v1Tasks() }
                post("/tasks") { call.v1CreateTask() }
                post("/tasks/{id}/move") { call.v1MoveTask(call.parameters["id"] ?: "") }
                delete("/tasks/{id}") { call.v1DeleteTask(call.parameters["id"] ?: "") }
                get("/tasks/{id}/history") { call.v1TaskHistory(call.parameters["id"] ?: "") }
                // Отчёты как объекты (Ф4.3): версия, вложения, вердикт проверки.
                get("/tasks/{id}/reports") { call.v1TaskReports(call.parameters["id"] ?: "") }
                post("/tasks/{id}/report") { call.v1SubmitReport(call.parameters["id"] ?: "") }
                post("/reports/{id}/review") { call.v1ReviewReport(call.parameters["id"] ?: "") }
                // Бэкап (Ф5): архив данных целиком; восстановление применяется после перезапуска.
                get("/backup") { call.v1BackupDownload() }
                post("/backup") { call.v1BackupRestore() }
                // Skills (Ф4) and hub settings (Ф4): readable by an agent, writes need the app.
                get("/skills") { call.v1Skills() }
                get("/skills/{id}") { call.v1SkillBody(call.parameters["id"] ?: "") }
                get("/config") { call.v1ConfigList() }
                get("/schedule") { call.v1ScheduleList() }
                post("/schedule") { call.v1ScheduleCreate() }
                delete("/schedule/{id}") { call.v1ScheduleDelete(call.parameters["id"] ?: "") }
                // Агенты через API (Ф5): список и создание; ключ показывается один раз.
                get("/agents") { call.v1Agents() }
                post("/agents") { call.v1CreateAgent() }
                delete("/agents/{id}") { call.v1DeleteAgent(call.parameters["id"] ?: "") }
                // Счётчики вызовов по каждому провайдеру (ключу): запросы, токены, ошибки.
                get("/usage") { call.v1Usage() }
            }

            route("/agent/{key}") {
                get("/card") { call.card(port) }
                get("/poll") { call.poll() }
                get("/sse") { call.sse() }
                get("/messages") { call.listMessages() }
                post("/messages") { call.postMessage() }
                post("/ack") { call.ackMessages() }
                get("/memory") { call.getMemory() }
                post("/memory") { call.postMemory() }
                post("/register") { call.register() }
                get("/files") { call.listFiles() }
                post("/files") { call.uploadFile() }
                get("/files/{id}") { call.downloadFile(call.parameters["id"] ?: "") }
                delete("/files/{id}") { call.removeFile(call.parameters["id"] ?: "") }
                get("/bridges") { call.bridgesStatus() }
                post("/bridges/execute") { call.bridgesExecute() }
                get("/decisions") { call.decisionsList() }
                post("/decisions") { call.decisionRecord() }
                post("/compact") { call.compactHistory() }
            }
        }
    }


    // --------------------------------------------- Ф4: board, skills, config, schedule

    /** `GET /api/v1/tasks?hubKey=…&status=active&limit=N` — the board as data. */
    private suspend fun ApplicationCall.v1Tasks() {
        if (!hubKeyAllowed()) return
        val want = request.queryParameters["status"].orEmpty().uppercase()
        val limit = (request.queryParameters["limit"]?.toIntOrNull() ?: 100).coerceIn(1, 200)
        val rows = com.ridmark.agentbridgehub.core.tasks.TaskService.all(limit)
            .filter { want.isBlank() || it.status.uppercase() == want }
        val payload = buildJsonObject {
            put("count", rows.size)
            putJsonArray("tasks") {
                rows.forEach { t ->
                    addJsonObject {
                        put("taskId", t.taskId)
                        put("projectId", t.projectId)
                        put("title", t.title)
                        put("status", t.status)
                        put("assignee", t.assignee)
                        put("priority", t.priority)
                        t.dueAt?.let { put("dueAt", it) }
                        put("updatedAt", t.updatedAt.toString())
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /** `POST /api/v1/tasks` with `{"title":…,"assignee":…,"priority":…,"dueAt":"YYYY-MM-DD"}`. */
    /**
     * `DELETE /api/v1/tasks/{id}?hubKey=…` — снять задачу с доски.
     *
     * Удаляется всё, что к задаче прицеплено (история, отчёты, захваты, переписка), и следа
     * для восстановления не остаётся, поэтому путь закрыт агентским ключам: только оператор.
     */
    private suspend fun ApplicationCall.v1DeleteTask(taskId: String) {
        if (!hubKeyAllowed()) return
        if (taskId.isBlank()) {
            respondText(
                HubJson.error("task_required", "task id is required"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val task = runCatching {
            com.ridmark.agentbridgehub.core.tasks.TaskService.byId(taskId)
        }.getOrNull()
        if (task == null) {
            respondText(
                HubJson.error("task_not_found", "task \"$taskId\" is not on the board"),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        val ok = runCatching {
            com.ridmark.agentbridgehub.core.tasks.TaskService.delete(taskId)
        }.getOrElse { false }
        respondText(
            buildJsonObject {
                put("ok", ok)
                put("taskId", taskId)
                put("title", task.title)
                put("status", task.status)
            }.toString(),
            ContentType.Application.Json,
            if (ok) HttpStatusCode.OK else HttpStatusCode.InternalServerError
        )
    }

    private suspend fun ApplicationCall.v1CreateTask() {
        if (!hubKeyAllowed()) return
        val body = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val title = jsonText(body, "title").orEmpty()
        if (title.isBlank()) {
            respondText(
                HubJson.error("title_required", "field \"title\" is required"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val dueDay = jsonText(body, "dueAt").orEmpty()
        val dueMillis = runCatching {
            java.time.LocalDate.parse(dueDay)
                .atTime(23, 59)
                .atZone(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
        val created = runCatching {
            com.ridmark.agentbridgehub.core.tasks.TaskService.create(
                projectId = jsonText(body, "projectId") ?: "default",
                title = title,
                assignee = jsonText(body, "assignee").orEmpty(),
                priority = jsonText(body, "priority") ?: "normal",
                dueAt = dueMillis,
                actor = "api",
                status = jsonText(body, "status") ?: "PENDING"
            )
        }
        created.fold(
            onSuccess = { t ->
                respondText(
                    buildJsonObject {
                        put("ok", true)
                        put("taskId", t.taskId)
                        put("status", t.status)
                    }.toString(),
                    ContentType.Application.Json
                )
            },
            onFailure = { e ->
                respondText(
                    HubJson.error("create_failed", e.message ?: "unknown"),
                    ContentType.Application.Json,
                    HttpStatusCode.BadRequest
                )
            }
        )
    }

    /** `POST /api/v1/tasks/{id}/move` with `{"status":"done","note":"…"}`. */
    private suspend fun ApplicationCall.v1MoveTask(taskId: String) {
        if (!hubKeyAllowed()) return
        val body = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val status = jsonText(body, "status")
            ?: request.queryParameters["status"]
            ?: ""
        val note = jsonText(body, "note")
            ?: request.queryParameters["note"]
            ?: ""
        val task = com.ridmark.agentbridgehub.core.tasks.TaskService.byId(taskId)
        if (task == null) {
            respondText(
                HubJson.error("task_not_found", "no task \"$taskId\""),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        if (status.isBlank()) {
            respondText(
                HubJson.error("status_required", "field \"status\" is required"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val moved = com.ridmark.agentbridgehub.core.tasks.TaskService.move(
            task = task,
            toStatus = status,
            actor = "api",
            note = note.ifBlank { "через API" }
        )
        respondText(
            buildJsonObject {
                put("ok", true)
                put("taskId", moved.taskId)
                put("from", task.status)
                put("status", moved.status)
            }.toString(),
            ContentType.Application.Json
        )
    }

    /** `GET /api/v1/tasks/{id}/history?hubKey=…` — who moved the card and when. */
    private suspend fun ApplicationCall.v1TaskHistory(taskId: String) {
        if (!hubKeyAllowed()) return
        val limit = (request.queryParameters["limit"]?.toIntOrNull() ?: 30).coerceIn(1, 200)
        val rows = com.ridmark.agentbridgehub.core.tasks.TaskService.history(taskId, limit)
        val payload = buildJsonObject {
            put("taskId", taskId)
            put("count", rows.size)
            putJsonArray("events") {
                rows.forEach { e ->
                    addJsonObject {
                        put("at", e.at.toString())
                        put("actor", e.actor)
                        e.fromStatus?.let { put("from", it) }
                        e.toStatus?.let { put("to", it) }
                        put("note", e.note)
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /** `GET /api/v1/agents?hubKey=…` — агенты хаба без ключей. */
    private suspend fun ApplicationCall.v1Agents() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge()
        if (bridge == null) {
            respondText(HubJson.error("bridge_unavailable", "hub is not ready"), ContentType.Application.Json, HttpStatusCode.ServiceUnavailable)
            return
        }
        val rows = bridge.agents()
        val payload = buildJsonObject {
            put("count", rows.size)
            putJsonArray("agents") {
                rows.forEach { a ->
                    addJsonObject {
                        put("agentId", a.agentId)
                        put("name", a.displayName)
                        put("role", a.roleKind)
                        put("engine", a.engine)
                        put("status", a.status)
                        put("scope", a.scope)
                        put("online", a.isOnline)
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /**
     * `GET /api/v1/usage?hubKey=…` — счётчики вызовов по каждому провайдеру (ключу):
     * сколько запросов ушло, сколько из них с ошибкой, сколько токенов потрачено.
     */
    private suspend fun ApplicationCall.v1Usage() {
        if (!hubKeyAllowed()) return
        val rows = com.ridmark.agentbridgehub.core.KeyUsageJournal.all()
        val payload = buildJsonObject {
            put("count", rows.size)
            putJsonArray("usage") {
                rows.forEach { u ->
                    addJsonObject {
                        put("providerId", u.providerId)
                        put("requests", u.requests)
                        put("ok", u.okCount)
                        put("failed", u.failCount)
                        put("promptTokens", u.promptTokens)
                        put("completionTokens", u.completionTokens)
                        put("totalTokens", u.promptTokens + u.completionTokens)
                        put("lastUsedAt", u.lastUsedAt)
                        put("lastError", u.lastError)
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /**
     * `POST /api/v1/agents` with `{"name":"…","engine":"external"}`.
     *
     * Ключ возвращается ровно один раз — в БД он хранится хешем, поэтому «посмотреть позже»
     * невозможно by design; в интерфейсе он тоже показывается только при создании.
     */
    private suspend fun ApplicationCall.v1CreateAgent() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: run {
            respondText(HubJson.error("bridge_unavailable", "hub is not ready"), ContentType.Application.Json, HttpStatusCode.ServiceUnavailable)
            return
        }
        val body = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val name = jsonText(body, "name")?.trim().orEmpty()
        if (name.isBlank()) {
            respondText(
                HubJson.error("invalid_name", "нужно имя агента"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val engine = jsonText(body, "engine")?.trim()?.lowercase().orEmpty()
        val providerId = jsonText(body, "providerId").orEmpty()
        val created = try {
            bridge.createAgent(
                displayName = name,
                engine = if (engine.isBlank()) com.ridmark.agentbridgehub.core.AgentEngines.EXTERNAL else engine,
                providerId = providerId
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            respondText(
                HubJson.error("agent_not_created", e.message ?: "unknown"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        respondText(
            buildJsonObject {
                put("ok", true)
                put("agentId", created.record.agentId)
                put("name", created.record.displayName)
                put("engine", created.record.engine)
                put("scope", created.record.scope)
                put("hubKey", created.hubKey)
                put("hubKeyMasked", created.record.hubKeyMasked)
            }.toString(),
            ContentType.Application.Json,
            HttpStatusCode.Created
        )
    }

    /**
     * `DELETE /api/v1/agents/{id}?hubKey=…` — убрать агента так же, как это делает экран «Агенты».
     *
     * Что уходит вместе с записью агента: его ключ из хранилища, приватная память, членство в
     * комнатах, его задача, переписка и журнал ключевых событий. Совсем как удаление из UI —
     * маршрут не должен уметь больше, чем человек за экраном.
     */
    private suspend fun ApplicationCall.v1DeleteAgent(agentId: String) {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge()
        if (bridge == null) {
            respondText(
                HubJson.error("bridge_unavailable", "hub is not ready"),
                ContentType.Application.Json,
                HttpStatusCode.ServiceUnavailable
            )
            return
        }
        val id = agentId.trim()
        if (id.isBlank()) {
            respondText(
                HubJson.error("invalid_agent", "нужен идентификатор агента: /api/v1/agents/{id}"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val removed = try {
            bridge.deleteAgent(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            respondText(
                HubJson.error("agent_not_deleted", e.message ?: "unknown"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        if (!removed) {
            respondText(
                HubJson.error("agent_not_found", "агент «$id» не найден"),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        respondText(
            buildJsonObject {
                put("ok", true)
                put("deleted", id)
            }.toString(),
            ContentType.Application.Json,
            HttpStatusCode.OK
        )
    }

    /** `GET /api/v1/backup?hubKey=…` — zip с базой, настройками и рабочим пространством. */
    private suspend fun ApplicationCall.v1BackupDownload() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge()
        if (bridge == null) {
            respondText(
                HubJson.error("bridge_unavailable", "hub is not ready"),
                ContentType.Application.Json,
                HttpStatusCode.ServiceUnavailable
            )
            return
        }
        val file = try {
            bridge.backupArchive()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            respondText(
                HubJson.error("backup_failed", e.message ?: "unknown"),
                ContentType.Application.Json,
                HttpStatusCode.InternalServerError
            )
            return
        }
        respondBytes(
            file.readBytes(),
            ContentType.Application.OctetStream,
            HttpStatusCode.OK
        )
    }

    /**
     * `POST /api/v1/backup?hubKey=…` — принять zip и разложить его на следующем запуске.
     *
     * Подменять базу под работающим Room нельзя, поэтому архив распаковывается в `restore/` и
     * ответ честно просит перезапуск, а не притворяется, что данные уже на месте.
     */
    private suspend fun ApplicationCall.v1BackupRestore() {
        if (!hubKeyAllowed()) return
        val ctx = com.ridmark.agentbridgehub.core.Backup.context()
        if (ctx == null) {
            respondText(
                HubJson.error("no_context", "backup context is not initialised"),
                ContentType.Application.Json,
                HttpStatusCode.ServiceUnavailable
            )
            return
        }
        val bytes = try {
            receiveStream().readBytes()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ByteArray(0)
        }
        if (bytes.isEmpty()) {
            respondText(
                HubJson.error("empty_backup", "тело запроса пустое — нужен zip"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val tmp = java.io.File.createTempFile("restore", ".zip", ctx.cacheDir)
        tmp.writeBytes(bytes)
        com.ridmark.agentbridgehub.core.Backup.stageImport(ctx, tmp).fold(
            onSuccess = { text ->
                respondText(
                    buildJsonObject {
                        put("ok", true)
                        put("staged", text)
                        put("restart", "перезапустите приложение: данные применятся на старте")
                    }.toString(),
                    ContentType.Application.Json
                )
            },
            onFailure = { e ->
                respondText(
                    HubJson.error("restore_rejected", e.message ?: "unknown"),
                    ContentType.Application.Json,
                    HttpStatusCode.BadRequest
                )
            }
        )
        tmp.delete()
    }

    /** Поля отчёта — одни и те же в списке и в ответе на сдачу. */
    private fun putReportFields(
        b: kotlinx.serialization.json.JsonObjectBuilder,
        r: com.ridmark.agentbridgehub.data.TaskReport
    ) {
        b.put("reportId", r.reportId)
        b.put("taskId", r.taskId)
        b.put("agentId", r.agentId)
        b.put("version", r.version)
        b.put("status", r.status)
        b.put("text", r.text)
        b.put("attachments", r.attachments)
        b.put("createdAt", r.createdAt.toString())
        r.reviewedAt?.let { b.put("reviewedAt", it.toString()) }
        if (r.reviewedBy.isNotBlank()) b.put("reviewedBy", r.reviewedBy)
        if (r.reviewNote.isNotBlank()) b.put("reviewNote", r.reviewNote)
    }

    /** `GET /api/v1/tasks/{id}/reports?hubKey=…` — отчёты задачи, новые версии первыми. */
    private suspend fun ApplicationCall.v1TaskReports(taskId: String) {
        if (!hubKeyAllowed()) return
        val limit = (request.queryParameters["limit"]?.toIntOrNull() ?: 20).coerceIn(1, 100)
        val rows = com.ridmark.agentbridgehub.core.tasks.TaskService.reports(taskId, limit)
        val payload = buildJsonObject {
            put("taskId", taskId)
            put("count", rows.size)
            putJsonArray("reports") {
                rows.forEach { r -> addJsonObject { putReportFields(this, r) } }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /**
     * `POST /api/v1/tasks/{id}/report` with `{"text":"…","attachments":["fileId"]}`.
     *
     * Отчёт приходит от оператора API (`api`), поэтому пределы размера и частоты те же, что у
     * инструмента: внешний агент не сможет завалить карточку отчётами.
     */
    private suspend fun ApplicationCall.v1SubmitReport(taskId: String) {
        if (!hubKeyAllowed()) return
        val body = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val text = jsonText(body, "text").orEmpty()
        val files = jsonStrings(body, "attachments")
        com.ridmark.agentbridgehub.core.tasks.TaskService
            .submitReport(taskId, "api", text, files).fold(
                onSuccess = { submitted ->
                    respondText(
                        buildJsonObject {
                            put("ok", true)
                            put("taskId", taskId)
                            put("status", submitted.task.status)
                            // Поля отчёта перечислены здесь напрямую: внутри buildJsonObject
                            // доступен только JsonObjectBuilder, а addJsonObject объявлен на
                            // JsonArrayBuilder — вызов через него не компилируется.
                            put("reportId", submitted.report.reportId)
                            put("version", submitted.report.version)
                            put("reportStatus", submitted.report.status)
                            put("text", submitted.report.text)
                            put("attachments", submitted.report.attachments)
                            put("createdAt", submitted.report.createdAt.toString())
                        }.toString(),
                        ContentType.Application.Json
                    )
                },
                onFailure = { e ->
                    respondText(
                        HubJson.error("report_rejected", e.message ?: "unknown"),
                        ContentType.Application.Json,
                        HttpStatusCode.BadRequest
                    )
                }
            )
    }

    /** `POST /api/v1/reports/{id}/review` with `{"accept":true,"note":"…"}`. */
    private suspend fun ApplicationCall.v1ReviewReport(reportId: String) {
        if (!hubKeyAllowed()) return
        val report = com.ridmark.agentbridgehub.core.tasks.TaskService.reportById(reportId)
        if (report == null) {
            respondText(
                HubJson.error("report_not_found", "no report \"$reportId\""),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        val body = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val accept = jsonRawField(body, "accept")?.trim('"')?.toBooleanStrictOrNull() ?: false
        val note = jsonText(body, "note").orEmpty()
        com.ridmark.agentbridgehub.core.tasks.TaskService
            .review(report.taskId, "api", accept, note).fold(
                onSuccess = { t ->
                    respondText(
                        buildJsonObject {
                            put("ok", true)
                            put("reportId", reportId)
                            put("taskId", t.taskId)
                            put("status", t.status)
                        }.toString(),
                        ContentType.Application.Json
                    )
                },
                onFailure = { e ->
                    respondText(
                        HubJson.error("review_rejected", e.message ?: "unknown"),
                        ContentType.Application.Json,
                        HttpStatusCode.BadRequest
                    )
                }
            )
    }

    /** `GET /api/v1/skills?hubKey=…` — what the hub knows and which agents it is attached to. */
    private suspend fun ApplicationCall.v1Skills() {
        if (!hubKeyAllowed()) return
        val list = com.ridmark.agentbridgehub.core.skills.SkillStore.list()
        val payload = buildJsonObject {
            put("count", list.size)
            putJsonArray("skills") {
                list.forEach { sk ->
                    addJsonObject {
                        put("id", sk.id)
                        put("title", sk.title)
                        put("bytes", sk.bytes)
                        put("path", sk.path)
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /** `GET /api/v1/skills/{id}?hubKey=…` — the raw SKILL.md, exactly as the agent reads it. */
    private suspend fun ApplicationCall.v1SkillBody(id: String) {
        if (!hubKeyAllowed()) return
        val body = com.ridmark.agentbridgehub.core.skills.SkillStore.rawBody(id)
        if (body == null) {
            respondText(
                HubJson.error("skill_not_found", "no skill \"$id\""),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        respondText(body, ContentType.Text.Plain)
    }

    /**
     * `GET /api/v1/config?hubKey=…` — hub settings, minus secrets.
     *
     * Writes are deliberately absent: changing a setting is confirmed by a person in the app, so
     * a remote caller gets `405` with the reason instead of a silent no-op.
     */
    private suspend fun ApplicationCall.v1ConfigList() {
        if (!hubKeyAllowed()) return
        val rows = com.ridmark.agentbridgehub.core.hub.HubConfig.snapshot()
        val payload = buildJsonObject {
            putJsonArray("settings") {
                rows.forEach { row ->
                    addJsonObject {
                        put("id", row.first)
                        put("value", row.second)
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /** `GET /api/v1/schedule?hubKey=…` — agent schedules with their next run. */
    private suspend fun ApplicationCall.v1ScheduleList() {
        if (!hubKeyAllowed()) return
        val list = com.ridmark.agentbridgehub.data.PlannerPrefs.all()
        val payload = buildJsonObject {
            put("count", list.size)
            putJsonArray("schedules") {
                list.forEach { sc ->
                    addJsonObject {
                        put("id", sc.id)
                        put("agentId", sc.agentId)
                        put("prompt", sc.prompt)
                        put("everyMinutes", sc.everyMinutes)
                        put("nextRunAt", sc.nextRunAt)
                    }
                }
            }
        }
        respondText(payload.toString(), ContentType.Application.Json)
    }

    /** `POST /api/v1/schedule` with `{"agentId":…,"prompt":…,"everyMinutes":N}`. */
    private suspend fun ApplicationCall.v1ScheduleCreate() {
        if (!hubKeyAllowed()) return
        val body = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val agentId = jsonText(body, "agentId").orEmpty()
        val prompt = jsonText(body, "prompt").orEmpty()
        // Numeric JSON fields cannot go through jsonText (it only reads strings), so read the raw
        // token: a client sending {"everyMinutes":5} used to be silently clamped to the default.
        val every = jsonRawField(body, "everyMinutes")?.trim('"')?.toIntOrNull()
            ?: request.queryParameters["everyMinutes"]?.toIntOrNull()
            ?: 60
        if (agentId.isBlank() || prompt.isBlank()) {
            respondText(
                HubJson.error("fields_required", "\"agentId\" and \"prompt\" are required"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val sched = com.ridmark.agentbridgehub.data.PlannerPrefs.add(agentId, prompt, every)
        respondText(
            buildJsonObject {
                put("ok", true)
                put("id", sched.id)
                put("everyMinutes", sched.everyMinutes)
                put("nextRunAt", sched.nextRunAt)
            }.toString(),
            ContentType.Application.Json
        )
    }

    /** `DELETE /api/v1/schedule/{id}?hubKey=…`. */
    private suspend fun ApplicationCall.v1ScheduleDelete(id: String) {
        if (!hubKeyAllowed()) return
        val removed = com.ridmark.agentbridgehub.data.PlannerPrefs.remove(id)
        if (!removed) {
            respondText(
                HubJson.error("schedule_not_found", "no schedule \"$id\""),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        respondText(buildJsonObject { put("ok", true); put("id", id) }.toString(), ContentType.Application.Json)
    }

    // --------------------------------------------------- Ф0: namespaced handlers

    /**
     * Gate for `/api/v1/projects/{pid}/…` agent routes.
     *
     * It runs the ordinary agent authorisation first (same 400/401/403/404/503 answers as every
     * other route), then checks that the project in the path is really this agent's project: an
     * agent must not read another project's thread by guessing its id. Returns the authorised
     * identity, or `null` after the error has already been sent.
     */
    private suspend fun ApplicationCall.projectGuard(autoRegister: Boolean): Auth.Ok? {
        val ok = authorized(autoRegister) ?: return null
        val bridge = requireBridge() ?: return null
        val pid = parameters["pid"].orEmpty().trim()
        if (pid.isEmpty()) {
            respondHub(HubResult.notFound(HubJson.error("project_not_found", "project id is empty")))
            return null
        }
        // A migration-era row may carry an empty projectId; it belongs to the default project.
        val own = bridge.agentRecord(ok.agentKey)?.projectId?.takeIf { it.isNotBlank() }
            ?: OrchestratorBridge.DEFAULT_PROJECT
        if (own != pid) {
            respondHub(
                HubResult.notFound(
                    HubJson.error(
                        "project_not_found",
                        "project \"$pid\" is not the project of agent \"${ok.agentKey}\" (\"$own\")"
                    )
                )
            )
            return null
        }
        return ok
    }

    /**
     * Gate for `/api/v1/projects/{pid}/files` — files are hub-wide and carry no agent identity,
     * so the hub key is enough (exactly like the flat `/files` routes), but the project named in
     * the path must exist, otherwise a typo silently writes into «nowhere».
     */
    private suspend fun ApplicationCall.hubProjectGuard(): Boolean {
        if (!hubKeyAllowed()) return false
        val bridge = requireBridge() ?: return false
        val pid = parameters["pid"].orEmpty().trim()
        if (pid.isEmpty() || !bridge.projectExists(pid)) {
            respondHub(HubResult.notFound(HubJson.error("project_not_found", "no project \"$pid\"")))
            return false
        }
        return true
    }

    /** `GET /api/v1/projects/{pid}` — the project's counters. */
    private suspend fun ApplicationCall.projectSummary() {
        if (projectGuard(autoRegister = true) == null) return
        val bridge = requireBridge() ?: return
        respondHub(bridge.projectSummary(parameters["pid"].orEmpty().trim()))
    }

    /** `GET /api/v1/projects/{pid}/tasks?limit=N` — task rows of the project, newest first. */
    private suspend fun ApplicationCall.projectTasks() {
        if (projectGuard(autoRegister = false) == null) return
        val bridge = requireBridge() ?: return
        val limit = request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 50
        respondHub(bridge.listTasks(parameters["pid"].orEmpty().trim(), limit))
    }

    private suspend fun ApplicationCall.v1ListMessages() {
        if (projectGuard(autoRegister = false) == null) return
        listMessages()
    }

    private suspend fun ApplicationCall.v1PostMessage() {
        if (projectGuard(autoRegister = false) == null) return
        postMessage()
    }

    private suspend fun ApplicationCall.v1AckMessages() {
        if (projectGuard(autoRegister = false) == null) return
        ackMessages()
    }

    private suspend fun ApplicationCall.v1GetMemory() {
        if (projectGuard(autoRegister = false) == null) return
        getMemory()
    }

    private suspend fun ApplicationCall.v1PostMemory() {
        if (projectGuard(autoRegister = false) == null) return
        postMemory()
    }

    private suspend fun ApplicationCall.v1ListFiles() {
        if (!hubProjectGuard()) return
        listFiles()
    }

    private suspend fun ApplicationCall.v1UploadFile() {
        if (!hubProjectGuard()) return
        uploadFile()
    }

    private suspend fun ApplicationCall.v1DownloadFile(fileId: String) {
        if (!hubProjectGuard()) return
        downloadFile(fileId)
    }

    private suspend fun ApplicationCall.v1RemoveFile(fileId: String) {
        if (!hubProjectGuard()) return
        removeFile(fileId)
    }

    /**
     * `POST /api/v1/locks` with `{"owner":"…","taskId":"…","lockType":"task","ttlSec":300}`.
     *
     * Opened with the hub key only: locks are internal coordination, not a tool an external agent
     * is allowed to take. `409` returns the current holder and the expiry instead of a bare «no».
     */
    private suspend fun ApplicationCall.acquireLock() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        val body: String = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val owner = jsonText(body, "owner") ?: request.queryParameters["owner"].orEmpty()
        val target = jsonText(body, "taskId")
            ?: jsonText(body, "targetId")
            ?: jsonText(body, "target")
            ?: request.queryParameters["taskId"].orEmpty()
        val lockType = jsonText(body, "lockType") ?: request.queryParameters["lockType"] ?: "task"
        val ttl = jsonLong(body, "ttlSec")
            ?: request.queryParameters["ttlSec"]?.toLongOrNull()
            ?: DEFAULT_LOCK_TTL_SEC
        respondHub(bridge.acquireLock(owner, target, lockType, ttl))
    }

    /** `GET /api/v1/tools` — the registry as the model sees it, wire names included. */
    private suspend fun ApplicationCall.listTools() {
        if (!hubKeyAllowed()) return
        respondText(
            com.ridmark.agentbridgehub.core.tools.ToolRegistry.describeAll(),
            ContentType.Application.Json
        )
    }

    /** `GET /api/v1/tools/journal?limit=N` — the last calls, newest first. */
    private suspend fun ApplicationCall.toolJournal() {
        if (!hubKeyAllowed()) return
        val limit = (request.queryParameters["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 500)
        respondText(
            com.ridmark.agentbridgehub.core.ToolCallJournal.recentJson(limit),
            ContentType.Application.Json
        )
    }

    /**
     * `POST /api/v1/tools/run` with `{"name":"fs_list","args":{"path":"."}}`.
     *
     * High-risk tools are refused with `403 high_risk_needs_app`: the person confirms those in the
     * app, and a remote caller must not be able to skip that. The refusal is honest, not a 500.
     */
    private suspend fun ApplicationCall.runTool() {
        if (!hubKeyAllowed()) return
        val body: String = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val bridge = requireBridge() ?: return
        val name = jsonText(body, "name") ?: request.queryParameters["name"].orEmpty()
        // args is a JSON object, so jsonText() (string-only) cannot read it — take it raw.
        val args = jsonRawField(body, "args") ?: request.queryParameters["args"] ?: "{}"
        // Ф5: часть инструментов внешнему агенту недоступна независимо от того, как он себя
        // назвал — иначе он откроет себе настройки через tools/run.
        val rawKey = request.queryParameters["hubKey"]
        val keyOwner = requireBridge()?.agentByKey(rawKey.orEmpty())
        // Имена приходят и точками, и подчёркиваниями; сравниваются оба написания.
        val canonical = name.replace('.', '_').lowercase()
        val agentDenied = setOf(
            "hub_config_get", "hub_config_set", "skills_write", "skills_attach",
            "shell_exec", "shell_bg", "android_ui_dump", "android_ui_tap", "android_ui_type",
            "android_ui_swipe", "android_ui_back", "android_app_launch", "android_app_stop",
            "android_open", "android_intent", "android_packages", "tasker_run"
        )
        if (keyOwner?.scope == "agent" && canonical in agentDenied) {
            respondText(
                HubJson.error("scope_denied", "инструмент $name недоступен ключу агента"),
                ContentType.Application.Json,
                HttpStatusCode.Forbidden
            )
            return
        }
        // Кто вызывает: `agent-…` — значит права исполнителя, иначе оператор API.
        val wanted = jsonText(body, "actor") ?: request.queryParameters["actor"].orEmpty()
        val actor = if (wanted.startsWith("agent-") || wanted == "human") wanted else "api"
        respondText(
            com.ridmark.agentbridgehub.core.tools.ToolRegistry.runExternal(bridge, name, args, actor),
            ContentType.Application.Json
        )
    }

    /** `DELETE /api/v1/locks/{id}?owner=…` — releases one lock (idempotent). */
    private suspend fun ApplicationCall.releaseLock(lockId: String) {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        respondHub(bridge.releaseLock(lockId, request.queryParameters["owner"]))
    }

    // --------------------------------------------------------------- handlers

    /**
     * Read-only journal for a connected agent: `GET /debug/logs?hubKey=…&level=WARN&component=delivery&q=…&limit=…`.
     * Guarded by the same hub key the agent already carries, so an agent can explain a failed
     * delivery to the human without anyone opening the app. Never exposes agent or provider keys:
     * the journal stores metadata only (ids, counts, short event texts), never secrets.
     */
    private suspend fun ApplicationCall.debugLogs() {
        val hubKey = request.queryParameters["hubKey"] ?: request.queryParameters["hub_key"]
        val rejection = HubKeys.validate(hubKey)
        if (rejection != null) {
            respondText(
                HubJson.error("invalid_hub_key", "hub key rejected: " + rejection.name.lowercase()),
                ContentType.Application.Json,
                HttpStatusCode.Unauthorized
            )
            return
        }
        val level = request.queryParameters["level"]?.uppercase()?.takeIf {
            it in setOf("DEBUG", "INFO", "WARN", "ERROR")
        } ?: "DEBUG"
        val component = request.queryParameters["component"]?.takeIf { it.isNotBlank() }
        val query = request.queryParameters["q"]?.takeIf { it.isNotBlank() }
        val limit = request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 2000) ?: 200
        val lines = HubLog.lines(limit, level, component, query)
        val json = buildString {
            append('{')
            append("\"count\":").append(lines.size).append(',')
            append("\"level\":").append(HubJson.esc(level)).append(',')
            append("\"component\":").append(if (component == null) "null" else HubJson.esc(component)).append(',')
            append("\"query\":").append(if (query == null) "null" else HubJson.esc(query)).append(',')
            append("\"lines\":[")
            lines.forEachIndexed { i, l -> if (i > 0) append(','); append(HubJson.esc(l)) }
            append("]}")
        }
        respondText(json, ContentType.Application.Json, HttpStatusCode.OK)
    }

    private suspend fun ApplicationCall.health(port: Int) {
        val runtime = HubServerRuntime.status.value
        val counts = runCatching { bridgeOrchestrator?.counts() }.getOrNull()
        val uptimeSec =
            if (runtime.startedAtEpochMs > 0L) (System.currentTimeMillis() - runtime.startedAtEpochMs) / 1000 else 0L
        val json = buildString {
            append('{')
            append("\"status\":\"ok\",")
            append("\"service\":\"agentbridge-hub\",")
            append("\"running\":").append(runtime.running).append(',')
            append("\"port\":").append(port).append(',')
            append("\"uptimeSec\":").append(uptimeSec).append(',')
            append("\"agents\":").append(counts?.agents ?: 0).append(',')
            append("\"tasks\":").append(counts?.tasks ?: 0).append(',')
            append("\"messages\":").append(counts?.messages ?: 0).append(',')
            append("\"mode\":\"long-polling+sse\"")
            append('}')
        }
        respondText(json, ContentType.Application.Json, HttpStatusCode.OK)
    }

    private suspend fun ApplicationCall.card(port: Int) {
        val ok = authorized(autoRegister = true) ?: return
        val bridge = requireBridge() ?: return
        val agent = bridge.agentRecord(ok.agentKey)
        if (agent == null) {
            respondHub(HubResult.unavailable(HubJson.error("storage_failure", "agent record missing after registration")))
            return
        }

        val key = ok.hubKey
        val detectedLanIp = lanIp
        val lanAvailable = detectedLanIp != null
        val localBase = "http://127.0.0.1:$port/agent/${ok.agentKey}"
        val lanBase = detectedLanIp?.let { "http://$it:$port/agent/${ok.agentKey}" }
        // Endpoints address the LAN when there is one; otherwise they fall back to the only
        // address that exists (loopback) and the card says so via lanAvailable / lanNote.
        val httpBase = lanBase ?: localBase
        val hubBase = detectedLanIp?.let { "http://$it:$port" } ?: "http://127.0.0.1:$port"
        // The rooms this agent belongs to, with the floor verdict of each one — a failed lookup
        // must never break the card, so it degrades to "no rooms".
        val roomsJson = runCatching { bridge.roomFloorJson(ok.agentKey) }.getOrDefault("")
        val card = ConnectionCard(
            agentKey = ok.agentKey,
            displayName = agent.displayName.ifBlank { agent.agentId },
            status = agent.status,
            hubKeyMasked = agent.hubKeyMasked.ifBlank { HubKeys.masked(key) },
            registeredAtEpochMs = agent.registeredAt.toEpochMilli(),
            lastSeenAtEpochMs = agent.lastSeenAt.toEpochMilli(),
            isOnline = agent.isOnline,
            localUrl = localBase,
            lanUrl = lanBase ?: localBase,
            lanAvailable = lanAvailable,
            lanNote = if (lanAvailable) {
                ""
            } else {
                "LAN-адрес недоступен: сервер доступен только на этом устройстве " +
                    "(нет Wi-Fi). С другого устройства подключиться нельзя."
            },
            healthUrl = "$hubBase/health",
            cardUrl = "$httpBase/card?hubKey=$key",
            pollUrl = "$httpBase/poll?hubKey=$key&timeout=$DEFAULT_POLL_TIMEOUT_SEC",
            sseUrl = "$httpBase/sse?hubKey=$key",
            messagesUrl = "$httpBase/messages?hubKey=$key",
            registerUrl = "$httpBase/register?hubKey=$key",
            sampleLongPollCurl = "curl -s \"$httpBase/poll?hubKey=$key&timeout=$DEFAULT_POLL_TIMEOUT_SEC\"",
            sampleSseCurl = "curl -N -s \"$httpBase/sse?hubKey=$key\"",
            samplePostCurl = "curl -s -X POST \"$httpBase/messages?hubKey=$key\" " +
                "-H \"Content-Type: application/json\" -d '{\"content\":\"hello\"}'",
            systemInstruction = "Poll $httpBase/poll?hubKey=$key for tasks and events, stream " +
                "$httpBase/sse?hubKey=$key, and POST messages to $httpBase/messages?hubKey=$key. " +
                "Always send the hubKey query parameter. In a room answer only when your event " +
                "carries speak:true (why says why not); address a member as @<agentId>.",
            modeDescription = "Long-Polling / SSE via port $port",
            scope = agent.scope,
            rooms = roomsJson
        )
        respondText(card.toJson(), ContentType.Application.Json, HttpStatusCode.OK)
    }

    private suspend fun ApplicationCall.register() {
        val ok = authorized(autoRegister = true) ?: return
        val bridge = requireBridge() ?: return
        val agent = bridge.agentRecord(ok.agentKey)
        val json = buildString {
            append('{')
            append("\"agent\":").append(HubJson.esc(ok.agentKey)).append(',')
            append("\"registered\":true,")
            append("\"status\":").append(HubJson.esc(agent?.status ?: OrchestratorBridge.STATUS_ACTIVE)).append(',')
            append("\"hubKeyMasked\":").append(HubJson.esc(agent?.hubKeyMasked ?: HubKeys.masked(ok.hubKey))).append(',')
            append("\"registeredAt\":").append(agent?.registeredAt?.toEpochMilli() ?: 0L)
            append('}')
        }
        respondText(json, ContentType.Application.Json, HttpStatusCode.OK)
    }

    private suspend fun ApplicationCall.poll() {
        val ok = authorized(autoRegister = false) ?: return
        val bridge = requireBridge() ?: return

        val timeoutSec = request.queryParameters["timeout"]
            ?.toIntOrNull()
            ?.coerceIn(MIN_POLL_TIMEOUT_SEC, MAX_POLL_TIMEOUT_SEC)
            ?: DEFAULT_POLL_TIMEOUT_SEC

        val channel = HubEventHub.queue(ok.agentKey)
        val event = withTimeoutOrNull(timeoutSec * 1000L) { channel.receiveCatching().getOrNull() }

        if (channel.isClosedForReceive) {
            respondHub(HubResult.unavailable(HubJson.error("server_stopped", "the hub server is shutting down")))
            return
        }
        if (event != null) {
            HubLog.debug("agent", "событие выдано ${ok.agentKey} (${event.length} симв.)")
            HubDelivery.noteTaken(ok.agentKey, seqOf(event))
            respondText(
                "{\"agent\":${HubJson.esc(ok.agentKey)},\"timeout\":false,\"events\":[$event]}",
                ContentType.Application.Json,
                HttpStatusCode.OK
            )
            return
        }
        // Long-poll window elapsed without an event: answer with the current snapshot.
        HubDelivery.noteEmptyPoll(ok.agentKey)
        val snapshot = bridge.pending(ok.agentKey)
        respondText(
            "{\"agent\":${HubJson.esc(ok.agentKey)},\"timeout\":true,\"events\":[],\"snapshot\":$snapshot}",
            ContentType.Application.Json,
            HttpStatusCode.OK
        )
    }

    private suspend fun ApplicationCall.sse() {
        val ok = authorized(autoRegister = false) ?: return

        val channel = HubEventHub.queue(ok.agentKey)
        response.header(HttpHeaders.CacheControl, "no-cache")
        response.header(HttpHeaders.Connection, "keep-alive")
        response.header("X-Accel-Buffering", "no")
        respondTextWriter(ContentType.Text.EventStream, writer = {
            try {
                write(": connected ${ok.agentKey}\n\n")
                write("retry: 3000\n\n")
                flush()
                while (true) {
                    val event = withTimeoutOrNull(KEEP_ALIVE_INTERVAL_MS) {
                        channel.receiveCatching().getOrNull()
                    }
                    // The hub stopped: end the stream cleanly instead of hanging.
                    if (channel.isClosedForReceive) break
                    if (event != null) {
                        HubDelivery.noteTaken(ok.agentKey, seqOf(event))
                        write("data: $event\n\n")
                    } else {
                        HubDelivery.noteEmptyPoll(ok.agentKey)
                        write(": keep-alive\n\n")
                    }
                    flush()
                }
            } catch (e: IOException) {
                // Client disconnected — stop streaming.
            }
        })
    }

    private suspend fun ApplicationCall.listMessages() {
        val ok = authorized(autoRegister = false) ?: return
        val bridge = requireBridge() ?: return
        val limit = request.queryParameters["limit"]
            ?.toIntOrNull()
            ?.coerceIn(1, OrchestratorBridge.MAX_HISTORY)
            ?: DEFAULT_MESSAGE_LIMIT
        // `?room=grp-…` narrows the feed to one room; without it the answer is the merge of the
        // agent's personal thread and every room it belongs to.
        respondHub(bridge.listMessages(ok.agentKey, limit, request.queryParameters["room"]))
    }

    private suspend fun ApplicationCall.postMessage() {
        val ok = authorized(autoRegister = false) ?: return
        val bridge = requireBridge() ?: return

        val body: String? = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val result = bridge.handleMessage(ok.agentKey, body)
        HubLog.info("agent", "сообщение от ${ok.agentKey}: HTTP ${result.code}")
        respondHub(result)
    }

    /**
     * `GET /agent/{key}/memory?limit=N` — the agent's notebook («единая нить»).
     *
     * Never auto-registers: a notebook belongs to an agent the hub already knows. The `limit`
     * parameter is optional; a missing or malformed value falls back to
     * `MemoryNotebook.DEFAULT_LIMIT` rather than failing the request.
     */
    private suspend fun ApplicationCall.getMemory() {
        val ok = authorized(autoRegister = false) ?: return
        val bridge = requireBridge() ?: return
        respondHub(bridge.readNotebook(ok.agentKey, request.queryParameters["limit"]))
    }

    /** `POST /agent/{key}/memory` — appends one record; the body is validated in the bridge. */
    private suspend fun ApplicationCall.postMemory() {
        val ok = authorized(autoRegister = false) ?: return
        val bridge = requireBridge() ?: return

        val body: String? = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        respondHub(bridge.appendMemory(ok.agentKey, body))
    }


    // ------------------------------------------------------------------ files

    /**
     * Files are hub-wide and carry no agent identity, so the guard is the hub key itself —
     * exactly the one `/debug/logs` already uses. Returns false when the answer was sent.
     */
    private suspend fun ApplicationCall.hubKeyAllowed(): Boolean {
        val hubKey = request.queryParameters["hubKey"] ?: request.queryParameters["hub_key"]
        val rejection = HubKeys.validate(hubKey)
        if (rejection != null) {
            respondText(
                HubJson.error("invalid_hub_key", "hub key rejected: " + rejection.name.lowercase()),
                ContentType.Application.Json,
                HttpStatusCode.Unauthorized
            )
            return false
        }
        // Ф5: у внешнего агента ключ с областью «agent». Переписка, свои задачи и отчёты —
        // можно; файлы хаба, настройки, мосты и решения — нет.
        val owner = requireBridge()?.agentByKey(hubKey.orEmpty())
        // Ключ, который ни к кому не привязан, — не «оператор по умолчанию»: раньше любая
        // строка AGENTBRIDGE_* проходила как человек (проверено живьём: придуманный ключ
        // удалял агента). Пускаем только известные записи, остальное — 401.
        if (owner == null) {
            respondText(
                HubJson.error(
                    "unknown_hub_key",
                    "ключ не привязан ни к одному агенту — сначала GET /agent/{key}/card"
                ),
                ContentType.Application.Json,
                HttpStatusCode.Unauthorized
            )
            return false
        }
        if (owner.scope == "agent") {
            val path = request.local.uri.substringBefore('?')
            val method = request.local.method.value
            val scopedOut = path.startsWith("/api/v1/config") ||
                path.startsWith("/config") ||
                path.startsWith("/api/v1/agents") && method != "GET" ||
                path.startsWith("/api/v1/files") || path.startsWith("/files") ||
                path.startsWith("/api/v1/bridges") || path.startsWith("/bridges") ||
                path.startsWith("/api/v1/decisions") && method != "GET" ||
                path.startsWith("/decisions") && method != "GET" ||
                path.startsWith("/api/v1/tasks") && method == "DELETE" ||
                path.startsWith("/api/v1/skills") && method != "GET" ||
                path.startsWith("/api/v1/backup") ||
                path.startsWith("/skills") && method != "GET"
            if (scopedOut) {
                respondText(
                    HubJson.error(
                        "scope_denied",
                        "ключ агента не даёт доступ к $path — нужна область operator"
                    ),
                    ContentType.Application.Json,
                    HttpStatusCode.Forbidden
                )
                return false
            }
        }
        return true
    }

    /** `GET /files?hubKey=…&limit=N` — what the vault holds right now. */
    private suspend fun ApplicationCall.listFiles() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        respondHub(bridge.listFiles(request.queryParameters["limit"]))
    }

    /**
     * `POST /files?hubKey=…&name=report.md` with the raw body as the file.
     *
     * The size is checked before the body is read when the client declares it, and again after
     * reading, so neither a lying `Content-Length` nor a chunked body can exceed the cap.
     */
    private suspend fun ApplicationCall.uploadFile() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        val declared = request.contentLength()
        if (declared != null && declared > FileVault.MAX_BYTES) {
            respondText(
                HubJson.error("file_too_large", "a file must be at most ${FileVault.MAX_BYTES} bytes"),
                ContentType.Application.Json,
                HttpStatusCode.PayloadTooLarge
            )
            return
        }
        val bytes = try {
            // receiveStream is an ApplicationCall extension, not an ApplicationRequest one.
            receiveStream().use { it.readBytes() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            respondText(
                HubJson.error("bad_body", "the request body could not be read"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val mime = runCatching { request.contentType().toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        respondHub(bridge.saveFile(request.queryParameters["name"] ?: request.headers["X-File-Name"], mime, bytes))
    }


    /**
     * `POST /ack?key=<agentKey>` — «I have actually read these messages» (§7 «прочитано»).
     *
     * One endpoint for one or many ids, so a polling client can ack whatever it just took without
     * a request per message. The agent's own key decides which rows may be touched: an ack for a
     * message addressed to another agent is never silently applied, it is reported as `skipped`.
     * Body: `{"ids":[12,13]}` or `{"id":12}`; a missing body is an error, not an empty success.
     */
    private suspend fun ApplicationCall.ackMessages() {
        // Same auth path as every other agent route (path segment or `?key=`, Bearer accepted).
        val ok = authorized(autoRegister = false) ?: return
        val bridge = requireBridge() ?: return
        val raw = runCatching {
            receiveStream().use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        val ids = Regex("\\d+")
            .findAll(raw.orEmpty())
            .mapNotNull { it.value.toLongOrNull() }
            .toList()
        if (ids.isEmpty()) {
            respondText(
                HubJson.error("missing_ids", "send {\"ids\":[1,2]} with at least one message id"),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest
            )
            return
        }
        val result = bridge.markRead(ok.agentKey, ids)
        respondHub(result)
    }

    /**
     * `GET /files/{id}?hubKey=…` — the bytes, or base64 JSON for images (the shape a vision model
     * and a chat client both understand). `?download=true` forces the raw body even for an image.
     */
    private suspend fun ApplicationCall.downloadFile(fileId: String) {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        val row = bridge.fileRow(fileId)
        if (row == null) {
            respondText(
                HubJson.error("file_not_found", "there is no file with id \"$fileId\""),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        val file = FileVault.resolve(row)
        if (file == null || !file.exists()) {
            respondText(
                HubJson.error("file_missing", "the row exists but its bytes are gone"),
                ContentType.Application.Json,
                HttpStatusCode.NotFound
            )
            return
        }
        // `?text=true` returns only the recognised/parsed text — cheaper than the bytes for a
        // model that just needs to read a screenshot (§10 OCR).
        if (request.queryParameters["text"] == "true") {
            val text = bridge.fileText(fileId)
            if (text == null) {
                respondText(
                    HubJson.error("no_text", "no text is available for this file"),
                    ContentType.Application.Json,
                    HttpStatusCode.NotFound
                )
            } else {
                val json = "{\"id\":" + row.id +
                    ",\"name\":" + HubJson.esc(row.filename) +
                    ",\"text\":" + HubJson.esc(text) + "}"
                respondText(json, ContentType.Application.Json, HttpStatusCode.OK)
            }
            return
        }
        val wantsBase64 = request.queryParameters["base64"] == "true" ||
            request.queryParameters["format"] == "base64"
        if (wantsBase64 || (row.isImage && request.queryParameters["download"] != "true")) {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes == null) {
                respondText(
                    HubJson.error("file_unreadable", "the file could not be read"),
                    ContentType.Application.Json,
                    HttpStatusCode.ServiceUnavailable
                )
                return
            }
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val json = buildString {
                append('{')
                append("\"id\":").append(row.id).append(',')
                append("\"name\":").append(HubJson.esc(row.filename)).append(',')
                append("\"size\":").append(row.size).append(',')
                append("\"mime\":").append(HubJson.esc(row.mimeType)).append(',')
                append("\"isImage\":").append(row.isImage).append(',')
                append("\"base64\":").append(HubJson.esc(encoded))
                append('}')
            }
            respondText(json, ContentType.Application.Json, HttpStatusCode.OK)
            return
        }
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes == null) {
            respondText(
                HubJson.error("file_unreadable", "the file could not be read"),
                ContentType.Application.Json,
                HttpStatusCode.ServiceUnavailable
            )
            return
        }
        val type = runCatching { ContentType.parse(row.mimeType) }.getOrDefault(ContentType.Application.OctetStream)
        respondBytes(bytes, type, HttpStatusCode.OK)
    }

    /** `DELETE /files/{id}?hubKey=…` — drops the row and the bytes. */
    private suspend fun ApplicationCall.removeFile(fileId: String) {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        respondHub(bridge.deleteFile(fileId))
    }


    // ---------------------------------------------------------------- bridges

    /** `GET /bridges?hubKey=…` — honest state of Termux, Tasker and Shizuku on this phone. */
    private suspend fun ApplicationCall.bridgesStatus() {
        if (!hubKeyAllowed()) return
        val status = SystemBridges.status()
        val json = buildString {
            append('{')
            append("\"enabled\":").append(status.enabled).append(',')
            append("\"termux\":{")
            append("\"installed\":").append(status.termuxInstalled).append(',')
            append("\"permission\":").append(status.termuxPermission).append(',')
            append("\"allowed\":").append(status.termuxAllowed)
            append("},")
            append("\"tasker\":{")
            append("\"installed\":").append(status.taskerInstalled).append(',')
            append("\"permission\":").append(status.taskerPermission).append(',')
            append("\"allowed\":").append(status.taskerAllowed)
            append("},")
            append("\"shizuku\":{")
            append("\"installed\":").append(status.shizukuInstalled).append(',')
            append("\"running\":").append(status.shizukuRunning).append(',')
            append("\"permission\":").append(status.shizukuPermission).append(',')
            append("\"allowed\":").append(status.shizukuAllowed)
            append("},")
            append("\"allowlist\":[")
            status.allowlist.forEachIndexed { i, cmd ->
                if (i > 0) append(',')
                append(HubJson.esc(cmd))
            }
            append("]}")
        }
        respondText(json, ContentType.Application.Json, HttpStatusCode.OK)
    }

    /**
     * `POST /bridges/execute?hubKey=…` with `{"bridge":"termux","command":"uname","args":["-a"]}`,
     * `{"bridge":"tasker","task":"Имя задачи","par1":"…","par2":"…"}` or
     * `{"bridge":"shizuku","command":"pm list packages"}`.
     *
     * The answer is a real verdict, never a promise: `202` means "handed to the other app",
     * `501` means the bridge cannot do it here, `403` means the operator did not allow it.
     */
    private suspend fun ApplicationCall.bridgesExecute() {
        if (!hubKeyAllowed()) return
        val body: String = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val kind = jsonText(body, "bridge") ?: ""
        val command = jsonText(body, "command") ?: jsonText(body, "task") ?: ""
        val startedAt = System.currentTimeMillis()
        // Termux and Shizuku wait for a real receipt, so the blocking work leaves the event loop.
        val outcome = withContext(Dispatchers.IO) {
            SystemBridges.execute(
                kind = kind,
                command = command,
                args = jsonStrings(body, "args"),
                task = jsonText(body, "task") ?: "",
                par1 = jsonText(body, "par1") ?: "",
                par2 = jsonText(body, "par2") ?: ""
            )
        }
        val ok = outcome.code in 200..299
        // A bridge dispatch is a real tool invocation, so it is written to the journal through the
        // one helper (Ф0). A journal write never changes the answer the caller receives.
        ToolCallJournal.record(
            tool = if (kind.isBlank()) "bridges.unknown" else "bridges.$kind",
            actor = OrchestratorBridge.HUB_SENDER,
            args = command,
            success = ok,
            summary = outcome.message,
            error = if (ok) null else outcome.message,
            durationMs = System.currentTimeMillis() - startedAt
        )
        val json = "{\"ok\":$ok,\"code\":${outcome.code},\"message\":${HubJson.esc(outcome.message)}}"
        respondText(json, ContentType.Application.Json, HttpStatusCode.fromValue(outcome.code))
    }

    /** One numeric field of a flat JSON object, either bare (`300`) or quoted (`"300"`). */
    private fun jsonLong(body: String, field: String): Long? {
        val bare = Regex("\"" + Regex.escape(field) + "\"\\s*:\\s*(\\d+)").find(body)
            ?.groupValues?.getOrNull(1)?.toLongOrNull()
        return bare ?: jsonText(body, field)?.toLongOrNull()
    }

    /** One string field of a flat JSON object; `null` when absent or not a string. */
    /** Reads a top-level JSON field of any type as its raw JSON text (`{...}`, `[...]`, `"x"`, `1`). */
    private fun jsonRawField(body: String, field: String): String? = try {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(body)
        val obj = root as? kotlinx.serialization.json.JsonObject ?: return null
        val value = obj[field] ?: return null
        if (value is kotlinx.serialization.json.JsonPrimitive && value.isString) value.content
        else value.toString()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    private fun jsonText(body: String, field: String): String? {
        val match = Regex("\"" + Regex.escape(field) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(body)
            ?: return null
        return unescapeJson(match.groupValues[1])
    }

    /** An array of strings under [field], empty when absent. */
    private fun jsonStrings(body: String, field: String): List<String> {
        val match = Regex("\"" + Regex.escape(field) + "\"\\s*:\\s*\\[([^\\]]*)\\]").find(body)
            ?: return emptyList()
        return Regex("\"((?:\\\\.|[^\"\\\\])*)\"").findAll(match.groupValues[1])
            .map { unescapeJson(it.groupValues[1]) }
            .toList()
    }

    private fun unescapeJson(raw: String): String = buildString {
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'b' -> append('\b')
                    '"' -> append('"')
                    '\\' -> append('\\')
                    else -> append(next)
                }
                i += 2
            } else {
                append(ch)
                i++
            }
        }
    }


    // -------------------------------------------------------------- decisions

    /** `GET /decisions?hubKey=…&limit=N` — newest verdicts, plus the name of the trail file. */
    private suspend fun ApplicationCall.decisionsList() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        val result = bridge.decisionsJson(request.queryParameters["limit"])
        if (request.queryParameters["trail"] != "true" || !result.isSuccess) {
            respondHub(result)
            return
        }
        // `?trail=true` appends the file itself: the session map is a cache, the file is the truth.
        val trail = bridge.decisionTrail()
        val json = result.json.dropLast(1) + ",\"trail\":" + HubJson.esc(trail) + "}"
        respondText(json, ContentType.Application.Json, HttpStatusCode.fromValue(result.code))
    }

    /**
     * `POST /decisions?hubKey=…` with `{"messageId":12,"status":"APPROVED","comment":"…"}`.
     *
     * `decidedBy` defaults to «человек» because this endpoint is the human's switch; an agent that
     * calls it with its own name is recorded as the author, which keeps the trail honest.
     */
    private suspend fun ApplicationCall.decisionRecord() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        val body: String = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        respondHub(
            bridge.recordMessageDecision(
                messageIdRaw = jsonText(body, "messageId") ?: jsonText(body, "id"),
                statusRaw = jsonText(body, "status"),
                comment = jsonText(body, "comment"),
                decidedBy = jsonText(body, "decidedBy") ?: "человек"
            )
        )
    }


    // ------------------------------------------------------------- compaction

    /**
     * `POST /compact?hubKey=…` with `{"groupId":"grp-…"}` or `{"taskId":"task-…","keep":20}`.
     *
     * Returns `{"compacted":true,"archived":N,"keep":K,"summaryMessageId":M}` or
     * `{"compacted":false,"reason":"too_short",…}`. Nothing is deleted: folded rows only get
     * `isArchived = 1`.
     */
    private suspend fun ApplicationCall.compactHistory() {
        if (!hubKeyAllowed()) return
        val bridge = requireBridge() ?: return
        val body: String = try {
            receiveText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        respondHub(
            bridge.compactHistory(
                groupId = jsonText(body, "groupId"),
                taskId = jsonText(body, "taskId"),
                keepRaw = jsonText(body, "keep")
            )
        )
    }

    // ----------------------------------------------------------------- helpers





    /** `200`/`202`/`4xx` + JSON body. */
    private suspend fun ApplicationCall.respondHub(result: HubResult) {
        respondText(result.json, ContentType.Application.Json, HttpStatusCode.fromValue(result.code))
    }

    private suspend fun ApplicationCall.requireBridge(): OrchestratorBridge? {
        val bridge = bridgeOrchestrator
        if (bridge == null) {
            respondHub(HubResult.unavailable(HubJson.error("bridge_unavailable", "the hub database is not attached yet")))
        }
        return bridge
    }

    /**
     * Validates the key pair and the agent record.
     *
     * Returns `null` after responding when the request must not proceed; the caller then
     * simply returns. 400 for a missing key, 401 for a bad hub key, 403 for a blocked
     * agent, 404 for an unknown agent, 503 when the database is not attached.
     */
    private suspend fun ApplicationCall.authorized(autoRegister: Boolean): Auth.Ok? {
        val auth = resolveAuth()
        if (auth is Auth.Denied) {
            respondHub(auth.result)
            return null
        }
        val ok = auth as Auth.Ok
        val bridge = requireBridge() ?: return null
        val gate = bridge.authorizeAgent(ok.agentKey, ok.hubKey, clientIp(), autoRegister)
        if (gate != null) {
            respondHub(gate)
            return null
        }
        // Дальше по коду «ключ агента» — это id его записи: агент, созданный в хабе, приходит
        // с ключом, а id у него свой. Без этой нормализации сообщения и события уезжали бы
        // на запись-дубль, где agentId равен строке ключа.
        val record = bridge.agentRecord(ok.agentKey)
        return if (record == null || record.agentId == ok.agentKey) {
            ok
        } else {
            ok.copy(agentKey = record.agentId)
        }
    }

    private fun ApplicationCall.resolveAuth(): Auth {
        val agentKey = parameters["key"]?.takeIf { it.isNotBlank() }
            ?: request.queryParameters["key"]?.takeIf { it.isNotBlank() }
        if (agentKey == null) {
            return Auth.Denied(
                HubResult.badRequest(
                    HubJson.error("missing_key", "parameter \"key\" is required (path segment or query)")
                )
            )
        }
        val hubKey = request.queryParameters["hubKey"] ?: request.queryParameters["hub_key"]
        val rejection = HubKeys.validate(hubKey)
        if (rejection != null) {
            return Auth.Denied(
                HubResult.unauthorized(
                    HubJson.error("invalid_hub_key", "hub key rejected: ${rejection.name.lowercase()}")
                )
            )
        }
        return Auth.Ok(agentKey, hubKey.orEmpty())
    }

    private fun ApplicationCall.clientIp(): String =
        request.headers["X-Forwarded-For"]
            ?.substringBefore(',')
            ?.trim()
            .orEmpty()
            .ifBlank { request.local.remoteHost }

    /** Result of [resolveAuth]: either a validated key pair or the error to send. */
    private sealed class Auth {
        data class Ok(val agentKey: String, val hubKey: String) : Auth()
        data class Denied(val result: HubResult) : Auth()
    }

    companion object {
        /** Long-poll window when the client does not ask for one. */
        const val DEFAULT_POLL_TIMEOUT_SEC = 25
        const val MIN_POLL_TIMEOUT_SEC = 1
        const val MAX_POLL_TIMEOUT_SEC = 55

        /** Comment-only SSE frame sent when nothing happened, so proxies keep the socket open. */
        const val KEEP_ALIVE_INTERVAL_MS = 15_000L

        const val DEFAULT_MESSAGE_LIMIT = 20

        /** Lock lifetime `POST /api/v1/locks` applies when the caller does not ask for one. */
        const val DEFAULT_LOCK_TTL_SEC = 300L

        @Volatile
        private var INSTANCE: ExternalAgentServer? = null

        fun getInstance(bridge: OrchestratorBridge? = null): ExternalAgentServer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ExternalAgentServer(bridge).also { INSTANCE = it }
            }
        }
    }
}

/** Pulls the `seq` of a serialised event so the chat can tell «забрал это сообщение» from «забрал что-то». */
private fun seqOf(event: String): Long =
    Regex("\"seq\"\\s*:\\s*(\\d+)").find(event)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
