package kz4ap.morseplayer

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** A voice the phone can speak with. [name] is the engine's own, which means little to a person. */
data class VoiceChoice(val name: String, val label: String, val needsInternet: Boolean, val installed: Boolean)

/** Reads a passage aloud with the phone's own text-to-speech engine. Use from the main thread. */
class Voice(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var utterance = 0
    private val waiting = ArrayList<(Boolean) -> Unit>()
    private var onDone: ((Boolean) -> Unit)? = null

    /** Calls [done] once, with false if the phone could not speak. Not called after [stop]. */
    fun speak(text: String, voiceName: String, rate: Double, done: (Boolean) -> Unit) {
        stop()
        val id = "${++utterance}"
        onDone = done
        // Never leave playback waiting on a speech engine that has stopped answering.
        main.postDelayed({ finish(id, false) }, 15_000L + (text.length * 150 / rate).toLong())
        val say = {
            tts?.let { t -> (t.inPhoneLanguage().firstOrNull { it.name == voiceName && it.installed() } ?: runCatching { t.defaultVoice }.getOrNull())?.let { t.voice = it } }
            tts?.setSpeechRate(rate.toFloat())
            val result = tts?.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, Bundle(), id)
            if (result != TextToSpeech.SUCCESS) finish(id, false)
        }
        whenReady { ok -> if (id == "$utterance" && onDone != null) { if (ok) say() else finish(id, false) } }
    }

    /** The voices for the phone's language, by country. Empty if there is no speech engine. */
    fun choices(then: (List<VoiceChoice>) -> Unit) = whenReady { ok ->
        val voices = if (ok) tts?.inPhoneLanguage().orEmpty() else emptyList()
        then(
            voices.groupBy { it.locale.displayCountry.ifEmpty { it.locale.displayLanguage } }.toSortedMap().flatMap { (country, list) ->
                list.sortedWith(compareBy({ !it.installed() }, { it.isNetworkConnectionRequired }, { it.name }))
                    .mapIndexed { i, v -> VoiceChoice(v.name, "$country ${i + 1}", v.isNetworkConnectionRequired, v.installed()) }
            },
        )
    }

    private fun TextToSpeech.inPhoneLanguage(): List<android.speech.tts.Voice> =
        runCatching { voices }.getOrNull().orEmpty().filter { it.locale.language == Locale.getDefault().language }

    private fun android.speech.tts.Voice.installed() = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features

    private fun whenReady(then: (Boolean) -> Unit) {
        if (ready) return then(true)
        waiting += then
        if (tts == null) start()
    }

    fun stop() {
        onDone = null
        if (ready) tts?.stop()
    }

    private fun start() {
        tts = TextToSpeech(context) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    tts?.setOnUtteranceProgressListener(listener)
                } else {
                    tts = null
                }
                val now = waiting.toList()
                waiting.clear()
                now.forEach { it(ready) }
            }
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String) {}
        override fun onDone(id: String) { main.post { finish(id, true) } }

        @Deprecated("Deprecated in Java")
        override fun onError(id: String) { main.post { finish(id, false) } }
        override fun onError(id: String, errorCode: Int) { main.post { finish(id, false) } }
    }

    private fun finish(id: String, ok: Boolean) {
        if (id != "$utterance") return
        val done = onDone ?: return
        onDone = null
        done(ok)
    }
}
