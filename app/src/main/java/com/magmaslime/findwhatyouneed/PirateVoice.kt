package com.magmaslime.findwhatyouneed

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Says things out loud in a low, slow "pirate" voice using the phone's own
 * text-to-speech (works offline once an English voice is installed).
 */
class PirateVoice(context: Context, private val onUnavailable: () -> Unit) : TextToSpeech.OnInitListener {

    private var ready = false
    private var initDone = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext, this)

    var enabled = true

    /** Drunk level 0..1: deeper and slower when drunk. */
    var drunk = 0f

    override fun onInit(status: Int) {
        if (initDone) return
        initDone = true
        if (status == TextToSpeech.SUCCESS) {
            for (locale in listOf(Locale.UK, Locale.US, Locale.ENGLISH)) {
                val result = try {
                    tts.setLanguage(locale)
                } catch (e: Exception) {
                    TextToSpeech.LANG_NOT_SUPPORTED
                }
                if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    ready = true
                    break
                }
            }
        }
        if (!ready) onUnavailable()
    }

    fun say(text: String) {
        if (!enabled || !ready) return
        try {
            tts.setPitch(0.62f - 0.12f * drunk)
            tts.setSpeechRate(0.92f - 0.25f * drunk)
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pirate")
        } catch (e: Exception) {
        }
    }

    fun stop() {
        try {
            tts.stop()
        } catch (e: Exception) {
        }
    }

    fun release() {
        ready = false
        try {
            tts.shutdown()
        } catch (e: Exception) {
        }
    }
}
