package kz4ap.morse.core

import kotlinx.serialization.Serializable

/** A chapter or other division: source offsets [start, end). */
@Serializable
data class Section(val title: String, val start: Int, val end: Int, val skip: Boolean = false)

@Serializable
enum class NoteKind {
    /** Marked with a symbol in the text (*, dagger): almost always an aside meant to be read in passing. */
    FOOTNOTE,
    /** A numbered or unmarked note that explains something, wherever the printed book put it. */
    COMMENT,
    /** A numbered or unmarked note that only names a source. */
    CITATION,
}

/** A note's own text, placed in the book where it is referenced: source offsets [start, end), brackets included. */
@Serializable
data class Note(val start: Int, val end: Int, val kind: NoteKind)

/**
 * An imported book. [text] keeps its original characters; paragraphs are separated by blank lines.
 * Every note that can be anchored is present in [text] and listed in [notes]; whether it is sent is
 * decided at playback, so changing that never moves the listener's place.
 */
class BookText(
    val title: String,
    val author: String,
    val text: String,
    val sections: List<Section>,
    val notes: List<Note> = emptyList(),
    /** The language tag in the file, which may be missing or wrong. */
    val languageTag: String = "",
)

/** Source offsets [start, end), and how many blank lines precede the paragraph. */
data class Paragraph(val start: Int, val end: Int, val blankLinesBefore: Int)

/** A paragraph is a run of non-blank lines. Single newlines inside it count as spaces. */
fun splitParagraphs(text: String): List<Paragraph> = buildList {
    var lineStart = 0
    var start = -1
    var end = 0
    var blanks = 0
    var blanksBefore = 0
    while (lineStart <= text.length) {
        var lineEnd = text.indexOf('\n', lineStart)
        if (lineEnd < 0) lineEnd = text.length
        if ((lineStart until lineEnd).all { text[it].isWhitespace() }) {
            if (start >= 0) {
                add(Paragraph(start, end, blanksBefore))
                start = -1
                blanks = 0
            }
            blanks++
        } else {
            if (start < 0) {
                start = lineStart
                blanksBefore = if (isEmpty()) 0 else blanks
            }
            end = lineEnd
        }
        lineStart = lineEnd + 1
    }
    if (start >= 0) add(Paragraph(start, end, blanksBefore))
}

data class RenderOptions(
    val abbreviations: Abbreviations,
    val charMap: CharMap,
    val probability: Double,
    /** Send BT between paragraphs: one per blank line, at most three. */
    val paragraphBreaks: Boolean = true,
    /** Units added to the normal seven after a paragraph's last BT. */
    val extraBreakUnits: Double = 0.0,
    val sendNotes: Set<NoteKind> = setOf(NoteKind.FOOTNOTE),
    /** For kinds that are not sent: a word to send where the note is, so the listener knows of it. */
    val noteMarks: Map<NoteKind, String> = emptyMap(),
)

