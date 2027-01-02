package kz4ap.morseplayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kz4ap.morse.core.Abbreviations
import kz4ap.morse.core.BookScript
import kz4ap.morse.core.MAX_WPM
import kz4ap.morse.core.MIN_WPM
import kz4ap.morse.core.RenderOptions
import kz4ap.morse.core.TapCounter
import kz4ap.morse.core.Word

/** The character being heard. [isBreak] is a paragraph's BT. */
data class Sending(val paragraph: Int, val sentIndex: Int, val srcStart: Int, val srcEnd: Int, val word: Word?, val isBreak: Boolean)

/** The first character of the word at [pos], or null at the end of the book. */
fun sendingAt(script: BookScript, pos: Int): Sending? = script.wordAt(pos)?.let { w ->
    Sending(script.paragraphAt(w.srcStart), w.sentStart, w.srcStart, w.srcEnd, w, false)
}

data class PlayerState(
    val book: BookMeta? = null,
    val script: BookScript? = null,
    /** The listener wants sound: true also while a passage is being read aloud before Morse resumes. */
    val playing: Boolean = false,
    val speaking: Boolean = false,
    val pos: Int = 0,
    val furthest: Int = 0,
    val wpm: Double = 0.0,
    val sending: Sending? = null,
    val message: String? = null,
    /** The book's stored text could not be read. */
    val unreadable: Boolean = false,
)

/** Owns playback: position, speed, back presses, voice and audio focus. Main thread only. */
class MorseEngine(private val context: Context, private val library: Library, private val settings: SettingsStore) {
    private val scope: CoroutineScope = MainScope()
    private val mutable = MutableStateFlow(PlayerState(wpm = settings.value.wpm))
    val state: StateFlow<PlayerState> = mutable
    private val now get() = mutable.value

    /** Set by the activity: the screen needs quicker position updates than the lock screen does. */
    var visible = false

    val voice = Voice(context)
    private val taps = TapCounter()
    /** Runs out if a second tap on back is not followed by a third. */
    private var doubleTap: Job? = null
    private var session: AudioSession? = null
    private var ticker: Job? = null
    private var loading: Job? = null
    private var rampFrom = 0
    private var savedAt = 0L
    private var resumeOnFocus = false

