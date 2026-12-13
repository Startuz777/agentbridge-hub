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
 *    commands. Termux empties the command, so the hub never becomes a general shell: only names
 *    from [TERMUX_ALLOWLIST] are accepted and the user must grant `RUN_COMMAND` in Termux.
 *  - **Tasker** — real broadcast (`net.dinglisch.android.tasker.ACTION_TASK`) with `task_name`,
 *    `par1`, `par2`. Tasker gives no receipt, so the answer is "отправлено", never "выполнено".
 *  - **Shizuku** — detection only. Running privileged commands needs the Shizuku `rikka.shizuku`
 *    library, which is not in this build; [runShizuku] says so instead of pretending.
 *
 * Everything is additionally gated by the user's «Мосты» switch ([enabled]) and per-bridge
 * switches, so an agent cannot use the phone as a remote shell unless the operator allowed it.
 */
object SystemBridges {

    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"
    const val TERMUX_RUN_ACTION = "com.termux.RUN_COMMAND"
    const val TERMUX_RUN_SERVICE = "com.termux.app.RunCommandService"
    const val TASKER_PACKAGE = "net.dinglisch.android.tasker"
    const val TASKER_ACTION = "net.dinglisch.android.tasker.ACTION_TASK"
    const val SHIZUKU_PACKAGE = "moe.shizuku.manager"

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

    private fun context(): Context? =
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
        val taskerAllowed: Boolean,
        val shizukuInstalled: Boolean,
        val shizukuRunning: Boolean,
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
            taskerAllowed = taskerAllowed(),
            shizukuInstalled = installed(SHIZUKU_PACKAGE),
            shizukuRunning = shizukuRunning(),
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
        background: Boolean = true
    ): Outcome {
        val ctx = context() ?: return Outcome(503, "приложению недоступен контекст Android")
        if (!termuxAllowed()) {
            return Outcome(403, "мосты выключены или Termux запрещён в настройках приложения")
        }
        val cmd = command.trim()
        if (cmd.isEmpty()) return Outcome(400, "пустая команда")
        if (cmd !in TERMUX_ALLOWLIST) {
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
        val intent = Intent().apply {
            setClassName(TERMUX_PACKAGE, TERMUX_RUN_SERVICE)
            action = TERMUX_RUN_ACTION
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/$cmd")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
            if (workdir != null) putExtra("com.termux.RUN_COMMAND_WORKDIR", workdir)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        }
        return try {
            // Termux's RunCommandService is a foreground service on every supported Android.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
            HubLog.info("bridges", "Termux: отправлена команда $cmd (${args.size} арг.)")
            // Termux gives no receipt: the hub only knows the intent was accepted.
            Outcome(202, "команда «$cmd» отправлена в Termux (результат придёт в Termux, мост его не получает)")
        } catch (e: Exception) {
            HubLog.warn("bridges", "Termux отказал: ${e.message ?: e.javaClass.simpleName}")
            Outcome(503, "Termux не принял команду: ${e.message ?: e.javaClass.simpleName}")
        }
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
            Outcome(202, "задача «$name» отправлена в Tasker (подтверждения Tasker не даёт)")
        }.getOrElse { e ->
            Outcome(503, "Tasker не принял задачу: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Shizuku execution is not wired in this build: it needs the `rikka.shizuku` library (API V23)
     * to ask the Shizuku service for a privileged shell. Detection works, execution says so.
     */
    fun runShizuku(command: String): Outcome {
        val cmd = command.trim()
        if (cmd.isEmpty()) return Outcome(400, "пустая команда")
        if (!enabled() || !shizukuAllowed()) {
            return Outcome(403, "мосты выключены или Shizuku запрещён в настройках приложения")
        }
        if (!installed(SHIZUKU_PACKAGE)) return Outcome(501, "Shizuku не установлен на этом устройстве")
        if (!shizukuRunning()) return Outcome(503, "Shizuku установлен, но его служба не запущена")
        return Outcome(
            501,
            "выполнение команд через Shizuku не подключено: в этой сборке нет библиотеки " +
                "rikka.shizuku (API V23). Определение состояния Shizuku работает; привилегированных " +
                "действий приложение не выполняет."
        )
    }

    /** Dispatches by bridge name — the shape `POST /bridges/execute` uses. */
    fun execute(
        kind: String,
        command: String,
        args: List<String> = emptyList(),
        task: String = "",
        par1: String = "",
        par2: String = ""
    ): Outcome = when (kind.lowercase()) {
        KIND_TERMUX -> runTermux(command, args)
        KIND_TASKER -> runTasker(task.ifBlank { command }, par1, par2)
        KIND_SHIZUKU -> runShizuku(command)
        else -> Outcome(400, "неизвестный мост «$kind»: ожидается termux, tasker или shizuku")
    }
}
