package com.ridmark.agentbridgehub.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import com.ridmark.agentbridgehub.core.HubLog
import java.util.Locale

/**
 * The phone's own speech synthesis (the TTS half of the brief's voice section).
 *
 * No dependency, no permission: Android ships a synthesizer. The engine is created on first use,
 * tries Russian and falls back to the device default instead of failing, and never reports a
 * success it did not get — [speak] returns false when the engine said no.
 */
object VoiceEngine {

    @Volatile
    private var engine: TextToSpeech? = null

    @Volatile
    private var ready = false

    @Volatile
    private var languageApplied = false

    fun init(context: Context) {
        if (engine != null) return
        val app = context.applicationContext
        engine = TextToSpeech(app) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                runCatching { applyLanguage() }
            } else {
                HubLog.warn("voice", "Синтез речи недоступен: TextToSpeech вернул $status")
            }
        }
    }

    private fun applyLanguage() {
        if (languageApplied) return
        val tts = engine ?: return
        val result = tts.setLanguage(Locale("ru", "RU"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            val fallback = tts.setLanguage(Locale.getDefault())
            HubLog.info("voice", "Русский голос не установлен, использую системный: $fallback")
        }
        languageApplied = true
    }

    /** Reads [text] aloud. Returns false when no engine is ready — the UI must say so. */
    fun speak(text: String): Boolean {
        val tts = engine ?: return false
        if (!ready) return false
        runCatching { applyLanguage() }
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return tts.speak(clean.take(4000), TextToSpeech.QUEUE_FLUSH, null, "hub-speech") ==
            TextToSpeech.SUCCESS
    }

    fun stop() {
        runCatching { engine?.stop() }
    }

    fun isReady(): Boolean = ready
}
