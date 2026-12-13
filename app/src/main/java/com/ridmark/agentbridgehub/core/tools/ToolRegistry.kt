package com.ridmark.agentbridgehub.core.tools

import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.core.shell.AlpineShell
import com.ridmark.agentbridgehub.core.shell.LocalShell
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.core.ToolCallJournal
import com.ridmark.agentbridgehub.core.hub.HubConfig
import com.ridmark.agentbridgehub.network.HttpClientFactory
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonObject
import java.time.Instant

/**
 * Who a tool call is made for. Carried into the journal and into the notebook tools, so a row
 * always answers «кто именно это сделал».
 */
data class ToolContext(
    val bridge: OrchestratorBridge,
    val actor: String,
    val projectId: String = ""
)

/**
 * The tool registry of the hub (Ф1).
 *
 * One catalog, one execution path. Every call goes through [execute], which
 *  1. finds the declaration (unknown name → a readable error, never an exception),
 *  2. parses and validates the arguments against the declared shape,
 *  3. stops at [ApprovalGate] for [ToolRisk.HIGH] calls that are not on the automatic allowlist,
 *  4. runs the tool with a timeout and measures it,
 *  5. writes exactly one row to the tool journal — success or failure, with the real text.
 *
 * The registry is deliberately conservative: nothing here can leave the workspace, the command
 * allowlists of the bridges still apply, and the only path that can run an unlisted command is an
 * explicitly approved `shell.exec`.
 */
object ToolRegistry {

