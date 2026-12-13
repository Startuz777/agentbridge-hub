package com.ridmark.agentbridgehub.data

import android.content.Context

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

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    private fun p(): android.content.SharedPreferences? = prefs

    fun ocrAuto(): Boolean = p()?.getBoolean(KEY_OCR, true) ?: true

    fun setOcrAuto(value: Boolean) {
        p()?.edit()?.putBoolean(KEY_OCR, value)?.apply()
    }

    fun ttsMode(): String = p()?.getString(KEY_TTS, TTS_BUTTON) ?: TTS_BUTTON

    fun setTtsMode(mode: String) {
        p()?.edit()?.putString(KEY_TTS, mode)?.apply()
    }

    fun ttsModeHint(mode: String = ttsMode()): String = when (mode) {
        TTS_OFF -> "озвучка выключена"
        TTS_AUTO -> "озвучивать ответы агентов автоматически"
        else -> "озвучивать по кнопке «🔊»"
    }
}
