package com.ridmark.agentbridgehub.bridges

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.core.HubLog

/**
 * The three system bridges of the original brief: Termux, Tasker and Shizuku.
 *
 * This object is deliberately honest about what it can and cannot do:
 *
 *  - **Termux** — real dispatch through `com.termux.RUN_COMMAND` with a fixed allowlist of
 *    commands, and a real receipt: the `PendingIntent` answer is turned into stdout / stderr /
 *    exit code by [TermuxResultReceiver], so the hub reports what actually happened.
 *  - **Tasker** — real broadcast (`net.dinglisch.android.tasker.ACTION_TASK`) with `task_name`,
 *    `par1`, `par2`. Tasker gives no receipt, so the answer is "отправлено", never "выполнено".
 *  - **Shizuku** — a privileged shell through [ShizukuApi]: the user grants the Shizuku permission
 *    once and `POST /bridges/execute` runs an allowlisted command as the `shell` user.
 *
 * Everything is additionally gated by the user's «Мосты» switch ([enabled]) and per-bridge
 * switches, so an agent cannot use the phone as a remote shell unless the operator allowed it.
 */
object SystemBridges {

    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"
    const val TERMUX_RUN_ACTION = "com.termux.RUN_COMMAND"
    const val TERMUX_RUN_SERVICE = "com.termux.app.RunCommandService"
    const val TASKER_PACKAGE = "net.dinglisch.android.taskerm"
    const val TASKER_PERMISSION = "net.dinglisch.android.tasker.PERMISSION_RUN_TASKS"
    const val TASKER_ACTION = "net.dinglisch.android.tasker.ACTION_TASK"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** Old Shizuku Manager builds used this package id; keep detecting both. */
    const val SHIZUKU_LEGACY_PACKAGE = "moe.shizuku.manager"

    /** Commands the Shizuku (shell-user) bridge accepts. Same spirit as the Termux allowlist. */
    val SHIZUKU_ALLOWLIST = setOf(
        "id", "whoami", "uname", "getprop", "settings", "pm", "am", "cmd", "dumpsys",
        "wm", "svc", "input", "content", "appops", "ps", "ls", "cat", "df", "uptime",
        "screencap", "ime", "monkey"
    )

    /** The only commands an agent may ask Termux to run. */
    val TERMUX_ALLOWLIST = setOf(
        "echo", "date", "uname", "whoami", "id", "pwd", "uptime", "free", "df", "ps",
        "ls", "cat", "termux-info", "getprop", "dumpsys", "uptime"
    )

    private const val PREFS = "hub_bridges"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TERMUX = "allow_termux"
    private const val KEY_TASKER = "allow_tasker"
    private const val KEY_SHIZUKU = "allow_shizuku"

    @Volatile
    private var appContext: Context? = null

    /** Called once from [AgentBridgeHubApplication.onCreate]. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Контекст приложения для тех, кто копирует файлы к установке (Ф2: android.packages). */
    fun context(): Context? =
        appContext ?: AgentBridgeHubApplication.getInstance()?.applicationContext

    private fun prefs(): android.content.SharedPreferences? =
        context()?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(): Boolean = prefs()?.getBoolean(KEY_ENABLED, false) ?: false

    fun setEnabled(value: Boolean) {
        prefs()?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
        HubLog.info("bridges", if (value) "мосты включены" else "мосты выключены")
    }

    /** Per-bridge switches: the global switch must also be on. */
    fun termuxAllowed(): Boolean = enabled() && (prefs()?.getBoolean(KEY_TERMUX, true) ?: true)
    fun taskerAllowed(): Boolean = enabled() && (prefs()?.getBoolean(KEY_TASKER, true) ?: true)
    fun shizukuAllowed(): Boolean = enabled() && (prefs()?.getBoolean(KEY_SHIZUKU, false) ?: false)

