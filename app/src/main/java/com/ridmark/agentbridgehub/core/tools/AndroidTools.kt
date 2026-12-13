package com.ridmark.agentbridgehub.core.tools

import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.service.HubAccessibilityService

/**
 * Android-side tools (Ф2): read the screen and act on it.
 *
 * Two doors only, both already present in the app:
 *  * **Accessibility service** ([HubAccessibilityService]) for reading the window tree and for
 *    gestures/typing — this is the only honest way to touch an app without an API.
 *  * **Shizuku shell** ([SystemBridges]) for `am`/`monkey` actions that are not a gesture.
 *
 * The service is never enabled by the app itself: the person turns it on in Settings. When it is
 * off every UI tool says so, with the exact path, instead of returning a fake success.
 */
object AndroidTools {

    private const val A11Y_HINT =
        "служба доступности не включена. Включите: Настройки → Специальные возможности → " +
            "AgentBridge Hub → «Управление экраном»"

    private fun svc(): HubAccessibilityService? = HubAccessibilityService.current()

    fun dump(): ToolOutcome {
        val service = svc() ?: return ToolOutcome.fail(A11Y_HINT)
        val json = service.dump()
        return if (json.contains("\"error\"")) ToolOutcome.fail("не удалось прочитать экран: $json")
        else ToolOutcome.ok("дерево интерфейса получено", json)
    }

    fun tap(index: Int, text: String?): ToolOutcome {
        val service = svc() ?: return ToolOutcome.fail(A11Y_HINT)
        if (index < 0 && text.isNullOrBlank()) {
            return ToolOutcome.fail("нужен index из android.ui.dump или text")
        }
        val json = if (!text.isNullOrBlank() && index < 0) service.tapText(text)
        else service.tap(index)
        return fromJson(json, "нажатие выполнено")
    }

    fun type(index: Int, text: String): ToolOutcome {
        val service = svc() ?: return ToolOutcome.fail(A11Y_HINT)
        if (index < 0) return ToolOutcome.fail("нужен index редактируемого узла (0 больше не значит «первый»)")
        if (text.isEmpty()) return ToolOutcome.fail("пустой текст")
        return fromJson(service.type(index, text), "текст введён")
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): ToolOutcome {
        val service = svc() ?: return ToolOutcome.fail(A11Y_HINT)
        return fromJson(service.swipe(x1, y1, x2, y2, durationMs), "свайп выполнен")
    }

    fun back(): ToolOutcome {
        val service = svc() ?: return ToolOutcome.fail(A11Y_HINT)
        return fromJson(service.back(), "«Назад» нажато")
    }

    /** Package names are the only thing this app ever puts on a Shizuku command line. */
    private fun validPackage(name: String): Boolean =
        name.isNotBlank() && name.length <= 160 &&
            Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$").matches(name)

    fun launch(pkg: String): ToolOutcome {
        if (!validPackage(pkg)) return ToolOutcome.fail("некорректное имя пакета «$pkg»")
        val outcome = SystemBridges.execute(
            kind = SystemBridges.KIND_SHIZUKU,
            command = "monkey -p $pkg -c android.intent.category.LAUNCHER 1",
            allowUnlisted = true
        )
        return if (outcome.code in 200..299) ToolOutcome.ok("запуск $pkg: ${outcome.message}")
        else ToolOutcome.fail("не удалось запустить $pkg: ${outcome.message}")
    }

    fun stop(pkg: String): ToolOutcome {
        if (!validPackage(pkg)) return ToolOutcome.fail("некорректное имя пакета «$pkg»")
        val outcome = SystemBridges.execute(
            kind = SystemBridges.KIND_SHIZUKU,
            command = "am force-stop $pkg",
            allowUnlisted = true
        )
        return if (outcome.code in 200..299) ToolOutcome.ok("остановлено: $pkg")
        else ToolOutcome.fail("не удалось остановить $pkg: ${outcome.message}")
    }

