package kz4ap.morse.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Reads plain text files, including ones already cleaned up by hand. */
object TextImporter {
    /** UTF-8 if the bytes are valid UTF-8, UTF-16 if marked as such, otherwise Windows-1252. */
    fun decode(bytes: ByteArray): String {
        val text = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16BE)
            else -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, Charset.forName("windows-1252"))
            }
        }
        return text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    }

    fun read(bytes: ByteArray, name: String, rebuildParagraphs: Boolean): BookText {
        var text = decode(bytes)
        if (rebuildParagraphs) text = reflow(text)
        text = text.trim()
        if (text.isEmpty()) throw ImportException("This file has no text in it.")
        return BookText(titleFromFileName(name), "", text, sections(text))
    }

    fun titleFromFileName(name: String): String = name
        .replace(Regex("""\.\w{1,5}$"""), "")
        .replace(Regex("""\.txt""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""([_ ](original|epub|edited|reformatted|abbreviated|abbrev))+$""", RegexOption.IGNORE_CASE), "")
        .replace('_', ' ').trim().ifEmpty { "Untitled" }

    /**
     * Three blank lines followed by something that looks like a heading start a section. Divisions shorter than [MIN_SECTION] characters (title
     * pages, headings set off by space) are joined to the one after them.
     */
    private fun sections(text: String): List<Section> {
        val breaks = Regex("""\n[^\S\n]*\n[^\S\n]*\n[^\S\n]*\n\s*""").findAll(text).map { it.range.last + 1 }
        val starts = ArrayList<Int>()
        starts += 0
        for (b in breaks) {
            if (b < text.length && b - starts.last() >= MIN_SECTION && isHeading(text.substring(b).lineSequence().first())) starts += b
        }
        return starts.mapIndexed { i, s ->
            Section(sectionTitle(text, s), s, starts.getOrNull(i + 1) ?: text.length)
        }
    }

    private fun isHeading(line: String): Boolean {
        val t = line.trim()
        return t.length <= 15 || (t.length <= 80 && t.last() !in ".,;:?!\"”’")
    }

    private fun sectionTitle(text: String, start: Int): String {
        val lines = text.substring(start, minOf(text.length, start + 300)).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val first = lines.first()
        // "Chapter 1" says little on its own, so add the line below it when that is a heading too.
        val second = lines.getOrNull(1)?.takeIf { first.length <= 12 && it.length <= 60 }
        val title = if (second != null) "$first: $second" else first
        return if (title.length <= 60) title else title.take(57).trimEnd() + "..."
    }

    /**
     * Rebuilds paragraphs in PDF or OCR text, by OCRClean.py's rules: a line ending in closing
     * punctuation ends a paragraph, blank lines do too, and other line ends become spaces. A word
     * hyphenated across lines is rejoined if the joined form occurs elsewhere in the same text.
     */
    fun reflow(text: String): String {
        val known = Regex("""\p{L}+""").findAll(text).map { it.value.lowercase() }.toHashSet()
        return text
            .replace(Regex("""\n\n###.*\n\n?"""), "\n")
            .replace(Regex("""(?<=[.?!:]|[.?!]['"’”])[^\S\n]*\n+"""), "\u001F")
            .replace(Regex("""\n[^\S\n]*(\n[^\S\n]*)+"""), "\u001F")
            .replace(Regex("""(\p{L}+)-[^\S\n]*\n[^\S\n]*(\p{L}+)""")) {
                val (a, b) = it.destructured
                if ((a + b).lowercase() in known) a + b else "$a-$b"
            }
            .replace("\n", " ")
            .replace(Regex("\u001F+"), "\n\n")
    }

    private const val MIN_SECTION = 400
}
