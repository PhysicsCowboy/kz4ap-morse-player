package kz4ap.morseplayer

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kz4ap.morse.core.languageOf

/** A voice the phone can speak with. [name] is the engine's own, which means little to a person. */
data class VoiceChoice(val name: String, val label: String, val needsInternet: Boolean, val installed: Boolean)

enum class Spoken { OK, FAILED, NO_VOICE }

/** Reads a passage aloud with the phone's own text-to-speech engine. Use from the main thread. */
class Voice(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var utterance = 0
    private val waiting = ArrayList<(Boolean) -> Unit>()
    private var onDone: ((Spoken) -> Unit)? = null

    /** Uses the voice called [voiceName] if it is there, else the phone's own for [language]. Calls [done] once, but not after [stop]. */
    fun speak(text: String, language: String, voiceName: String, rate: Double, done: (Spoken) -> Unit) {
        stop()
        val id = "${++utterance}"
        onDone = done
        // Never leave playback waiting on a speech engine that has stopped answering.
        main.postDelayed({ finish(id, Spoken.FAILED) }, 15_000L + (text.length * 150 / rate).toLong())
        whenReady { ok ->
            if (id != "$utterance" || onDone == null) return@whenReady
            val t = tts
            if (!ok || t == null) return@whenReady finish(id, Spoken.FAILED)
            if (!t.use(language, voiceName)) return@whenReady finish(id, Spoken.NO_VOICE)
            t.setSpeechRate(rate.toFloat())
            val result = t.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, Bundle(), id)
            if (result != TextToSpeech.SUCCESS) finish(id, Spoken.FAILED)
        }
    }

    /** False if no voice speaks [language], unless it is the phone's own: then whatever the phone uses will do. */
    private fun TextToSpeech.use(language: String, voiceName: String): Boolean {
        val usual = runCatching { defaultVoice }.getOrNull()
        val chosen = speaking(language).firstOrNull { it.name == voiceName && it.installed() }
            ?: usual?.takeIf { languageOf(it.locale.language) == language }
        if (chosen != null && setVoice(chosen) == TextToSpeech.SUCCESS) return true
        // The country the listener prefers, if the phone is set to several languages.
        val locales = LocaleList.getDefault().let { l -> (0 until l.size()).map { l[it] } }.filter { languageOf(it.language) == language }
        if ((locales + Locale.forLanguageTag(language)).any { setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }) return true
        if (language != phoneLanguage()) return false
        usual?.let { voice = it }
        return true
    }

    /** The voices for [language], by country. Empty if there is no speech engine. */
    fun choices(language: String, then: (List<VoiceChoice>) -> Unit) = whenReady { ok ->
        val voices = if (ok) tts?.speaking(language).orEmpty() else emptyList()
        then(
            voices.groupBy { it.locale.displayCountry.ifEmpty { it.locale.displayLanguage } }.toSortedMap().flatMap { (country, list) ->
                list.sortedWith(compareBy({ !it.installed() }, { it.isNetworkConnectionRequired }, { it.name }))
                    .mapIndexed { i, v -> VoiceChoice(v.name, "$country ${i + 1}", v.isNetworkConnectionRequired, v.installed()) }
            },
        )
    }

    private fun TextToSpeech.speaking(language: String): List<android.speech.tts.Voice> =
        runCatching { voices }.getOrNull().orEmpty().filter { languageOf(it.locale.language) == language }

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
        override fun onDone(id: String) { main.post { finish(id, Spoken.OK) } }

        @Deprecated("Deprecated in Java")
        override fun onError(id: String) { main.post { finish(id, Spoken.FAILED) } }
        override fun onError(id: String, errorCode: Int) {
            main.post { finish(id, if (errorCode == TextToSpeech.ERROR_NOT_INSTALLED_YET) Spoken.NO_VOICE else Spoken.FAILED) }
        }
    }

    private fun finish(id: String, spoken: Spoken) {
        if (id != "$utterance") return
        val done = onDone ?: return
        onDone = null
        done(spoken)
    }
}