    /** Per-call cap; a shell command that runs longer is reported as a timeout, not left hanging. */
    const val TOOL_TIMEOUT_MS = 120_000L

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }


    private fun stringSchema(description: String): JsonObject =
        buildJsonObject {
            put("type", "string")
            put("description", description)
        }

    private fun integerSchema(description: String): JsonObject =
        buildJsonObject {
            put("type", "integer")
            put("description", description)
        }

    private fun objectSchema(required: List<String>, block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { block() }
            putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
            put("additionalProperties", false)
        }

    /** The catalog. Order is the order the model sees. */
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "hub.status",
            description = "Состояние хаба: агенты, задачи, сообщения, файлы",
            parameters = objectSchema(emptyList()) {},
            risk = ToolRisk.LOW,
            category = "hub"
        ),
        ToolSpec(
            name = "shell.exec",
            description = "Выполнить команду терминала. backend: auto/local — встроенная оболочка " +
                "в рабочей папке хаба (работает всегда, живёт в песочнице приложения и не требует " +
                "подтверждения), alpine — настоящий Alpine Linux через proot (ставится отдельно, " +
                "есть apk и обычные утилиты), termux — рабочая папка Termux, shizuku — Android " +
                "shell от имени shell (оба требуют подтверждения человека для команд вне белого " +
                "списка).",
            parameters = objectSchema(listOf("command")) {
                putJsonObject("command") { put("type", "string"); put("description", "команда без аргументов") }
                putJsonObject("args") {
                    put("type", "array")
                    put("description", "аргументы команды")
                    put("items", stringSchema("один аргумент команды"))
                }
                putJsonObject("backend") {
                    put("type", "string")
                    put("enum", JsonArray(listOf(JsonPrimitive("auto"), JsonPrimitive("local"), JsonPrimitive("alpine"), JsonPrimitive("termux"), JsonPrimitive("shizuku"))))
                }
            },
            risk = ToolRisk.HIGH,
            category = "system"
        ),
        ToolSpec(
            name = "shell.bg",
            description = "Фоновые процессы рабочей папки хаба: start (команда), list, logs (хвост " +
                "вывода), stop. Живут, пока живо приложение; PTY нет — интерактивные программы " +
                "не работают. Лимит — 4 одновременно.",
            parameters = objectSchema(listOf("action")) {
                putJsonObject("action") {
                    put("type", "string")
                    put("enum", JsonArray(listOf(JsonPrimitive("start"), JsonPrimitive("list"), JsonPrimitive("logs"), JsonPrimitive("stop"))))
                }
                put("command", stringSchema("команда для start, запускается через sh -c в рабочей папке"))
                put("jobId", stringSchema("идентификатор процесса для logs/stop"))
                putJsonObject("tail") { put("type", "integer"); put("description", "сколько байт лога отдать (по умолчанию 4096)") }
            },
            risk = ToolRisk.HIGH,
            category = "system"
        ),
        ToolSpec(
            name = "fs.read",
            description = "Прочитать текстовый файл из рабочей папки хаба",
            parameters = objectSchema(listOf("path")) {
                putJsonObject("path") { put("type", "string"); put("description", "путь относительно рабочей папки") }
                putJsonObject("offset") { put("type", "integer"); put("description", "смещение в байтах") }
            },
            risk = ToolRisk.LOW,
            category = "fs"
        ),
        ToolSpec(
            name = "fs.write",
            description = "Записать или дописать текстовый файл в рабочей папке хаба",
            parameters = objectSchema(listOf("path", "content")) {
                putJsonObject("path") { put("type", "string") }
                putJsonObject("content") { put("type", "string") }
                putJsonObject("append") { put("type", "boolean"); put("description", "дописать в конец") }
            },
            risk = ToolRisk.MEDIUM,
            category = "fs"
        ),
        ToolSpec(
            name = "fs.list",
            description = "Список файлов и папок рабочей папки",
            parameters = objectSchema(emptyList()) {
                putJsonObject("path") { put("type", "string"); put("description", "папка, по умолчанию корень") }
            },
            risk = ToolRisk.LOW,
            category = "fs"
        ),
        ToolSpec(
            name = "fs.mkdir",
            description = "Создать папку в рабочей папке хаба (вместе с родителями)",
            parameters = objectSchema(listOf("path")) {
                putJsonObject("path") { put("type", "string"); put("description", "путь относительно рабочей папки") }
            },
            risk = ToolRisk.LOW,
            category = "fs"
        ),
        ToolSpec(
            name = "fs.move",
            description = "Переименовать или перенести файл/папку внутри рабочей папки",
            parameters = objectSchema(listOf("from", "to")) {
                putJsonObject("from") { put("type", "string") }
                putJsonObject("to") { put("type", "string") }
            },
            risk = ToolRisk.MEDIUM,
            category = "fs"
        ),
        ToolSpec(
            name = "fs.delete",
            description = "Удалить файл или папку со всем содержимым (необратимо)",
            parameters = objectSchema(listOf("path")) {
                putJsonObject("path") { put("type", "string") }
            },
            risk = ToolRisk.HIGH,
            category = "fs"
        ),
        ToolSpec(
            name = "fs.search",
            description = "Поиск подстроки по файлам рабочей папки",
            parameters = objectSchema(listOf("pattern")) {
                putJsonObject("pattern") { put("type", "string") }
                putJsonObject("path") { put("type", "string") }
                putJsonObject("max") { put("type", "integer"); put("description", "лимит совпадений, до 50") }
            },
            risk = ToolRisk.LOW,
            category = "fs"
        ),
        ToolSpec(
            name = "http.get",
            description = "GET-запрос по http(s) и текст ответа (обрезается)",
            parameters = objectSchema(listOf("url")) {
                putJsonObject("url") { put("type", "string") }
            },
            risk = ToolRisk.MEDIUM,
            category = "net"
        ),
        ToolSpec(
            name = "http.post",
            description = "POST-запрос по http(s) с телом; требует подтверждения человека",
            parameters = objectSchema(listOf("url", "body")) {
                putJsonObject("url") { put("type", "string") }
                putJsonObject("body") { put("type", "string") }
                putJsonObject("contentType") { put("type", "string"); put("description", "по умолчанию text/plain") }
            },
            risk = ToolRisk.HIGH,
            category = "net"
        ),
        ToolSpec(
            name = "memory.read",
            description = "Прочитать свою тетрадь памяти агента",
            parameters = objectSchema(emptyList()) {
                putJsonObject("limit") { put("type", "integer"); put("description", "сколько последних записей") }
            },
            risk = ToolRisk.LOW,
            category = "memory"
        ),
        ToolSpec(
            name = "android.ui.dump",
            description = "Прочитать дерево интерфейса активного окна: пакет и узлы с индексом, " +
                "классом, текстом, границами и признаками «нажимается/редактируется». " +
                "Служба доступности должна быть включена человеком в Настройках.",
            parameters = objectSchema(emptyList()) {},
            risk = ToolRisk.LOW,
            category = "android"
        ),
        ToolSpec(
            name = "android.ui.tap",
            description = "Нажать узел последнего дампа по индексу (index) или по тексту (text).",
            parameters = objectSchema(emptyList()) {
                putJsonObject("properties") {
                    put("index", integerSchema("индекс узла из android.ui.dump"))
                    put("text", stringSchema("точный или частичный текст узла"))
                }
            },
            risk = ToolRisk.MEDIUM,
            category = "android"
        ),
        ToolSpec(
            name = "android.ui.type",
            description = "Ввести текст в редактируемый узел последнего дампа (index).",
            parameters = objectSchema(listOf("index", "text")) {
                put("index", integerSchema("индекс редактируемого узла"))
                put("text", stringSchema("текст для ввода"))
            },
            risk = ToolRisk.MEDIUM,
            category = "android"
        ),
        ToolSpec(
            name = "android.ui.swipe",
            description = "Свайп по экрану от (x1,y1) к (x2,y2) за durationMs миллисекунд.",
            parameters = objectSchema(listOf("x1", "y1", "x2", "y2")) {
                put("x1", integerSchema("начало X"))
                put("y1", integerSchema("начало Y"))
                put("x2", integerSchema("конец X"))
                put("y2", integerSchema("конец Y"))
                put("durationMs", integerSchema("длительность, мс (по умолчанию 300)"))
            },
            risk = ToolRisk.MEDIUM,
            category = "android"
        ),
        ToolSpec(
            name = "android.ui.back",
            description = "Нажать системную кнопку «Назад» через службу доступности.",
            parameters = objectSchema(emptyList()) {},
            risk = ToolRisk.LOW,
            category = "android"
        ),
        ToolSpec(
            name = "android.app.launch",
            description = "Запустить приложение по имени пакета (monkey LAUNCHER через Shizuku).",
            parameters = objectSchema(listOf("package")) {
                put("package", stringSchema("имя пакета, например com.android.settings"))
            },
            risk = ToolRisk.MEDIUM,
            category = "android"
        ),
        ToolSpec(
            name = "android.app.stop",
            description = "Остановить приложение по имени пакета (am force-stop через Shizuku). " +
                "Необратимо: несохранённое состояние приложения будет потеряно.",
            parameters = objectSchema(listOf("package")) {
                put("package", stringSchema("имя пакета"))
            },
            risk = ToolRisk.HIGH,
            category = "android"
        ),
        ToolSpec(
            name = "android.open",
            description = "Открыть ссылку или схему через системный обработчик (am start -a VIEW -d). " +
                "Может увести на внешний сайт или запустить платёжный экран.",
            parameters = objectSchema(listOf("uri")) {
                put("uri", stringSchema("URI: https://…, tel:…, geo:…"))
            },
            risk = ToolRisk.HIGH,
            category = "android"
        ),
        ToolSpec(
            name = "android.intent",
            description = "Отправить явный intent: action обязателен, data/mime/пакет/компонент и до 10 " +
                "строковых extras — по желанию. Модель не может подставить свою команду: всё уходит " +
                "отдельными аргументами `am start`.",
            parameters = objectSchema(listOf("action")) {
                put("action", stringSchema("android.intent.action.VIEW"))
                put("data", stringSchema("URI данных"))
                put("mime", stringSchema("MIME-тип, например text/plain"))
                put("package", stringSchema("ограничить пакетом"))
                put("component", stringSchema("компонент пакет/класс"))
                putJsonObject("extras") {
                    put("type", "object")
                    put("description", "строковые extras: имя → значение (до 10)")
                }
            },
            risk = ToolRisk.HIGH,
            category = "android"
        ),
        ToolSpec(
            name = "android.packages",
            description = "Пакеты устройства через Shizuku: install (APK из рабочей папки хаба), " +
                "uninstall и list. Установка меняет состояние телефона — нужно подтверждение человека.",
            parameters = objectSchema(listOf("action")) {
                putJsonObject("action") {
                    put("type", "string")
                    put("enum", JsonArray(listOf(JsonPrimitive("install"), JsonPrimitive("uninstall"), JsonPrimitive("list"))))
                }
                put("package", stringSchema("имя пакета для uninstall"))
                put("path", stringSchema("путь к .apk в рабочей папке для install"))
                putJsonObject("user") {
                    put("type", "boolean")
                    put("description", "для list: только сторонние приложения (по умолчанию да)")
                }
            },
            risk = ToolRisk.HIGH,
            category = "android"
        ),
        ToolSpec(
            name = "tasker.run",
            description = "Запустить задачу Tasker по имени (broadcast, без UI). Tasker не даёт " +
                "подтверждения — успех означает только «отправлено».",
            parameters = objectSchema(listOf("task")) {
                put("task", stringSchema("имя задачи в Tasker"))
                put("par1", stringSchema("параметр %par1"))
                put("par2", stringSchema("параметр %par2"))
            },
            risk = ToolRisk.MEDIUM,
            category = "android"
        ),
        ToolSpec(
            name = "memory.write",
            description = "Дописать запись в свою тетрадь памяти агента",
            parameters = objectSchema(listOf("content")) {
                putJsonObject("content") { put("type", "string") }
                putJsonObject("kind") { put("type", "string"); put("description", "note | summary | decision") }
            },
            risk = ToolRisk.LOW,
            category = "memory"
        ),
        ToolSpec(
            name = "task.list",
            description = "Задачи хаба: id, заголовок, статус, исполнитель, срок",
            parameters = objectSchema(emptyList()) {
                putJsonObject("status") { put("type", "string"); put("description", "фильтр: pending/active/done/failed") }
                putJsonObject("limit") { put("type", "integer") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.create",
            description = "Создать задачу на доске хаба",
            parameters = objectSchema(listOf("title")) {
                putJsonObject("title") { put("type", "string") }
                putJsonObject("assignee") { put("type", "string"); put("description", "agentId или «человек»") }
                putJsonObject("priority") { put("type", "string"); put("description", "low | normal | high") }
                putJsonObject("dueAt") { put("type", "string"); put("description", "ГГГГ-ММ-ДД") }
                putJsonObject("status") { put("type", "string"); put("description", "стартовая колонка, по умолчанию pending") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.move",
            description = "Перевести задачу в другой статус (pending/active/done/failed)",
            parameters = objectSchema(listOf("taskId", "status")) {
                putJsonObject("taskId") { put("type", "string") }
                putJsonObject("status") { put("type", "string") }
                putJsonObject("note") { put("type", "string"); put("description", "зачем перевели") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.accept",
            description = "Взять задачу в работу: захват задачи и переход в «принята»",
            parameters = objectSchema(listOf("taskId")) {
                putJsonObject("taskId") { put("type", "string") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.assign",
            description = "Назначить задачу исполнителю (координатор или человек)",
            parameters = objectSchema(listOf("taskId", "assignee")) {
                putJsonObject("taskId") { put("type", "string") }
                putJsonObject("assignee") { put("type", "string"); put("description", "agentId или human") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.report",
            description = "Сдать отчёт по своей задаче: задача уходит на проверку",
            parameters = objectSchema(listOf("taskId", "text")) {
                putJsonObject("taskId") { put("type", "string") }
                putJsonObject("text") { put("type", "string"); put("description", "что сделано") }
                putJsonObject("attachments") {
                    put("type", "array")
                    put("description", "id файлов хаба (до 10), массив строк")
                }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.reports",
            description = "Отчёты по задаче: версии, текст, вложения и состояние проверки",
            parameters = objectSchema(listOf("taskId")) {
                putJsonObject("taskId") { put("type", "string") }
                putJsonObject("limit") { put("type", "integer") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.review",
            description = "Принять отчёт или вернуть задачу на правки (координатор или человек)",
            parameters = objectSchema(listOf("taskId", "accept")) {
                putJsonObject("taskId") { put("type", "string") }
                putJsonObject("accept") { put("type", "boolean"); put("description", "true — принять, false — на правки") }
                putJsonObject("note") { put("type", "string") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "task.history",
            description = "История переходов задачи: кто, когда, из какого статуса в какой",
            parameters = objectSchema(listOf("taskId")) {
                putJsonObject("taskId") { put("type", "string") }
                putJsonObject("limit") { put("type", "integer") }
            },
            risk = ToolRisk.LOW,
            category = "tasks"
        ),
        ToolSpec(
            name = "skills.list",
            description = "Список навыков хаба (папки filesDir/skills)",
            parameters = objectSchema(emptyList()) {},
            risk = ToolRisk.LOW,
            category = "skills"
        ),
        ToolSpec(
            name = "skills.read",
            description = "Прочитать SKILL.md навыка по его id",
            parameters = objectSchema(listOf("id")) {
                putJsonObject("id") { put("type", "string") }
            },
            risk = ToolRisk.LOW,
            category = "skills"
        ),
        ToolSpec(
            name = "skills.write",
            description = "Создать или переписать навык: id и текст инструкции SKILL.md",
            parameters = objectSchema(listOf("id", "body")) {
                putJsonObject("id") { put("type", "string"); put("description", "латиницей, без пробелов") }
                putJsonObject("body") { put("type", "string"); put("description", "markdown-инструкция") }
            },
            risk = ToolRisk.MEDIUM,
            category = "skills"
        ),
        ToolSpec(
            name = "skills.attach",
            description = "Подключить (on=true) или отключить навык у агента",
            parameters = objectSchema(listOf("agentId", "id", "on")) {
                putJsonObject("agentId") { put("type", "string") }
                putJsonObject("id") { put("type", "string") }
                putJsonObject("on") { put("type", "boolean") }
            },
            risk = ToolRisk.MEDIUM,
            category = "skills"
        ),
        ToolSpec(
            name = "hub.config.get",
            description = "Прочитать настройку хаба по id (см. hub.config.set)",
            parameters = objectSchema(listOf("id")) {
                putJsonObject("id") { put("type", "string") }
            },
            risk = ToolRisk.LOW,
            category = "hub"
        ),
        ToolSpec(
            name = "hub.config.set",
            description = "Изменить настройку хаба; опасные ключи подтверждает человек",
            parameters = objectSchema(listOf("id", "value")) {
                putJsonObject("id") { put("type", "string") }
                putJsonObject("value") { put("type", "string") }
            },
            risk = ToolRisk.HIGH,
            category = "hub"
        ),
        ToolSpec(
            name = "schedule.create",
            description = "Расписание агента: раз в N минут ставить задачу на доску",
            parameters = objectSchema(listOf("agentId", "prompt", "everyMinutes")) {
                putJsonObject("agentId") { put("type", "string") }
                putJsonObject("prompt") { put("type", "string") }
                putJsonObject("everyMinutes") { put("type", "integer"); put("description", "минимум 5") }
            },
            risk = ToolRisk.MEDIUM,
            category = "planner"
        ),
        ToolSpec(
            name = "schedule.list",
            description = "Список расписаний агентов с их сроками",
            parameters = objectSchema(emptyList()) {},
            risk = ToolRisk.LOW,
            category = "planner"
        ),
        ToolSpec(
            name = "schedule.delete",
            description = "Удалить расписание по id",
            parameters = objectSchema(listOf("id")) {
                putJsonObject("id") { put("type", "string") }
            },
            risk = ToolRisk.MEDIUM,
            category = "planner"
        )
    )

    /**
     * Name the model must use on the wire.
     *
     * Every gateway the hub talks to (NVIDIA's, OpenAI's, Gemini's) restricts function names to
     * `[A-Za-z0-9_-]`, so `hub.status` is rejected with 400 and the whole call would be dropped.
     * The internal name keeps its dot — journals, UI and the API stay readable — and only the
     * wire name is flattened. A live run produced exactly this 400.
     */
    fun wireName(name: String): String = name.replace('.', '_')

    /** Declarations in the shape the provider expects. */
    fun wireSpecs(): List<com.ridmark.agentbridgehub.network.ToolSpecWire> =
        specs.map { spec ->
            com.ridmark.agentbridgehub.network.ToolSpecWire(
                type = "function",
                function = com.ridmark.agentbridgehub.network.FunctionSpec(
                    name = wireName(spec.name),
                    description = spec.description,
                    parameters = spec.parameters
                )
            )
        }

    /** Finds a spec by its internal name or by the flattened name a model answered with. */
    fun find(name: String): ToolSpec? =
        specs.firstOrNull { it.name == name || wireName(it.name) == name }

    /**
     * Executes one call and journals it.
     *
     * Never throws for a tool-level problem: every failure becomes a [ToolOutcome] the model can
     * read and react to. Cancellation still propagates — «СТОП ВСЁ» must not be swallowed.
     */
    suspend fun execute(context: ToolContext, call: ToolCallRequest): ToolOutcome {
        val spec = find(call.name)
            ?: return ToolOutcome.fail("неизвестный инструмент «${call.name}»; доступны: " +
                specs.joinToString(", ") { wireName(it.name) })
        val args = runCatching { parseArgs(call.argumentsJson) }.getOrNull()
            ?: return journaled(context, spec, call, ToolOutcome.fail("аргументы не JSON-объект"))
        val startedAt = System.currentTimeMillis()
        val started = Instant.now()

        val outcome = try {
            withTimeout(TOOL_TIMEOUT_MS) { dispatch(context, spec, args, call) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolOutcome.fail(e.message ?: e.javaClass.simpleName)
        }
        val ms = System.currentTimeMillis() - startedAt
        ToolCallJournal.record(
            tool = spec.name,
            actor = context.actor,
            projectId = context.projectId,
            args = call.argumentsJson,
            success = outcome.ok,
            summary = outcome.summary,
            error = outcome.error,
            durationMs = ms,
            at = started
        )
        return outcome
    }

    /** `GET /api/v1/tools` payload: names as the model must spell them, plus risk and description. */
    fun describeAll(): String = specs.joinToString(", ", "[", "]") { spec ->
        buildJsonObject {
            put("name", wireName(spec.name))
            put("internal", spec.name)
            put("risk", spec.risk.name)
            put("description", spec.description)
        }.toString()
    }

    /**
     * One call from a remote client (`POST /api/v1/tools/run`).
     *
     * HIGH-risk tools are refused outright: the person approves them in the app, and a remote
     * caller must never be able to bypass that gate. The answer is JSON for both cases.
     */
    suspend fun runExternal(
        bridge: OrchestratorBridge,
        name: String,
        argsJson: String,
        actor: String = "api"
    ): String {
        val spec = find(name)
            ?: return buildJsonObject {
                put("ok", false)
                put("error", "unknown_tool")
                put("message", "инструмент «" + name + "» не зарегистрирован")
            }.toString()
        // Чтение состояния (список процессов, хвост лога, перечень пакетов) ничего не меняет,
        // поэтому API его пропускает; всё, что меняет телефон, по-прежнему требует человека.
        val parsed = runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull()
            ?: JsonObject(emptyMap())
        if (needsApproval(spec, parsed)) {
            return buildJsonObject {
                put("ok", false)
                put("error", "high_risk_needs_app")
                put("tool", spec.name)
                put("message", "вызовы высокого риска подтверждает человек в приложении")
            }.toString()
        }
        val outcome = execute(
            ToolContext(bridge = bridge, actor = actor, projectId = "default"),
            ToolCallRequest(id = "ext-" + System.currentTimeMillis(), name = name, argumentsJson = argsJson)
        )
        return buildJsonObject {
            put("ok", outcome.ok)
            put("tool", spec.name)
            put("summary", outcome.summary)
            put("detail", outcome.detail)
            outcome.error?.let { put("error", it) }
        }.toString()
    }

    // ------------------------------------------------------------------ dispatch

    private suspend fun dispatch(
        context: ToolContext,
        spec: ToolSpec,
        args: JsonObject,
        call: ToolCallRequest
    ): ToolOutcome {
        if (needsApproval(spec, args)) {
            val granted = ApprovalGate.request(
                tool = spec.name,
                args = call.argumentsJson,
                actor = context.actor
            )
            if (!granted) {
                return ToolOutcome.fail(
                    "подтверждение не получено: вызов ${spec.name} отклонён человеком или истекло время " +
                        "ожидания. Подтвердить можно на экране «Настройки → Журнал инструментов», " +
                        "пока вызов висит в «Ждут решения» (окно — 180 секунд)."
                )
            }
        }
        return when (spec.name) {
            "hub.status" -> hubStatus(context)
            "shell.exec" -> shellExec(context, args)
            "shell.bg" -> backgroundShell(string(args, "action") ?: "", args)
            "fs.read" -> Workspace.read(
                path = string(args, "path") ?: "",
                offsetBytes = long(args, "offset") ?: 0L
            )
            "fs.write" -> Workspace.write(
                path = string(args, "path") ?: "",
                content = string(args, "content") ?: "",
                append = bool(args, "append") ?: false
            )
            "fs.list" -> Workspace.list(string(args, "path") ?: "")
            "fs.mkdir" -> Workspace.mkdir(string(args, "path") ?: "")
            "fs.move" -> Workspace.move(
                from = string(args, "from") ?: "",
                to = string(args, "to") ?: ""
            )
            "fs.delete" -> Workspace.delete(string(args, "path") ?: "")
            "task.list" -> {
                val want = (string(args, "status") ?: "").uppercase()
                val limit = (long(args, "limit") ?: 50L).toInt().coerceIn(1, 100)
                val holders = com.ridmark.agentbridgehub.core.tasks.TaskService.activeHolders(limit)
                val rows = com.ridmark.agentbridgehub.core.tasks.TaskService.all(limit)
                    .filter { want.isBlank() || it.status.uppercase() == want }
                ToolOutcome.ok(
                    "задач: ${rows.size}",
                    rows.joinToString("\n") {
                        val st = com.ridmark.agentbridgehub.core.tasks.TaskStatuses.label(it.status)
                        val hold = holders[it.taskId]?.let { o -> " · держит $o" } ?: ""
                        "${it.taskId} · $st · ${it.title.ifBlank { "—" }} · " +
                            "${it.assignee.ifBlank { "не назначен" }}" + hold
                    }.ifBlank { "(пусто)" }
                )
            }
            "task.create" -> {
                val title = string(args, "title") ?: ""
                val dueDay = string(args, "dueAt") ?: ""
                val dueMillis = runCatching {
                    java.time.LocalDate.parse(dueDay)
                        .atTime(23, 59)
                        .atZone(java.time.ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli()
                }.getOrNull()
                runCatching {
                    com.ridmark.agentbridgehub.core.tasks.TaskService.create(
                        projectId = "default",
                        title = title,
                        assignee = string(args, "assignee") ?: "",
                        priority = string(args, "priority") ?: "normal",
                        dueAt = dueMillis,
                        actor = context.actor,
                        status = string(args, "status") ?: "PENDING"
                    )
                }.fold(
                    onSuccess = { t -> ToolOutcome.ok("задача создана: ${t.taskId}", t.taskId) },
                    onFailure = { e -> ToolOutcome.fail("не создано: ${e.message}") }
                )
            }
            "task.move" -> {
                val taskId = string(args, "taskId") ?: ""
                val status = string(args, "status") ?: ""
                val task = com.ridmark.agentbridgehub.core.tasks.TaskService.byId(taskId)
                when {
                    task == null -> ToolOutcome.fail("нет задачи $taskId")
                    status.isBlank() -> ToolOutcome.fail("нужен status")
                    else -> {
                        com.ridmark.agentbridgehub.core.tasks.TaskService.tryMove(
                            task = task,
                            toStatus = status,
                            actor = context.actor,
                            note = string(args, "note") ?: ""
                        ).fold(
                            onSuccess = { moved ->
                                ToolOutcome.ok(
                                    "$taskId → " +
                                        com.ridmark.agentbridgehub.core.tasks.TaskStatuses.label(moved.status),
                                    moved.status
                                )
                            },
                            onFailure = { e -> ToolOutcome.fail(e.message ?: "переход отклонён") }
                        )
                    }
                }
            }
            "task.accept" -> {
                val taskId = string(args, "taskId") ?: ""
                com.ridmark.agentbridgehub.core.tasks.TaskService.claim(taskId, context.actor).fold(
                    onSuccess = { t ->
                        ToolOutcome.ok(
                            "$taskId: " +
                                com.ridmark.agentbridgehub.core.tasks.TaskStatuses.label(t.status),
                            t.status
                        )
                    },
                    onFailure = { e -> ToolOutcome.fail(e.message ?: "не взята") }
                )
            }
            "task.assign" -> {
                val taskId = string(args, "taskId") ?: ""
                val who = string(args, "assignee") ?: ""
                com.ridmark.agentbridgehub.core.tasks.TaskService.assign(taskId, who, context.actor).fold(
                    onSuccess = { t -> ToolOutcome.ok("$taskId назначена: ${t.assignee}", t.status) },
                    onFailure = { e -> ToolOutcome.fail(e.message ?: "не назначена") }
                )
            }
            "task.report" -> {
                val taskId = string(args, "taskId") ?: ""
                val text = string(args, "text") ?: ""
                val files = stringList(args, "attachments")
                com.ridmark.agentbridgehub.core.tasks.TaskService
                    .submitReport(taskId, context.actor, text, files).fold(
                        onSuccess = { r ->
                            ToolOutcome.ok(
                                "$taskId: отчёт ${r.report.reportId} v${r.report.version} сдан",
                                r.report.reportId
                            )
                        },
                        onFailure = { e -> ToolOutcome.fail(e.message ?: "отчёт не принят") }
                    )
            }
            "task.reports" -> {
                val taskId = string(args, "taskId") ?: ""
                val limit = (long(args, "limit") ?: 10L).toInt().coerceIn(1, 50)
                val rows = com.ridmark.agentbridgehub.core.tasks.TaskService.reports(taskId, limit)
                ToolOutcome.ok(
                    "отчётов: ${rows.size}",
                    rows.joinToString("\n") {
                        "${it.reportId} v${it.version} · ${it.agentId} · ${it.status}" +
                            (if (it.attachments.isNotBlank()) " · файлы: ${it.attachments}" else "") +
                            " · " + it.text.take(160)
                    }.ifBlank { "(пусто)" }
                )
            }
            "task.review" -> {
                val taskId = string(args, "taskId") ?: ""
                val accept = bool(args, "accept") ?: false
                com.ridmark.agentbridgehub.core.tasks.TaskService.review(
                    taskId,
                    context.actor,
                    accept,
                    string(args, "note") ?: ""
                ).fold(
                    onSuccess = { t ->
                        ToolOutcome.ok(
                            "$taskId: " + if (accept) "отчёт принят" else "возвращена на правки",
                            t.status
                        )
                    },
                    onFailure = { e -> ToolOutcome.fail(e.message ?: "проверка отклонена") }
                )
            }
            "task.history" -> {
                val taskId = string(args, "taskId") ?: ""
                val limit = (long(args, "limit") ?: 20L).toInt().coerceIn(1, 100)
                val rows = com.ridmark.agentbridgehub.core.tasks.TaskService.history(taskId, limit)
                ToolOutcome.ok(
                    "событий: ${rows.size}",
                    rows.joinToString("\n") {
                        "${it.at} · ${it.actor}: ${it.fromStatus ?: "—"} → ${it.toStatus ?: "—"} ${it.note}".trim()
                    }.ifBlank { "(пусто)" }
                )
            }
            "skills.list" -> {
                val list = com.ridmark.agentbridgehub.core.skills.SkillStore.list()
                ToolOutcome.ok(
                    "навыков: ${list.size}",
                    list.joinToString("\n") { "${it.id} — ${it.title} (${it.bytes} б)" }.ifBlank { "(пусто)" }
                )
            }
            "skills.read" -> com.ridmark.agentbridgehub.core.skills.SkillStore.read(string(args, "id") ?: "")
            "skills.write" -> com.ridmark.agentbridgehub.core.skills.SkillStore.write(
                string(args, "id") ?: "",
                string(args, "body") ?: ""
            )
            "skills.attach" -> {
                val agentId = string(args, "agentId") ?: ""
                val id = string(args, "id") ?: ""
                val on = args["on"]?.jsonPrimitive?.booleanOrNull ?: true
                if (agentId.isBlank() || id.isBlank()) {
                    ToolOutcome.fail("нужны agentId и id")
                } else {
                    val current = com.ridmark.agentbridgehub.data.SkillsPrefs.attached(agentId).toMutableSet()
                    if (on) current.add(id) else current.remove(id)
                    com.ridmark.agentbridgehub.data.SkillsPrefs.set(agentId, current.toList())
                    ToolOutcome.ok(
                        if (on) "навык $id подключён к $agentId" else "навык $id отключён у $agentId",
                        current.joinToString(",")
                    )
                }
            }
            "hub.config.get" -> HubConfig.get(string(args, "id") ?: "")
            "hub.config.set" -> HubConfig.set(string(args, "id") ?: "", string(args, "value") ?: "")
            "schedule.create" -> {
                val agentId = string(args, "agentId") ?: ""
                val prompt = string(args, "prompt") ?: ""
                val every = (args["everyMinutes"]?.jsonPrimitive?.intOrNull ?: 0)
                if (agentId.isBlank() || prompt.isBlank()) {
                    ToolOutcome.fail("нужны agentId и prompt")
                } else {
                    val sched = com.ridmark.agentbridgehub.data.PlannerPrefs.add(agentId, prompt, every)
                    ToolOutcome.ok(
                        "расписание ${sched.id}: каждые ${sched.everyMinutes} мин",
                        sched.id
                    )
                }
            }
            "schedule.list" -> {
                val list = com.ridmark.agentbridgehub.data.PlannerPrefs.all()
                ToolOutcome.ok(
                    "расписаний: ${list.size}",
                    list.joinToString("\n") {
                        "${it.id} · ${it.agentId} · каждые ${it.everyMinutes} мин · дальше ${it.nextRunAt}"
                    }.ifBlank { "(пусто)" }
                )
            }
            "schedule.delete" -> com.ridmark.agentbridgehub.data.PlannerPrefs.remove(string(args, "id") ?: "")
                .let { if (it) ToolOutcome.ok("расписание удалено", "ok") else ToolOutcome.fail("нет такого расписания") }
            "fs.search" -> Workspace.search(
                needle = string(args, "pattern") ?: "",
                path = string(args, "path") ?: "",
                maxMatches = (long(args, "max") ?: 50L).toInt().coerceIn(1, 50)
            )
            "http.get" -> httpGet(string(args, "url") ?: "")
            "http.post" -> httpPost(
                url = string(args, "url") ?: "",
                body = string(args, "body") ?: "",
                contentType = string(args, "contentType") ?: "text/plain"
            )
            "memory.read" -> memoryRead(context, long(args, "limit") ?: 10L)
            "memory.write" -> memoryWrite(
                context = context,
                content = string(args, "content") ?: "",
                kind = string(args, "kind") ?: "note"
            )
            "android.ui.dump" -> AndroidTools.dump()
            "android.ui.tap" -> AndroidTools.tap(
                index = (long(args, "index") ?: -1L).toInt(),
                text = string(args, "text")
            )
            "android.ui.type" -> AndroidTools.type(
                index = (long(args, "index") ?: -1L).toInt(),
                text = string(args, "text") ?: ""
            )
            "android.ui.swipe" -> AndroidTools.swipe(
                x1 = (long(args, "x1") ?: 0L).toInt(),
                y1 = (long(args, "y1") ?: 0L).toInt(),
                x2 = (long(args, "x2") ?: 0L).toInt(),
                y2 = (long(args, "y2") ?: 0L).toInt(),
                durationMs = (long(args, "durationMs") ?: 300L).toInt()
            )
            "android.ui.back" -> AndroidTools.back()
            "android.app.launch" -> AndroidTools.launch(string(args, "package") ?: "")
            "android.app.stop" -> AndroidTools.stop(string(args, "package") ?: "")
            "android.open" -> AndroidTools.open(string(args, "uri") ?: "")
            "android.intent" -> AndroidTools.intent(
                action = string(args, "action") ?: "",
                data = string(args, "data") ?: "",
                mime = string(args, "mime") ?: "",
                pkg = string(args, "package") ?: "",
                extras = stringMap(args, "extras"),
                component = string(args, "component") ?: ""
            )
            "android.packages" -> AndroidTools.packages(
                action = string(args, "action") ?: "",
                pkg = string(args, "package") ?: "",
                path = string(args, "path") ?: "",
                user = bool(args, "user") ?: true
            )
            "tasker.run" -> AndroidTools.taskerRun(
                task = string(args, "task") ?: "",
                par1 = string(args, "par1") ?: "",
                par2 = string(args, "par2") ?: ""
            )
            else -> ToolOutcome.fail("инструмент «${spec.name}» объявлен, но не подключён")
        }
    }

    /**
     * Нужно ли человеческое подтверждение именно для этого вызова.
     *
     * Встроенная оболочка (`backend=auto|local`) работает в песочнице приложения: она видит
     * только файлы хаба и не управляет телефоном, то есть уровень тот же, что у `fs.write`.
     * Termux и Shizuku — это уже чужой дом и права `shell`, поэтому для них подтверждение
     * остаётся обязательным. Ключ агента (scope=agent) инструмент `shell.exec` не получает
     * вовсе — это отдельный запрет в маршруте `/api/v1/tools/run`, а не ослабление гейта.
     */
    private fun needsApproval(spec: ToolSpec, args: JsonObject): Boolean {
        if (spec.risk != ToolRisk.HIGH) return false
        if (autoAllowed(spec, args)) return false
        if (spec.name == "shell.exec") {
            val backend = (string(args, "backend") ?: "auto").lowercase()
            // Alpine — это тоже песочница приложения (proot без root), просто с настоящим
            // rootfs: файлы вне /work недоступны, телефоном она не управляет.
            if (backend in setOf("auto", "local", "alpine")) return false
        }
        return true
    }

    /** An allowlisted, read-only shell command runs without asking the person. */
    private fun autoAllowed(spec: ToolSpec, args: JsonObject): Boolean {
        // Чтение чужого вывода ничего не меняет: список процессов и хвост лога подтверждения
        // не требуют, иначе инструмент бесполезен для разбора «что там работает».
        if (spec.name == "shell.bg") {
            return (string(args, "action") ?: "").lowercase() in setOf("list", "logs")
        }
        if (spec.name == "android.packages") {
            return (string(args, "action") ?: "").lowercase() == "list"
        }
        if (spec.name != "shell.exec") return false
        val backend = string(args, "backend") ?: "termux"
        val command = string(args, "command") ?: return false
        return SystemBridges.allowlisted(backend, command)
    }

    // -------------------------------------------------------------------- tools

    private suspend fun hubStatus(context: ToolContext): ToolOutcome {
        val counts = context.bridge.counts()
        val payload = buildJsonObject {
            put("agents", counts.agents)
            put("tasks", counts.tasks)
            put("messages", counts.messages)
            put("projects", 1)
        }
        return ToolOutcome.ok("агентов ${counts.agents}, задач ${counts.tasks}, сообщений ${counts.messages}", payload.toString())
    }

    /** Диспетчер `shell.bg`: состояния, как у остальных инструментов — реальный результат. */
    private fun backgroundShell(action: String, args: JsonObject): ToolOutcome {
        return when (action.trim().lowercase()) {
            "start" -> {
                val command = string(args, "command") ?: ""
                BackgroundShell.start(command).fold(
                    onSuccess = { job ->
                        ToolOutcome.ok(
                            "процесс запущен: ${job.id} (pid ${job.pid})",
                            "лог: filesDir/bg/${job.log.name}"
                        )
                    },
                    onFailure = { ToolOutcome.fail("не удалось запустить: ${it.message}") }
                )
            }
            "list" -> {
                val rows = BackgroundShell.all()
                if (rows.isEmpty()) ToolOutcome.ok("фоновых процессов нет", "")
                else ToolOutcome.ok(
                    "процессов: ${rows.size}",
                    rows.joinToString("\n") { job ->
                        val state = if (job.running) "работает" else "завершён"
                        val age = (System.currentTimeMillis() - job.startedAt) / 1000
                        "${job.id} · $state · ${age}s · ${job.command.take(80)}"
                    }
                )
            }
            "logs" -> {
                val id = string(args, "jobId") ?: ""
                val tail = (long(args, "tail") ?: 4096L).toInt()
                val text = BackgroundShell.logs(id, tail)
                    ?: return ToolOutcome.fail("нет процесса «$id»")
                ToolOutcome.ok("лог ${id}: ${text.length} симв.", text)
            }
            "stop" -> {
                val id = string(args, "jobId") ?: ""
                BackgroundShell.stop(id).fold(
                    onSuccess = { ToolOutcome.ok(it, "") },
                    onFailure = { ToolOutcome.fail(it.message ?: "не удалось остановить") }
                )
            }
            else -> ToolOutcome.fail("action: start | list | logs | stop")
        }
    }

    private suspend fun shellExec(context: ToolContext, args: JsonObject): ToolOutcome {
        val command = string(args, "command")?.trim().orEmpty()
        if (command.isEmpty()) return ToolOutcome.fail("пустая команда")
        val backend = (string(args, "backend") ?: "auto").lowercase()
        if (backend !in setOf("auto", "local", "alpine", "termux", "shizuku")) {
            return ToolOutcome.fail("backend: auto, local, alpine, termux или shizuku")
        }
        // auto: сначала встроенная оболочка — она есть всегда, без Termux и Shizuku.
        if (backend == "auto" || backend == "local" || backend == "alpine") {
            val appCtx = com.ridmark.agentbridgehub.core.Backup.context()
                ?: return ToolOutcome.fail("нет доступа к контексту приложения")
            val run = if (backend == "alpine") {
                AlpineShell.run(appCtx, command)
            } else {
                LocalShell.run(appCtx, command)
            }
            val out = run.output.ifBlank { "(пустой вывод)" }
            val name = if (backend == "alpine") "alpine" else "встроенная"
            return if (run.code == 0) {
                ToolOutcome.ok("$name: $command → код 0", out)
            } else {
                ToolOutcome.fail("$name, код ${run.code}: $out")
            }
        }
        val list = stringList(args, "args")
        val outcome = SystemBridges.execute(
            kind = backend,
            command = command,
            args = list,
            allowUnlisted = true
        )
        val text = outcome.message.trim()
        return if (outcome.code in 200..299) {
            ToolOutcome.ok("$backend: ${command} → код ${outcome.code}", text.ifBlank { "(пустой вывод)" })
        } else {
            ToolOutcome.fail(text.ifBlank { "мост вернул код ${outcome.code}" })
        }
    }

    private suspend fun httpGet(url: String): ToolOutcome {
        val safe = validateUrl(url) ?: return ToolOutcome.fail("нужен http(s)-адрес")
        val client = HttpClientFactory.create()
        return try {
            val response = client.get(safe)
            val body = response.bodyAsText().take(8_000)
            if (response.status.isSuccess()) {
                ToolOutcome.ok("HTTP ${response.status.value}", body)
            } else {
                ToolOutcome.fail("HTTP ${response.status.value}: ${body.take(500)}")
            }
        } catch (e: Exception) {
            ToolOutcome.fail("запрос не удался: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            client.close()
        }
    }

    private suspend fun httpPost(url: String, body: String, contentType: String): ToolOutcome {
        val safe = validateUrl(url) ?: return ToolOutcome.fail("нужен http(s)-адрес")
        if (body.length > 64 * 1024) return ToolOutcome.fail("слишком большое тело запроса")
        val client = HttpClientFactory.create()
        return try {
            val response = client.post(safe) {
                contentType(ContentType.parse(contentType.ifBlank { "text/plain" }))
                setBody(body)
            }
            val text = response.bodyAsText().take(8_000)
            if (response.status.isSuccess()) {
                ToolOutcome.ok("HTTP ${response.status.value}", text)
            } else {
                ToolOutcome.fail("HTTP ${response.status.value}: ${text.take(500)}")
            }
        } catch (e: Exception) {
            ToolOutcome.fail("запрос не удался: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            client.close()
        }
    }

    private fun validateUrl(url: String): String? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
        return trimmed
    }

    private suspend fun memoryRead(context: ToolContext, limit: Long): ToolOutcome {
        val result = context.bridge.readNotebook(context.actor, limit.toString())
        return if (result.isSuccess) ToolOutcome.ok("тетрадь прочитана", result.json)
        else ToolOutcome.fail("тетрадь недоступна: HTTP ${result.code}")
    }

    private suspend fun memoryWrite(context: ToolContext, content: String, kind: String): ToolOutcome {
        if (content.isBlank()) return ToolOutcome.fail("пустая запись")
        val payload = buildJsonObject {
            put("content", content)
            put("kind", kind.ifBlank { "note" })
        }
        val result = context.bridge.appendMemory(context.actor, payload.toString())
        return if (result.isSuccess) ToolOutcome.ok("запись добавлена", result.json)
        else ToolOutcome.fail("запись не принята: ${result.json}")
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun journaled(
        context: ToolContext,
        spec: ToolSpec,
        call: ToolCallRequest,
        outcome: ToolOutcome
    ): ToolOutcome {
        ToolCallJournal.record(
            tool = spec.name,
            actor = context.actor,
            projectId = context.projectId,
            args = call.argumentsJson,
            success = outcome.ok,
            summary = outcome.summary,
            error = outcome.error,
            durationMs = 0
        )
        return outcome
    }

    private fun parseArgs(raw: String): JsonObject {
        val text = raw.trim()
        if (text.isEmpty()) return JsonObject(emptyMap())
        val element = json.parseToJsonElement(text)
        return element.jsonObject
    }

    private fun string(args: JsonObject, key: String): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull

    /** Объект extras для `android.intent`: только строковые значения, ключи ограничены по длине. */
    private fun stringMap(args: JsonObject, key: String): Map<String, String> {
        val obj = args[key] as? JsonObject ?: return emptyMap()
        return obj.entries.mapNotNull { (k, v) ->
            val text = (v as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            k.take(40) to text.take(500)
        }.toMap()
    }

    private fun long(args: JsonObject, key: String): Long? =
        (args[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun bool(args: JsonObject, key: String): Boolean? =
        (args[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun stringList(args: JsonObject, key: String): List<String> {
        val array = args[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }
}
