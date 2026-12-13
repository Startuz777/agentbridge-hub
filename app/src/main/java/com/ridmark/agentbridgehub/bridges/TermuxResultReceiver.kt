package com.ridmark.agentbridgehub.bridges

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.ridmark.agentbridgehub.core.HubLog

/**
 * Receives the result of a `RUN_COMMAND` from Termux.
 *
 * Termux answers through the `PendingIntent` passed in
 * `com.termux.RUN_COMMAND_PENDING_INTENT`: the intent carries a `result` bundle with `stdout`,
 * `stderr`, `exitCode`, `err` and `errmsg` (see Termux's `TermuxConstants`). That is the only way
 * to know whether a command actually ran, so the bridge waits for it instead of saying
 * «отправлено» and hoping.
 */
class TermuxResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val bundle: Bundle? = intent.getBundleExtra(EXTRA_RESULT)
        val stdout = bundle?.getString(KEY_STDOUT).orEmpty()
        val stderr = bundle?.getString(KEY_STDERR).orEmpty()
        val exitCode = bundle?.getInt(KEY_EXIT_CODE, -1) ?: -1
        val err = bundle?.getInt(KEY_ERR, -1) ?: -1
        val errmsg = bundle?.getString(KEY_ERRMSG).orEmpty()
        // Termux при успехе кладёт err = -1 (живая проверка: `whoami` → «exit=0 err=-1»).
        // Ноль и минус один — это «ошибки нет»; любое другое значение — настоящий отказ терминала.
        val errOk = err == -1 || err == 0
        HubLog.info(
            "bridges",
            "Termux вернул результат: exit=$exitCode err=$err" +
                if (errmsg.isNotBlank()) " ($errmsg)" else ""
        )
        SystemBridges.deliverTermuxResult(
            SystemBridges.Outcome(
                code = if (exitCode == 0 && errOk) 200 else 500,
                message = formatMessage(stdout, stderr, exitCode, errmsg)
            )
        )
    }

    private fun formatMessage(stdout: String, stderr: String, exitCode: Int, errmsg: String): String {
        val body = buildString {
            if (stdout.isNotBlank()) append(stdout.trim())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append("stderr: ").append(stderr.trim())
            }
            if (isNotEmpty()) append("\n")
            append("exit=").append(exitCode)
            if (errmsg.isNotBlank()) append(" · ").append(errmsg)
        }
        return body
    }

    companion object {
        const val ACTION = "com.ridmark.agentbridgehub.TERMUX_RESULT"
        private const val EXTRA_RESULT = "result"
        private const val KEY_STDOUT = "stdout"
        private const val KEY_STDERR = "stderr"
        private const val KEY_EXIT_CODE = "exitCode"
        private const val KEY_ERR = "err"
        private const val KEY_ERRMSG = "errmsg"
    }
}
