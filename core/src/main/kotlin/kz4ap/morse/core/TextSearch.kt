package kz4ap.morse.core

import java.text.Normalizer

/** Source offsets [start, end) of a piece of text that was searched for. */
data class Match(val start: Int, val end: Int)

/**
 * Finds text in the original of a book. Capitals, accents, the style of quotes and dashes, and line
 * breaks inside a paragraph make no difference. Skipped sections and notes that are not sent are
 * passed over, since playback cannot start there.
 */
class TextSearch(script: BookScript) {
    private val folded = Folded()

    init {
        script.paragraphs.forEachIndexed { i, p ->
            if (script.isEnabled(i)) {
                var at = p.start
                for (n in script.hiddenIn(p.start, p.end)) {
                    folded.add(script.text, at, n.start)
                    at = maxOf(at, n.end)
                }
                folded.add(script.text, at, p.end)
                folded.endParagraph()
            }
        }
    }

    /** Every match in book order, or nothing for fewer than two characters. */
    fun find(query: String): List<Match> {
        val wanted = Folded().apply { add(query, 0, query.length) }.text.trim().toString()
        if (wanted.length < 2) return emptyList()
        return buildList {
            var i = folded.text.indexOf(wanted)
            while (i >= 0) {
                add(Match(folded.start(i), folded.end(i + wanted.length - 1)))
                i = folded.text.indexOf(wanted, i + wanted.length)
            }
        }
    }

    /** Text with the differences that do not matter removed, and where each character came from. */
    private class Folded {
        val text = StringBuilder()
        private var starts = IntArray(1024)
        private var ends = IntArray(1024)

        fun start(i: Int) = starts[i]
        fun end(i: Int) = ends[i]

        /** A character no query can contain, so that a match never runs over the end of a paragraph. */
        fun endParagraph() = put('\n', 0, 0)

        fun add(source: String, from: Int, to: Int) {
            var i = from
            while (i < to) {
                val cp = source.codePointAt(i)
                val end = i + Character.charCount(cp)
                when {
                    Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> if (text.lastOrNull() != ' ') put(' ', i, end)
                    // Formatting marks, soft hyphens and the like are not sent either.
                    cp < 0x80 -> if (cp.toChar() !in "*_|") put(cp.toChar().lowercaseChar(), i, end)
                    cp.toChar() in "‘’‚‛′" -> put('\'', i, end)
                    cp.toChar() in "“”„‟″«»" -> put('"', i, end)
                    cp.toChar() in "‐‑‒–—―−" -> put('-', i, end)
                    Character.getType(cp) == Character.FORMAT.toInt() -> {}
                    else -> for (c in Normalizer.normalize(source.substring(i, end), Normalizer.Form.NFKD)) {
                        if (!CharMap.isCombining(c.code)) put(c.lowercaseChar(), i, end)
                    }
                }
                i = end
            }
        }

        private fun put(c: Char, start: Int, end: Int) {
            if (text.length == starts.size) {
                starts = starts.copyOf(starts.size * 2)
                ends = ends.copyOf(ends.size * 2)
            }
            starts[text.length] = start
            ends[text.length] = end
            text.append(c)
        }
    }
}