    fun setBridgeAllowed(kind: String, value: Boolean) {
        when (kind) {
            KIND_TERMUX -> prefs()?.edit()?.putBoolean(KEY_TERMUX, value)?.apply()
            KIND_TASKER -> prefs()?.edit()?.putBoolean(KEY_TASKER, value)?.apply()
            KIND_SHIZUKU -> prefs()?.edit()?.putBoolean(KEY_SHIZUKU, value)?.apply()
        }
    }

    const val KIND_TERMUX = "termux"
    const val KIND_TASKER = "tasker"
    const val KIND_SHIZUKU = "shizuku"

    /** What the phone reports right now; every field is a real check, never a guess. */
    data class Status(
        val enabled: Boolean,
        val termuxInstalled: Boolean,
        val termuxPermission: Boolean,
        val termuxAllowed: Boolean,
        val taskerInstalled: Boolean,
        val taskerPermission: Boolean,
        val taskerAllowed: Boolean,
        val shizukuInstalled: Boolean,
        val shizukuRunning: Boolean,
        val shizukuPermission: Boolean,
        val shizukuAllowed: Boolean,
        val allowlist: List<String>
    )

    /** Outcome of one dispatch: an HTTP-like code and a human sentence. */
    data class Outcome(val code: Int, val message: String)

    fun installed(pkg: String): Boolean {
        val ctx = context() ?: return false
        return runCatching {
            ctx.packageManager.getPackageInfo(pkg, 0)
            true
        }.getOrDefault(false)
    }