    /**
     * Собирает явный intent (Ф2): action и data проверяются регуляркой, extras передаются строками.
     * Ничего не склеивается в `sh -c` — всё уходит отдельными `--es`/`-d` аргументами.
     */
    fun intent(
        action: String,
        data: String = "",
        mime: String = "",
        pkg: String = "",
        extras: Map<String, String> = emptyMap(),
        component: String = ""
    ): ToolOutcome {
        val act = action.trim()
        if (!Regex("^[A-Za-z][A-Za-z0-9_.]*(\\.[A-Za-z0-9_]+)+$").matches(act) || act.length > 120) {
            return ToolOutcome.fail("некорректный action «$action»")
        }
        if (data.isNotBlank() && !Regex("^[A-Za-z][A-Za-z0-9+.-]*:[^\\s\"'`$\\\\]*$").matches(data.trim())) {
            return ToolOutcome.fail("некорректные data «$data»")
        }
        if (mime.isNotBlank() && !Regex("^[A-Za-z0-9.+*_-]+/[A-Za-z0-9.+*_-]+$").matches(mime.trim())) {
            return ToolOutcome.fail("некорректный mime «$mime»")
        }
        if (pkg.isNotBlank() && !validPackage(pkg)) return ToolOutcome.fail("некорректный пакет «$pkg»")
        if (component.isNotBlank() && !validPackage(component.substringBefore('/'))) {
            return ToolOutcome.fail("некорректный компонент «$component»")
        }
        val parts = StringBuilder("am start -a ").append(act)
        if (component.isNotBlank()) parts.append(" -n ").append(component.trim())
        if (data.isNotBlank()) parts.append(" -d ").append(quote(data.trim()))
        if (mime.isNotBlank()) parts.append(" -t ").append(quote(mime.trim()))
        if (pkg.isNotBlank()) parts.append(" -p ").append(pkg)
        for ((key, value) in extras.entries.take(10)) {
            if (!Regex("^[A-Za-z][A-Za-z0-9_.]{0,40}$").matches(key)) {
                return ToolOutcome.fail("некорректное имя extra «$key»")
            }
            parts.append(" --es ").append(quote(key)).append(' ').append(quote(value.take(500)))
        }
        val outcome = SystemBridges.execute(
            kind = SystemBridges.KIND_SHIZUKU,
            command = parts.toString(),
            allowUnlisted = true
        )
        val body = outcome.message
        // `am start` может отдать ненулевой код уже после запуска (долгий холодный старт браузера,
        // предупреждение «delivered to top-most instance»). Считать это отказом — врать человеку:
        // он видит открывшийся экран и «ошибку» рядом. Итог решает строка вывода `am`.
        val started = Regex("(?m)^\\s*(Starting:|Warning: Activity not started)").containsMatchIn(body)
        return when {
            outcome.code in 200..299 -> ToolOutcome.ok("intent отправлен: $act")
            started -> ToolOutcome.ok("intent отправлен: $act")
            else -> ToolOutcome.fail("intent не принят: $body")
        }
    }

    /** Кавычки для одного аргумента `sh`: одинарные, внутренние одинарные экранируются. */
    private fun quote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

