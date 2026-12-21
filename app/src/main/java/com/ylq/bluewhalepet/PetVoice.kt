package com.ylq.bluewhalepet

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Small wrapper around Android TTS. Silently no-ops when TTS is unavailable. */
class PetVoice(context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    init {
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts
                    if (engine != null) {
                        val result = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                        if (result != TextToSpeech.LANG_MISSING_DATA &&
                            result != TextToSpeech.LANG_NOT_SUPPORTED
                        ) {
                            engine.setPitch(1.25f)
                            engine.setSpeechRate(1.05f)
                            ready = true
                            pending?.let { speak(it) }
                            pending = null
                        }
                    }
                }
            }
        }
    }

    fun speak(text: String) {
        val clean = text.replace(Regex("[♥★☆♪～…]"), "").trim()
        if (clean.isEmpty()) return
        val engine = tts ?: return
        if (!ready) {
            pending = clean
            return
        }
        runCatching {
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "xiaofeiyu")
        }
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }
}
