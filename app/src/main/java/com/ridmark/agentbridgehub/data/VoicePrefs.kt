package com.ridmark.agentbridgehub.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Voice and OCR preferences (§10).
 *
 * Two knobs only, both read by the UI and by the model path:
 * - [ocrAuto]: recognise text on an uploaded image right away instead of on first read.
 * - [ttsMode]: Off / button only / speak every agent reply.
 *
 * Defaults are deliberately quiet: OCR on (it costs nothing and is on-device), TTS on
 * the button, never automatic.
 */
object VoicePrefs {
    const val TTS_OFF = "off"
    const val TTS_BUTTON = "button"
    const val TTS_AUTO = "auto"

    private const val FILE = "hub_voice"
    private const val KEY_OCR = "ocr_auto"
    private const val KEY_TTS = "tts_mode"

    @Volatile
    private var prefs: android.content.SharedPreferences? = null

    /**
     * Observed copy of the TTS mode so an open chat reacts the moment the setting changes,
     * instead of waiting for the screen to be recreated.
     */
    private val _ttsMode = MutableStateFlow(TTS_BUTTON)
    val ttsFlow: StateFlow<String> = _ttsMode

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _ttsMode.value = ttsMode()
    }

    private fun p(): android.content.SharedPreferences? = prefs

    fun ocrAuto(): Boolean = p()?.getBoolean(KEY_OCR, true) ?: true

    fun setOcrAuto(value: Boolean) {
        p()?.edit()?.putBoolean(KEY_OCR, value)?.apply()
    }

    fun ttsMode(): String = p()?.getString(KEY_TTS, TTS_BUTTON) ?: TTS_BUTTON

    fun setTtsMode(mode: String) {
        p()?.edit()?.putString(KEY_TTS, mode)?.apply()
        _ttsMode.value = mode
    }

    fun ttsModeHint(mode: String = ttsMode()): String = when (mode) {
        TTS_OFF -> "озвучка выключена"
        TTS_AUTO -> "озвучивать ответы агентов автоматически"
        else -> "озвучивать по кнопке «🔊»"
    }
}
