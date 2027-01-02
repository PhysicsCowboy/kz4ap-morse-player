package kz4ap.morseplayer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kz4ap.morse.core.Abbreviations
import kz4ap.morse.core.BookText
import kz4ap.morse.core.CharMap
import kz4ap.morse.core.EpubImporter
import kz4ap.morse.core.ImportException
import kz4ap.morse.core.Note
import kz4ap.morse.core.NoteKind
import kz4ap.morse.core.Section
import kz4ap.morse.core.TextImporter
import kz4ap.morse.core.bookLanguage
import kz4ap.morse.core.splitParagraphs

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun File.writeAtomically(text: String) {
    val file = AtomicFile(this)
    val out = file.startWrite()
    try {
        out.write(text.toByteArray())
        file.finishWrite(out)
    } catch (e: Exception) {
        file.failWrite(out)
        throw e
    }
}

private inline fun <reified T> File.readJson(): T? =
    runCatching { json.decodeFromString<T>(AtomicFile(this).readFully().toString(Charsets.UTF_8)) }.getOrNull()

@Serializable
data class Settings(
    /** Current speed. Playback raises it, so this is also where the listener has got to. */
    val wpm: Double = 20.0,
    val rampStep: Double = 0.0,
    val rampMinutes: Double = 6.5,
    /** Send characters at [characterWpm] and stretch the gaps between them, so that the overall speed is still [wpm]. */
    val farnsworth: Boolean = false,
    val characterWpm: Double = 20.0,
    val toneHz: Int = 600,
    val riseMs: Double = 4.0,
    val backChars: Int = 40,
    val forwardChars: Int = 40,
    /** Two taps on back within this time read the passage aloud. 0 turns that off. */
    val doubleTapMs: Int = 400,
    /** Text-to-speech voices' names, by language code. A language that is missing uses the phone's own choice. */
    val voices: Map<String, String> = emptyMap(),
    /** The one voice that versions before 0.7 had, for the phone's language. Moved to [voices] when read. */
    val voice: String = "",
    val voiceRate: Double = 1.0,
    val abbreviate: Double = 0.5,
    val paragraphBreaks: Boolean = true,
    val extraBreakUnits: Int = 0,
    val sendFootnotes: Boolean = true,
    val sendComments: Boolean = false,
    val sendCitations: Boolean = false,
    // For notes that are not sent: send [noteMark] in their place.
    val markFootnotes: Boolean = false,
    val markComments: Boolean = false,
    val markCitations: Boolean = false,
    val noteMark: String = "FN",
    val showAsSent: Boolean = false,
    /** Keep text blank until it has been sent, for those who want to copy by ear first. */
    val hideUnsent: Boolean = false,
    /** With [hideUnsent], how many more words are sent before a word appears. */
    val recallWords: Int = 0,
    val textSize: Int = 20,
) {
    val sendNotes: Set<NoteKind>
        get() = buildSet {
            if (sendFootnotes) add(NoteKind.FOOTNOTE)
            if (sendComments) add(NoteKind.COMMENT)
            if (sendCitations) add(NoteKind.CITATION)
        }
    val noteMarks: Map<NoteKind, String>
        get() = buildMap {
            if (noteMark.isBlank()) return@buildMap
            if (markFootnotes) put(NoteKind.FOOTNOTE, noteMark)
            if (markComments) put(NoteKind.COMMENT, noteMark)
            if (markCitations) put(NoteKind.CITATION, noteMark)
        }
}

class SettingsStore(dir: File) {
    private val file = File(dir, "settings.json")
    private val state = MutableStateFlow(
        (file.readJson<Settings>() ?: Settings()).let { if (it.voice.isEmpty()) it else it.copy(voices = it.voices + (phoneLanguage() to it.voice), voice = "") },
    )
    val flow: StateFlow<Settings> = state
    val value: Settings get() = state.value

    fun update(change: (Settings) -> Settings) {
        val before = state.value
        state.update(change)
        if (state.value != before) file.writeAtomically(json.encodeToString(Settings.serializer(), state.value))
    }
}

@Serializable
data class BookMeta(
    val id: String,
    val title: String,
    val author: String,
    /** Fixes this book's abbreviation draws, so a passage is the same every time it is heard. */
    val seed: Long,
    val length: Int,
    val sections: List<Section>,
    val notes: List<Note>,
    /** Characters that could not be sent, and how often each occurs. */
    val dropped: Map<String, Int> = emptyMap(),
    /** A language code, or empty if it is not known. Null until it has been worked out, for books added before 0.7. */
    val language: String? = null,
    /** The listener's own choice for this book. Null follows the language. */
    val abbreviate: Boolean? = null,
) {
    /** The built-in abbreviations are English, and other languages have words that look the same ("come" in Italian). */
    val usesAbbreviations: Boolean get() = abbreviate ?: (language.isNullOrEmpty() || language == "en")
}

/** Where the listener is in one book, in source offsets. */
@Serializable
data class Place(val pos: Int = 0, val furthest: Int = 0, val playedAt: Long = 0)

