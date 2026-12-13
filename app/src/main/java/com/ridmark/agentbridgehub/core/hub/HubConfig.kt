package com.ridmark.agentbridgehub.core.hub

import com.ridmark.agentbridgehub.core.tools.ToolRisk
import com.ridmark.agentbridgehub.core.tools.ToolOutcome
import com.ridmark.agentbridgehub.data.NetworkPrefs
import com.ridmark.agentbridgehub.data.ThemePrefs
import com.ridmark.agentbridgehub.data.ToolsPrefs
import com.ridmark.agentbridgehub.data.TurnPrefs
import com.ridmark.agentbridgehub.data.VoicePrefs

/**
 * Настройки хаба как объект инструмента (Ф3).
 *
 * Белый список, а не свободный доступ к SharedPreferences: агент не должен уметь включать
 * себе права или менять порт молча. `network.lan_enabled` — HIGH, его подтверждает человек;
 * остальное меняется сразу и попадает в журнал вызовов.
 */
object HubConfig {

    /** One allowed setting: how to read it, how to write it, and how dangerous that is. */
    data class Key(
        val id: String,
        val title: String,
        val risk: ToolRisk,
        val read: () -> String,
        val write: (String) -> Boolean
    )

    val keys: List<Key> = listOf(
        Key("network.lan_enabled", "Хаб доступен из локальной сети", ToolRisk.HIGH,
            { NetworkPrefs.lanEnabled().toString() },
            { value -> bool(value)?.let { flag -> NetworkPrefs.setLanEnabled(flag); true } ?: false }),
        Key("tools.enabled", "Агент может вызывать инструменты", ToolRisk.MEDIUM,
            { ToolsPrefs.enabled().toString() },
            { value -> bool(value)?.let { flag -> ToolsPrefs.setEnabled(flag); true } ?: false }),
        Key("voice.ocr_auto", "Автоматически распознавать текст из ответов", ToolRisk.LOW,
            { VoicePrefs.ocrAuto().toString() },
            { value -> bool(value)?.let { flag -> VoicePrefs.setOcrAuto(flag); true } ?: false }),
        Key("voice.tts_mode", "Озвучка ответов: off / button / auto", ToolRisk.LOW,
            { VoicePrefs.ttsMode() },
            { value ->
                val mode = value.trim().lowercase()
                if (mode in setOf("off", "button", "auto")) {
                    VoicePrefs.setTtsMode(mode)
                    true
                } else {
                    false
                }
            }),
        Key("turn.room_wait_minutes", "Сколько минут комната ждёт внешнего участника (0 — не ждать)",
            ToolRisk.LOW,
            { TurnPrefs.roomWaitMinutes().toString() },
            { value ->
                val minutes = value.trim().toIntOrNull()
                when {
                    minutes == null || minutes !in 0..60 -> false
                    else -> {
                        TurnPrefs.setRoomWaitMinutes(minutes)
                        true
                    }
                }
            }),
        Key("theme.mode", "Тема: system / dark / light", ToolRisk.LOW,
            { ThemePrefs.mode.value.name.lowercase() },
            { value ->
                val mode = runCatching { ThemePrefs.Mode.valueOf(value.trim().uppercase()) }.getOrNull()
                if (mode == null) false else { ThemePrefs.set(mode); true }
            })
    )

    /** `[id] = value` for every readable setting, used by `GET /api/v1/config`. */
    suspend fun snapshot(): List<Pair<String, String>> = keys.map { key ->
        key.id to runCatching { key.read() }.getOrDefault("<ошибка чтения>")
    }

    fun describe(): String = keys.joinToString("\n") { "• ${it.id} (${it.risk}) — ${it.title}" }

    fun get(id: String): ToolOutcome {
        val key = keys.firstOrNull { it.id == id.trim() }
            ?: return ToolOutcome.fail("неизвестный ключ: $id\n${describe()}")
        val value = runCatching { key.read() }.getOrDefault("<ошибка чтения>")
        return ToolOutcome.ok("${key.id} = $value", "$value")
    }

    fun set(id: String, value: String): ToolOutcome {
        val key = keys.firstOrNull { it.id == id.trim() }
            ?: return ToolOutcome.fail("неизвестный ключ: $id\n${describe()}")
        val before = runCatching { key.read() }.getOrDefault("?")
        val applied = runCatching { key.write(value) }.getOrDefault(false)
        return if (!applied) {
            ToolOutcome.fail("значение не принято: $id = $value")
        } else {
            val after = runCatching { key.read() }.getOrDefault("?")
            ToolOutcome.ok("${key.id}: $before → $after", "ok: $before → $after")
        }
    }

    private fun bool(value: String): Boolean? = when (value.trim().lowercase()) {
        "1", "true", "on", "да", "вкл" -> true
        "0", "false", "off", "нет", "выкл" -> false
        else -> null
    }
}