/** A book plus the rules for sending it. Thread-safe. */
class BookScript(
    val text: String,
    val sections: List<Section>,
    val notes: List<Note>,
    private val seed: Long,
    val options: RenderOptions,
) {
    val paragraphs: List<Paragraph> = splitParagraphs(text)
    private val hidden = notes.filter { it.kind !in options.sendNotes }.sortedBy { it.start }
    private val enabled = BooleanArray(paragraphs.size) { i -> sectionAt(paragraphs[i].start)?.skip != true }
    private val cache = object : LinkedHashMap<Int, RenderedText>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, RenderedText>) = size > 64
    }

    fun sectionAt(pos: Int): Section? = sections.lastOrNull { it.start <= pos }

    /** Notes starting in [from, to) that are not being sent. */
    fun hiddenIn(from: Int, to: Int): List<Note> {
        val i = hidden.binarySearch { if (it.start < from) -1 else 1 }.let { if (it < 0) -it - 1 else it }
        return hidden.subList(i, hidden.size).takeWhile { it.start < to }
    }

    fun isEnabled(paragraph: Int) = enabled[paragraph]

    fun render(paragraph: Int): RenderedText = synchronized(cache) {
        cache.getOrPut(paragraph) {
            val p = paragraphs[paragraph]
            options.abbreviations.render(
                options.charMap.normalize(text, p.start, p.end, hidden = hiddenIn(p.start, p.end), marks = options.noteMarks), options.probability, seed,
            )
        }
    }

    /** The paragraph containing [pos], or the next one if [pos] is between paragraphs. */
    fun paragraphAt(pos: Int): Int {
        val i = paragraphs.binarySearch { if (it.end <= pos) -1 else if (it.start > pos) 1 else 0 }
        return if (i >= 0) i else -i - 1
    }

    private fun playable(i: Int) = enabled[i] && render(i).sent.isNotEmpty()

    fun nextPlayable(from: Int): Int? = (from until paragraphs.size).firstOrNull(::playable)

    private fun previousPlayable(from: Int): Int? = (from downTo 0).firstOrNull(::playable)

    /** (paragraph, sent index) at or after [pos]; null at the end of the book. */
    fun locate(pos: Int): Pair<Int, Int>? {
        val here = paragraphAt(pos)
        if (here < paragraphs.size && playable(here)) {
            val i = render(here).indexAt(pos)
            if (i < render(here).sent.length) return here to i
        }
        return nextPlayable(if (here < paragraphs.size && paragraphs[here].end > pos && !playable(here)) here else here + 1)
            ?.let { it to 0 }
    }

    /** The word [count] words before the one at [sentIndex], and its paragraph; null if the book has none that early. */
    fun wordBefore(paragraph: Int, sentIndex: Int, count: Int): Pair<Int, Word>? {
        var p = paragraph
        var i = render(p).words.indexOfLast { it.sentStart <= sentIndex } - count
        while (i < 0) {
            p = previousPlayable(p - 1) ?: return null
            i += render(p).words.size
        }
        return p to render(p).words[i]
    }

    /** Start of the word being sent at [pos], in source offsets. */
    fun wordAt(pos: Int): Word? = locate(pos)?.let { (p, i) -> render(p).wordAt(i) }

    /**
     * [count] sent characters (letters, punctuation and word spaces; a paragraph break counts as
     * one) before [pos], then back to the start of that word. Always moves unless already at the
     * beginning.
     */
    fun back(pos: Int, count: Int): Int {
        val (startP, startI) = locate(pos)
            ?: previousPlayable(paragraphs.size - 1)?.let { it to render(it).sent.length }
            ?: return pos
        var p = startP
        var i = startI
        var left = count.coerceAtLeast(1)
        while (left > i) {
            left -= i + 1
            p = previousPlayable(p - 1) ?: return render(p).words.first().srcStart
            i = render(p).sent.length
            if (left < 0) left = 0
        }
        return render(p).wordAt(i - left)!!.srcStart
    }

    /** [count] sent characters after [pos], then on to the start of the next word. */
    fun forward(pos: Int, count: Int): Int {
        var (p, i) = locate(pos) ?: return pos
        var left = count.coerceAtLeast(1)
        while (i + left >= render(p).sent.length) {
            left = (left - (render(p).sent.length - i) - 1).coerceAtLeast(0)
            p = nextPlayable(p + 1) ?: return pos
            i = 0
            if (left == 0) return render(p).words.first().srcStart
        }
        val target = i + left
        val words = render(p).words
        val next = words.firstOrNull { it.sentStart >= target }
        if (next != null) return next.srcStart
        return nextPlayable(p + 1)?.let { render(it).words.first().srcStart } ?: words.last().srcStart
    }

    /** Original text in [from, to), without skipped sections or formatting marks, for reading aloud. */
    fun spokenText(from: Int, to: Int): String = buildString {
        var p = paragraphAt(from)
        while (p < paragraphs.size && paragraphs[p].start < to) {
            if (enabled[p]) {
                if (isNotEmpty()) append('\n')
                var at = maxOf(from, paragraphs[p].start)
                val end = minOf(to, paragraphs[p].end)
                for (note in hiddenIn(paragraphs[p].start, end)) {
                    if (note.start > at) append(text, at, note.start)
                    at = maxOf(at, note.end)
                }
                if (at < end) append(text, at, end)
            }
            p++
        }
    }.replace(Regex("[*_|]"), "").replace(Regex("[^\\S\\n]+"), " ").trim()
}