/** Everything stored on the phone: books, places in them, and the two editable lists. */
class Library(private val context: Context) {
    private val dir = File(context.filesDir, "books").apply { mkdirs() }
    private val abbreviationFile = File(context.filesDir, "abbreviations.txt")
    private val charMapFile = File(context.filesDir, "charmap.txt")

    private val bookState = MutableStateFlow(
        dir.listFiles().orEmpty().mapNotNull { File(it, "book.json").readJson<BookMeta>() }.sortedBy { it.title.lowercase() },
    )
    val books: StateFlow<List<BookMeta>> = bookState

    private val placeState = MutableStateFlow(
        bookState.value.associate { it.id to (File(dir, "${it.id}/place.json").readJson<Place>() ?: Place()) },
    )
    val places: StateFlow<Map<String, Place>> = placeState

    private val abbreviationState = MutableStateFlow(
        abbreviationFile.takeIf { it.exists() }?.let { Abbreviations.parse(it.readText()) } ?: Abbreviations.default(),
    )
    val abbreviations: StateFlow<Abbreviations> = abbreviationState

    private val charMapState = MutableStateFlow(
        charMapFile.takeIf { it.exists() }?.let { CharMap.parse(it.readText()) } ?: CharMap.default(),
    )
    val charMap: StateFlow<CharMap> = charMapState

    fun lastPlayed(): BookMeta? {
        val id = places.value.filterValues { it.playedAt > 0 }.maxByOrNull { it.value.playedAt }?.key
        return books.value.firstOrNull { it.id == id }
    }

    fun place(id: String): Place = places.value[id] ?: Place()

    fun savePlace(id: String, place: Place) {
        if (books.value.none { it.id == id }) return
        placeState.update { it + (id to place) }
        File(dir, "$id/place.json").writeAtomically(json.encodeToString(Place.serializer(), place))
    }

    suspend fun text(id: String): String = withContext(Dispatchers.IO) { File(dir, "$id/text.txt").readText() }

    fun fileName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "book"

    suspend fun import(uri: Uri, rebuildParagraphs: Boolean): BookMeta = withContext(Dispatchers.IO) {
        val name = fileName(uri)
        val copy = File.createTempFile("import", null, context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw ImportException("The file could not be opened.")
            input.use { from -> copy.outputStream().use { from.copyTo(it) } }
            val isZip = copy.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
            val book = if (isZip) EpubImporter.read(copy) else TextImporter.read(copy.readBytes(), name, rebuildParagraphs)
            add(book)
        } finally {
            copy.delete()
        }
    }

    private fun add(book: BookText): BookMeta {
        val dropped = HashMap<String, Int>()
        for (p in splitParagraphs(book.text)) charMap.value.normalize(book.text, p.start, p.end, dropped)
        val meta = BookMeta(
            id = UUID.randomUUID().toString(),
            title = book.title,
            author = book.author,
            seed = Random.nextLong(),
            length = book.text.length,
            sections = book.sections,
            notes = book.notes,
            dropped = dropped,
            language = bookLanguage(book.languageTag, detectLanguage(context, book.text), book.text.length),
        )
        val folder = File(dir, meta.id).apply { mkdirs() }
        File(folder, "text.txt").writeText(book.text)
        saveMeta(meta)
        val start = book.sections.firstOrNull { !it.skip }?.start ?: 0
        bookState.update { (it + meta).sortedBy { b -> b.title.lowercase() } }
        savePlace(meta.id, Place(start, start))
        return meta
    }

    private fun saveMeta(meta: BookMeta) =
        File(dir, "${meta.id}/book.json").writeAtomically(json.encodeToString(BookMeta.serializer(), meta))

    /** Works out the language of a book that was added before the app did so. */
    suspend fun findLanguage(id: String, text: String) {
        if (books.value.firstOrNull { it.id == id }?.language != null) return
        val found = withContext(Dispatchers.Default) { bookLanguage("", detectLanguage(context, text), text.length) }
        change(id) { it.copy(language = it.language ?: found) }
    }

    fun change(id: String, change: (BookMeta) -> BookMeta): BookMeta? {
        val old = books.value.firstOrNull { it.id == id } ?: return null
        val new = change(old)
        saveMeta(new)
        bookState.update { list -> list.map { if (it.id == id) new else it } }
        return new
    }

    fun delete(id: String) {
        bookState.update { list -> list.filter { it.id != id } }
        placeState.update { it - id }
        File(dir, id).deleteRecursively()
    }

    /** Null restores the built-in list. */
    fun setAbbreviations(list: Abbreviations?) {
        if (list == null) abbreviationFile.delete() else abbreviationFile.writeAtomically(list.format())
        abbreviationState.value = list ?: Abbreviations.default()
    }

    /** Null restores the built-in list. */
    fun setCharMap(map: CharMap?) {
        if (map == null) charMapFile.delete() else charMapFile.writeAtomically(map.format())
        charMapState.value = map ?: CharMap.default()
    }

    suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
        TextImporter.decode(context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    suspend fun write(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
    }
}