    private fun permissionGranted(permission: String): Boolean {
        val ctx = context() ?: return false
        return runCatching {
            ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    /**
     * Is the Shizuku binder alive?
     *
     * Checked through `android.os.ServiceManager` by reflection: the API is a hidden one, so any
     * failure (a ROM that blocks reflection) is answered with `false` — "не проверено" is never
     * dressed up as "не работает" because [Status.shizukuInstalled] is reported separately.
     */
    fun shizukuRunning(): Boolean = runCatching {
        val manager = Class.forName("android.os.ServiceManager")
        val getService = manager.getMethod("getService", String::class.java)
        getService.invoke(null, "shizuku") != null
    }.getOrDefault(false)

    fun status(): Status {
        val allowlist = TERMUX_ALLOWLIST.sorted()
        return Status(
            enabled = enabled(),
            termuxInstalled = installed(TERMUX_PACKAGE),
            termuxPermission = permissionGranted(TERMUX_PERMISSION),
            termuxAllowed = termuxAllowed(),
            taskerInstalled = installed(TASKER_PACKAGE),
            taskerPermission = permissionGranted(TASKER_PERMISSION),
            taskerAllowed = taskerAllowed(),
            shizukuInstalled = installed(SHIZUKU_PACKAGE) || installed(SHIZUKU_LEGACY_PACKAGE),
            shizukuRunning = ShizukuApi.binderAlive(),
            shizukuPermission = ShizukuApi.permissionGranted(),
            shizukuAllowed = shizukuAllowed(),
            allowlist = allowlist
        )
    }

    /**
     * Runs one allowlisted command through Termux.
     *
     * @param workdir defaults to Termux's home; anything else is passed through unchanged, because
     *        Termux itself resolves it inside its own sandbox.
     */
    fun runTermux(
        command: String,
        args: List<String> = emptyList(),
        workdir: String? = null,
        background: Boolean = true,
        allowUnlisted: Boolean = false
    ): Outcome {
        val ctx = context() ?: return Outcome(503, "приложению недоступен контекст Android")
        if (!termuxAllowed()) {
            return Outcome(403, "мосты выключены или Termux запрещён в настройках приложения")
        }
        val cmd = command.trim()
        if (cmd.isEmpty()) return Outcome(400, "пустая команда")
        if (!allowUnlisted && cmd !in TERMUX_ALLOWLIST) {
            return Outcome(403, "команда «$cmd» не входит в белый список моста")
        }
        if (!installed(TERMUX_PACKAGE)) return Outcome(501, "Termux не установлен на этом устройстве")
        if (!permissionGranted(TERMUX_PERMISSION)) {
            return Outcome(
                403,
                "нет разрешения com.termux.permission.RUN_COMMAND — выдайте его Termux " +
                    "(Termux → настройки → allow-external-apps) и в системных разрешениях"
            )
        }
        val pending = android.app.PendingIntent.getBroadcast(
            ctx,
            TERMUX_REQUEST_CODE,
            Intent(ctx, TermuxResultReceiver::class.java).apply {
                action = TermuxResultReceiver.ACTION
                setPackage(ctx.packageName)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )
        val intent = Intent().apply {
            setClassName(TERMUX_PACKAGE, TERMUX_RUN_SERVICE)
            action = TERMUX_RUN_ACTION
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/$cmd")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
            if (workdir != null) putExtra("com.termux.RUN_COMMAND_WORKDIR", workdir)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pending)
        }
        return try {
            val slot = java.util.concurrent.ArrayBlockingQueue<Outcome>(1)
            termuxSlot.set(slot)
            // Termux's RunCommandService is a foreground service on every supported Android.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
            HubLog.info("bridges", "Termux: отправлена команда $cmd (${args.size} арг.)")
            // Termux answers through the pending intent; wait for the real receipt instead of
            // pretending the command ran. A silent Termux (external apps off) is reported as such.
            val receipt = runCatching {
                slot.poll(TERMUX_RECEIPT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.getOrNull()
            termuxSlot.compareAndSet(slot, null)
            if (receipt == null) {
                Outcome(
                    202,
                    "команда «$cmd» отправлена в Termux, но результат не пришёл за " +
                        "${TERMUX_RECEIPT_TIMEOUT_MS / 1000} с. Проверьте в Termux: " +
                        "allow-external-apps=true и разрешение RUN_COMMAND у приложения"
                )
            } else receipt
        } catch (e: Exception) {
            termuxSlot.set(null)
            HubLog.warn("bridges", "Termux отказал: ${e.message ?: e.javaClass.simpleName}")
            Outcome(503, "Termux не принял команду: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private const val TERMUX_REQUEST_CODE = 0x7E3
    private const val TERMUX_RECEIPT_TIMEOUT_MS = 12_000L

    @Volatile
    private var termuxSlot: java.util.concurrent.atomic.AtomicReference<java.util.concurrent.ArrayBlockingQueue<Outcome>?> =
        java.util.concurrent.atomic.AtomicReference(null)

    /** Called by [TermuxResultReceiver] when Termux answers a `RUN_COMMAND`. */
    fun deliverTermuxResult(outcome: Outcome) {
        termuxSlot.get()?.offer(outcome)
    }


    /** Fires one Tasker task with two parameters. Tasker sends no receipt. */
    fun runTasker(task: String, par1: String = "", par2: String = ""): Outcome {
        val ctx = context() ?: return Outcome(503, "приложению недоступен контекст Android")
        if (!taskerAllowed()) {
            return Outcome(403, "мосты выключены или Tasker запрещён в настройках приложения")
        }
        val name = task.trim()
        if (name.isEmpty()) return Outcome(400, "пустое имя задачи Tasker")
        if (!installed(TASKER_PACKAGE)) return Outcome(501, "Tasker не установлен на этом устройстве")
        if (!permissionGranted(TASKER_PERMISSION)) {
            return Outcome(
                403,
                "нет разрешения net.dinglisch.android.tasker.PERMISSION_RUN_TASKS — " +
                    "нажмите «Разрешить Tasker» на экране «Мосты с системой»"
            )
        }
        val intent = Intent(TASKER_ACTION).apply {
            setPackage(TASKER_PACKAGE)
            putExtra("task_name", name)
            putExtra("par1", par1)
            putExtra("par2", par2)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        return runCatching {
            ctx.sendBroadcast(intent)
            HubLog.info("bridges", "Tasker: отправлена задача $name")
            Outcome(
                202,
                "задача «$name» отправлена в Tasker. Tasker не подтверждает запуск, а внешний вызов " +
                    "видит только задачи корневого проекта: задача из отдельного проекта запущена не будет."
            )
        }.getOrElse { e ->
            Outcome(503, "Tasker не принял задачу: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Runs one allowlisted command through Shizuku's privileged shell (uid `shell`).
     *
     * Returns the real stdout/stderr/exit code. Blocking: call from a worker thread.
     */
    fun runShizuku(command: String, allowUnlisted: Boolean = false): Outcome {
        val cmd = command.trim()
        if (cmd.isEmpty()) return Outcome(400, "пустая команда")
        if (!enabled() || !shizukuAllowed()) {
            return Outcome(403, "мосты выключены или Shizuku запрещён в настройках приложения")
        }
        if (!installed(SHIZUKU_PACKAGE) && !installed(SHIZUKU_LEGACY_PACKAGE)) {
            return Outcome(501, "Shizuku не установлен на этом устройстве")
        }
        if (!ShizukuApi.binderAlive()) {
            return Outcome(503, "Shizuku установлен, но его служба не запущена — откройте Shizuku и включите службу")
        }
        if (!ShizukuApi.permissionGranted()) {
            return Outcome(
                403,
                "нет разрешения Shizuku — нажмите «Разрешить Shizuku» на экране «Мосты с системой»"
            )
        }
        val first = cmd.split(' ').firstOrNull().orEmpty()
        if (!allowUnlisted && first !in SHIZUKU_ALLOWLIST) {
            return Outcome(
                403,
                "команда «$first» не входит в белый список моста: разрешены " +
                    SHIZUKU_ALLOWLIST.sorted().joinToString(", ")
            )
        }
        return runCatching {
            val result = ShizukuApi.exec(cmd)
            val body = buildString {
                if (result.stdout.isNotBlank()) append(result.stdout.trim())
                if (result.stderr.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append("stderr: ").append(result.stderr.trim())
                }
                if (isNotEmpty()) append('\n')
                append("exit=").append(result.exitCode)
            }
            HubLog.info("bridges", "Shizuku: $cmd → exit=${result.exitCode}")
            Outcome(if (result.exitCode == 0) 200 else 500, body)
        }.getOrElse { e ->
            HubLog.warn("bridges", "Shizuku отказал: ${e.message ?: e.javaClass.simpleName}")
            Outcome(503, "Shizuku не выполнил команду: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Dispatches by bridge name — the shape `POST /bridges/execute` uses. */
    /**
     * True when [command] is on the automatic allowlist of [kind] and may run without a human.
     *
     * The tool layer uses this to decide whether a `shell.exec` call needs approval: an allowlisted
     * read-only command is a [com.ridmark.agentbridgehub.core.tools.ToolRisk.MEDIUM] call, anything
     * else is high risk and waits for the person.
     */
    fun allowlisted(kind: String, command: String): Boolean = when (kind.lowercase()) {
        KIND_TERMUX -> command in TERMUX_ALLOWLIST
        KIND_SHIZUKU -> command in SHIZUKU_ALLOWLIST
        else -> false
    }

    /**
     * @param allowUnlisted execute a command that is **not** on the allowlist. Every caller must
     *        have obtained explicit human approval for this exact command first — the HTTP route
     *        never sets it, only the approved-tool path does.
     */
    fun execute(
        kind: String,
        command: String,
        args: List<String> = emptyList(),
        task: String = "",
        par1: String = "",
        par2: String = "",
        allowUnlisted: Boolean = false
    ): Outcome = when (kind.lowercase()) {
        KIND_TERMUX -> runTermux(command, args, allowUnlisted = allowUnlisted)
        KIND_TASKER -> runTasker(task.ifBlank { command }, par1, par2)
        KIND_SHIZUKU -> runShizuku(command, allowUnlisted)
        else -> Outcome(400, "неизвестный мост «$kind»: ожидается termux, tasker или shizuku")
    }
}