    private val audio = context.getSystemService(AudioManager::class.java)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "morseplayer:playback").apply { setReferenceCounted(false) }
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        // Morse under a spoken prompt is useless, so stop for it instead of getting quieter.
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener(::onFocusChange)
        .build()

    init {
        @OptIn(FlowPreview::class)
        scope.launch {
            // Speed is left out: playback changes it continuously and setSpeed handles the rest.
            combine(settings.flow, library.abbreviations, library.charMap) { s, a, c -> Triple(s.copy(wpm = 0.0, showAsSent = false, hideUnsent = false, recallWords = 0, textSize = 0, voices = emptyMap(), voiceRate = 0.0, doubleTapMs = 0), a, c) }
                .distinctUntilChanged().drop(1).debounce(300).collect { rebuild() }
        }
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                // Headphones unplugged or disconnected.
                override fun onReceive(c: Context, i: Intent) = pause()
            },
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** Opens a book at the place last reached, or at [at] if that is given. */
    fun open(id: String, at: Int? = null) {
        if (now.book?.id == id && !now.unreadable) {
            at?.let(::goTo)
            return
        }
        val added = library.books.value.firstOrNull { it.id == id } ?: return
        pause()
        val place = library.place(id)
        rampFrom = place.furthest
        mutable.update { PlayerState(book = added, pos = place.pos, furthest = place.furthest, wpm = it.wpm) }
        loading = scope.launch {
            val text = try {
                library.text(id)
            } catch (_: IOException) {
                if (now.book?.id != id) return@launch
                pause()
                mutable.update { it.copy(unreadable = true) }
                return@launch
            }
            library.findLanguage(id, text)
            val book = library.books.value.firstOrNull { it.id == id } ?: return@launch
            if (now.book?.id != id) return@launch
            mutable.update { it.copy(book = book) }
            val script = build(book, text)
            if (now.book?.id != id) return@launch
            mutable.update { it.copy(script = script) }
            if (at != null) return@launch goTo(at)
            showPosition()
            if (now.playing) startSession()
        }
    }

    private suspend fun build(book: BookMeta, text: String): BookScript = withContext(Dispatchers.Default) {
        val s = settings.value
        BookScript(
            text, book.sections, book.notes, book.seed,
            RenderOptions(
                if (book.usesAbbreviations) library.abbreviations.value else Abbreviations(emptyList()), library.charMap.value, s.abbreviate,
                s.paragraphBreaks, s.extraBreakUnits.toDouble(), s.sendNotes, s.noteMarks,
            ),
        )
    }

    /** Applies changed settings, lists or sections without losing the place. */
    private suspend fun rebuild() {
        val book = now.book ?: return
        val text = now.script?.text ?: return
        val script = build(book, text)
        if (now.book?.id != book.id) return
        settle()
        mutable.update { it.copy(script = script) }
        showPosition()
        if (now.playing && !now.speaking) startSession()
    }

    /** Changes what is stored about a book, and how it is sent if it is the open one. */
    fun change(id: String, change: (BookMeta) -> BookMeta) {
        val book = library.change(id, change) ?: return
        if (now.book?.id != id) return
        mutable.update { it.copy(book = book) }
        scope.launch { rebuild() }
    }

    fun setSkip(id: String, section: Int, skip: Boolean) = change(id) { book ->
        book.copy(sections = book.sections.mapIndexed { i, s -> if (i == section) s.copy(skip = skip) else s })
    }

    fun bookDeleted(id: String) {
        if (now.book?.id != id) return
        pause()
        mutable.update { PlayerState(wpm = it.wpm) }
    }

    fun play() {
        if (now.book == null || now.unreadable || now.playing) return
        cancelTaps()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            mutable.update { it.copy(message = "Another app is using the sound.") }
            return
        }
        resumeOnFocus = false
        voice.stop()
        mutable.update { it.copy(playing = true, speaking = false) }
        // At the end of the book, start over.
        val script = now.script ?: return
        if (script.wordAt(now.pos) == null) jump(script.paragraphs.first().start)
        startSession()
    }

    fun pause() {
        resumeOnFocus = false
        halt()
        audio.abandonAudioFocusRequest(focus)
    }

    fun toggle() = if (now.playing) pause() else play()

    private fun halt() {
        cancelTaps()
        voice.stop()
        settle()
        mutable.update { it.copy(playing = false, speaking = false) }
        if (now.script != null) save()
        if (wakeLock.isHeld) wakeLock.release()
    }

    fun back() {
        if (now.script == null) return
        val window = settings.value.doubleTapMs.toLong()
        val steps = if (window > 0) taps.press(SystemClock.elapsedRealtime(), window) else 1
        doubleTap?.cancel()
        if (steps > 0) return goBack(steps)
        val from = passageStart
        val to = passageEnd
        doubleTap = scope.launch {
            delay(window)
            val script = now.script ?: return@launch
            settle()
            jump(from)
            readAloud(script.spokenText(from, to))
        }
    }

    /** What the last press on back went over: from where it led, through the word that was playing. */
    private var passageStart = 0
    private var passageEnd = 0

    private fun goBack(steps: Int) {
        val script = now.script ?: return
        settle()
        val from = now.pos
        passageEnd = script.wordAt(from)?.srcEnd ?: from
        var to = from
        repeat(steps) { to = script.back(to, settings.value.backChars) }
        passageStart = to
        jump(to)
        resumeAfterJump()
    }

    private fun cancelTaps() {
        doubleTap?.cancel()
        taps.reset()
    }

    /** What is read aloud is in the open book's language. If that is not known, the phone's is used. */
    val speechLanguage: String get() = now.book?.language.orEmpty().ifEmpty { phoneLanguage() }

    /** Uses a voice for every book in [language] and plays a sample of it. An empty [name] is the phone's own choice. */
    fun chooseVoice(language: String, name: String) {
        settings.update { it.copy(voices = if (name.isEmpty()) it.voices - language else it.voices + (language to name)) }
        pause()
        voice.speak(sample(language), language, name, settings.value.voiceRate) { spoken ->
            if (spoken != Spoken.OK) mutable.update { it.copy(message = "That voice did not work.") }
        }
    }

    /** A voice for another language than English reads the start of the current paragraph. */
    private fun sample(language: String): String {
        val script = now.script
        val at = script?.locate(now.pos)
        if (language == "en" || script == null || at == null) return "This is how a passage from your book will sound."
        val p = script.paragraphs[at.first]
        val end = script.wordAt(minOf(p.start + 100, p.end - 1))?.srcEnd ?: p.end
        return script.spokenText(p.start, end.coerceIn(p.start, p.end))
    }

    fun forward() {
        val script = now.script ?: return
        cancelTaps()
        settle()
        jump(script.forward(now.pos, settings.value.forwardChars))
        resumeAfterJump()
    }

    /** Moves to a place the listener picked and plays from it. */
    fun playFrom(pos: Int) {
        goTo(pos)
        play()
    }

    /** Moves to a place the listener picked. Playing on from there counts as new material. */
    fun goTo(pos: Int) {
        val script = now.script ?: return
        cancelTaps()
        settle()
        jump(script.wordAt(pos)?.srcStart ?: pos)
        rampFrom = now.pos
        resumeAfterJump()
    }

    fun setSpeed(wpm: Double) {
        settle()
        mutable.update { it.copy(wpm = wpm.coerceIn(MIN_WPM, MAX_WPM)) }
        save()
        if (now.playing && !now.speaking) startSession()
    }

    fun messageShown() = mutable.update { it.copy(message = null) }

    private fun jump(pos: Int) {
        mutable.update { it.copy(pos = pos) }
        showPosition()
    }

    private fun resumeAfterJump() {
        voice.stop()
        mutable.update { it.copy(speaking = false) }
        save()
        if (now.playing) startSession()
    }

    private fun readAloud(text: String) {
        mutable.update { it.copy(speaking = true) }
        save()
        val language = speechLanguage
        voice.speak(text, language, settings.value.voices[language].orEmpty(), settings.value.voiceRate) { spoken ->
            val problem = when (spoken) {
                Spoken.OK -> null
                Spoken.FAILED -> "The phone could not read this aloud."
                Spoken.NO_VOICE -> "The phone has no voice for ${languageName(language)}. See Voice in Settings."
            }
            mutable.update { it.copy(speaking = false, message = problem ?: it.message) }
            if (now.playing) startSession()
        }
    }

    /** Stops the sound and leaves the position on the character being heard. */
    private fun settle() {
        ticker?.cancel()
        val running = session ?: return
        track(running)
        running.stop()
        session = null
    }

    private fun startSession() {
        val script = now.script ?: return
        settle()
        @Suppress("WakelockTimeout") // Released by halt(), which every way of stopping goes through.
        if (!wakeLock.isHeld) wakeLock.acquire()
        val index = now.sending?.takeIf { it.srcStart == now.pos && !it.isBreak }?.sentIndex ?: -1
        val s = AudioSession(script, now.pos, index, now.wpm, rampFrom, settings.value) { failed ->
            session?.let(::track)
            session = null
            ticker?.cancel()
            if (!failed) mutable.update { it.copy(pos = script.text.length, sending = null) }
            pause()
            mutable.update { it.copy(message = if (failed) "The sound output stopped working." else "The end.") }
        }
        session = s
        s.begin()
        ticker = scope.launch {
            while (isActive) {
                delay(if (visible) 30 else 250)
                track(s)
            }
        }
    }

    private fun track(s: AudioSession) {
        val mark = s.current() ?: return
        val item = mark.item
        rampFrom = maxOf(rampFrom, item.srcStart)
        val old = now.sending
        if (old == null || old.paragraph != item.paragraph || old.sentIndex != item.sentIndex || old.isBreak != (item.char == null)) {
            val word = now.script?.render(item.paragraph)?.wordAt(item.sentIndex)
            mutable.update {
                it.copy(
                    pos = item.srcStart,
                    furthest = maxOf(it.furthest, item.srcStart),
                    wpm = mark.wpm,
                    sending = Sending(item.paragraph, item.sentIndex, item.srcStart, item.srcEnd, word, item.char == null),
                )
            }
        }
        if (System.currentTimeMillis() - savedAt > 5_000) save()
    }

    /** Highlights the character playback would start from. */
    private fun showPosition() {
        val script = now.script ?: return
        val sending = script.locate(now.pos)?.let { (p, i) ->
            val r = script.render(p)
            Sending(p, i, r.srcStart(i), r.srcEnd(i), r.wordAt(i), false)
        }
        mutable.update { it.copy(sending = sending) }
    }

    private fun save() {
        savedAt = System.currentTimeMillis()
        settings.update { it.copy(wpm = now.wpm) }
        now.book?.let { library.savePlace(it.id, Place(now.pos, now.furthest, savedAt)) }
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                if (now.playing) {
                    halt()
                    resumeOnFocus = true
                }
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) play()
        }
    }
}
