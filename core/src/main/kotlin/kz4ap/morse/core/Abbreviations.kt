package kz4ap.morse.core

import java.util.Locale

/** [probability] overrides the global substitution probability when it is not null. */
data class Abbreviation(val phrase: String, val short: String, val probability: Double? = null)

/**
 * The abbreviation list. The file format is MorseAbbreviations.txt's (phrase, tab, abbreviation),
 * with an optional third column holding a probability for that entry alone.
 */
class Abbreviations(val entries: List<Abbreviation>) {
    // Candidates by first word, longest first, so list order never matters.
    private val byFirstWord: Map<String, List<Abbreviation>> =
        entries.filter { it.phrase.isNotEmpty() }
            .groupBy { it.phrase.substring(0, wordEnd(it.phrase, 0)) }
            .mapValues { (_, v) -> v.sortedByDescending { it.phrase.length } }

    /**
     * Substitutes abbreviations into normalized text. Each occurrence of a phrase is an independent
     * draw, but the draw is a hash of ([seed], source offset, phrase) and not a random stream, so
     * the same passage always comes out the same way and raising the probability only adds
     * substitutions.
     */
    fun render(t: MappedText, probability: Double, seed: Long): RenderedText {
        val out = MappedText.Builder()
        val abbreviated = ArrayList<IntRange>()
        var i = 0
        while (i < t.text.length) {
            val hit = if (startsWord(t.text, i)) choose(t, i, probability, seed) else null
            if (hit == null) {
                out.add(t.text[i], t.srcStart[i], t.srcEnd[i])
                i++
            } else {
                val end = i + hit.phrase.length
                val from = out.text.length
                hit.short.forEach { out.add(it, t.srcStart[i], t.srcEnd[end - 1]) }
                abbreviated += from until out.text.length
                i = end
            }
        }
        return RenderedText(out.build(), abbreviated)
    }

    private fun choose(t: MappedText, i: Int, probability: Double, seed: Long): Abbreviation? {
        val candidates = byFirstWord[t.text.substring(i, wordEnd(t.text, i))] ?: return null
        return candidates.firstOrNull {
            t.text.startsWith(it.phrase, i) && endsWord(t.text, i + it.phrase.length) &&
                draw(seed, t.srcStart[i], it.phrase) < (it.probability ?: probability)
        }
    }

    fun format(): String = buildString {
        append("#Separate phrases from their abbreviations with a single tab character.\n")
        append("#An optional third column sets the probability (0 to 1) for that phrase alone.\n")
        for (e in entries) {
            append(e.phrase).append('\t').append(e.short)
            if (e.probability != null) append('\t').append(e.probability)
            append('\n')
        }
    }

    companion object {
        fun parse(text: String): Abbreviations {
            val map = LinkedHashMap<String, Abbreviation>()
            for (raw in text.removePrefix("\uFEFF").lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split('\t')
                if (parts.size !in 2..3) continue
                entry(parts[0], parts[1], parts.getOrNull(2)?.trim()?.toDoubleOrNull())?.let { map[it.phrase] = it }
            }
            return Abbreviations(map.values.toList())
        }

        /** A cleaned-up entry, or null if either side has nothing that can be sent. */
        fun entry(phrase: String, short: String, probability: Double? = null): Abbreviation? {
            fun clean(s: String) = s.trim().replace(Regex("\\s+"), " ").replace('’', '\'').uppercase(Locale.ROOT)
            val p = clean(phrase)
            val s = clean(short)
            if (p.isEmpty() || !isWordChar(p[0]) || s.isEmpty()) return null
            if (s.any { it != ' ' && !MorseCode.canSend(it) }) return null
            return Abbreviation(p, s, probability?.coerceIn(0.0, 1.0))
        }

        fun default(): Abbreviations = parse(resourceText("abbreviations.txt"))

        private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_'

        private fun startsWord(s: String, i: Int) = isWordChar(s[i]) && (i == 0 || !isWordChar(s[i - 1]))

        /** Same as a regex \b at [end]. */
        private fun endsWord(s: String, end: Int) =
            isWordChar(s[end - 1]) != (end < s.length && isWordChar(s[end]))

        private fun wordEnd(s: String, start: Int): Int {
            var i = start
            while (i < s.length && isWordChar(s[i])) i++
            return i
        }

        /** Uniform in [0, 1), from two rounds of the SplitMix64 finalizer. */
        internal fun draw(seed: Long, offset: Int, phrase: String): Double {
            val h = mix(mix(seed + offset * -0x61c8864680b583ebL) xor phrase.hashCode().toLong())
            return (h ushr 11) * (1.0 / (1L shl 53))
        }

        private fun mix(x: Long): Long {
            var z = x + -0x61c8864680b583ebL
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }
    }
}

/** A space-delimited word: [sentStart, sentEnd) in the sent text, [srcStart, srcEnd) in the source. */
data class Word(val sentStart: Int, val sentEnd: Int, val srcStart: Int, val srcEnd: Int, val abbreviated: Boolean)

/** A paragraph exactly as it will be sent. */
class RenderedText(private val mapped: MappedText, abbreviated: List<IntRange>) {
    val sent: String get() = mapped.text

    val words: List<Word> = buildList {
        var i = 0
        while (i < sent.length) {
            var end = sent.indexOf(' ', i)
            if (end < 0) end = sent.length
            val short = abbreviated.any { it.first < end && it.last >= i }
            add(Word(i, end, mapped.srcStart[i], mapped.srcEnd[end - 1], short))
            i = end + 1
        }
    }

    fun srcStart(i: Int) = mapped.srcStart[i]
    fun srcEnd(i: Int) = mapped.srcEnd[i]

    /** Index of the first sent character that covers or follows source offset [pos]; sent.length if none. */
    fun indexAt(pos: Int): Int {
        for (i in sent.indices) if (sent[i] != ' ' && mapped.srcEnd[i] > pos) return i
        return sent.length
    }

    /** The word containing sent index [i], or the one before it if [i] is a space. */
    fun wordAt(i: Int): Word? = words.lastOrNull { it.sentStart <= i }
}