    /**
     * Пакеты через Shizuku (Ф2): установка APK из рабочей папки хаба, удаление, список.
     * Путь к файлу обязан лежать в рабочей папке — иначе модель могла бы поставить что угодно.
     */
    fun packages(action: String, pkg: String = "", path: String = "", user: Boolean = true): ToolOutcome {
        val what = action.trim().lowercase()
        val outcome = when (what) {
            "list" -> SystemBridges.execute(
                kind = SystemBridges.KIND_SHIZUKU,
                command = if (user) "pm list packages -3 --user 0" else "pm list packages --user 0",
                allowUnlisted = true
            )
            "uninstall" -> {
                if (!validPackage(pkg)) return ToolOutcome.fail("некорректный пакет «$pkg»")
                SystemBridges.execute(
                    kind = SystemBridges.KIND_SHIZUKU,
                    command = "pm uninstall --user 0 $pkg",
                    allowUnlisted = true
                )
            }
            "install" -> {
                val file = com.ridmark.agentbridgehub.core.tools.Workspace.resolve(path)
                    ?: return ToolOutcome.fail("файл «$path» не найден в рабочей папке")
                if (!file.name.endsWith(".apk")) return ToolOutcome.fail("установка только .apk")
                val staged = stageForInstall(file)
                    ?: return ToolOutcome.fail("не удалось подготовить APK к установке")
                SystemBridges.execute(
                    kind = SystemBridges.KIND_SHIZUKU,
                    command = "pm install -r $staged",
                    allowUnlisted = true
                )
            }
            else -> return ToolOutcome.fail("action: install | uninstall | list")
        }
        // Вывод `pm` бывает непустым даже при ненулевом коде (предупреждение о втором профиле),
        // поэтому для списка решает наличие строк `package:`, а не только код возврата.
        val packages = outcome.message.lineSequence()
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotBlank() }
            .toList()
        return when {
            what == "list" && packages.isNotEmpty() ->
                ToolOutcome.ok("приложений: ${packages.size}", packages.take(300).joinToString("\n"))
            what == "list" && outcome.code in 200..299 ->
                ToolOutcome.ok("приложений: 0", "список пуст")
            outcome.code in 200..299 ->
                ToolOutcome.ok("пакеты: $what", outcome.message.take(2000).ifBlank { "готово" })
            else -> ToolOutcome.fail(
                "пакеты: $what — " + outcome.message.lineSequence()
                    .filter { it.isNotBlank() && !it.startsWith("package:") }
                    .take(5).joinToString(" ")
                    .take(500)
            )
        }
    }

    /** APK из приватной папки приложения копируется в /data/local/tmp — `pm` читает только там. */
    private fun stageForInstall(file: java.io.File): String? = runCatching {
        val target = "/data/local/tmp/hub-install.apk"
        val bytes = file.readBytes()
        if (bytes.size > 200 * 1024 * 1024) return null
        val ctx = com.ridmark.agentbridgehub.bridges.SystemBridges.context() ?: return null
        val staged = java.io.File(ctx.cacheDir, "hub-install.apk")
        staged.writeBytes(bytes)
        val copy = SystemBridges.execute(
            kind = SystemBridges.KIND_SHIZUKU,
            command = "cat ${staged.absolutePath} > $target && chmod 644 $target",
            allowUnlisted = true
        )
        if (copy.code in 200..299) target else null
    }.getOrNull()

    /** Запуск задачи Tasker (Ф2): надёжный провод через broadcast, без UI-автоматизации. */
    fun taskerRun(task: String, par1: String = "", par2: String = ""): ToolOutcome {
        val outcome = SystemBridges.runTasker(task, par1, par2)
        return if (outcome.code in 200..299) ToolOutcome.ok("Tasker: ${outcome.message}")
        else ToolOutcome.fail("Tasker: ${outcome.message}")
    }

    fun open(uri: String): ToolOutcome {
        val safe = uri.trim()
        // A URI is passed through `sh -c`, so quotes, spaces and `$` are refused outright:
        // nothing from a model may ever reach a shell unquoted.
        if (!Regex("^[A-Za-z][A-Za-z0-9+.-]*:[^\\s\"'`$\\\\]*$").matches(safe) || safe.length > 400) {
            return ToolOutcome.fail("некорректный URI «$uri»")
        }
        val outcome = SystemBridges.execute(
            kind = SystemBridges.KIND_SHIZUKU,
            command = "am start -a android.intent.action.VIEW -d $safe",
            allowUnlisted = true
        )
        return if (outcome.code in 200..299) ToolOutcome.ok("открыто: $safe")
        else ToolOutcome.fail("не удалось открыть: ${outcome.message}")
    }

    private fun fromJson(json: String, success: String): ToolOutcome =
        if (json.contains("\"ok\":false")) ToolOutcome.fail(json) else ToolOutcome.ok(success, json)
}
