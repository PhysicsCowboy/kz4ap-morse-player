package kz4ap.morse.core

import java.text.Normalizer
import java.util.Locale

/**
 * Text in the form it is sent, with each character's origin: character i of [text] came from
 * source offsets [srcStart]`[i]` until [srcEnd]`[i]`.
 */
class MappedText(val text: String, val srcStart: IntArray, val srcEnd: IntArray) {
    internal class Builder {
        val text = StringBuilder()
        private var starts = IntArray(256)
        private var ends = IntArray(256)

        fun add(c: Char, start: Int, end: Int) {
            if (c == ' ' && (text.isEmpty() || text.last() == ' ')) return
            if (text.length == starts.size) {
                starts = starts.copyOf(starts.size * 2)
                ends = ends.copyOf(ends.size * 2)
            }
            starts[text.length] = start
            ends[text.length] = end
            text.append(c)
        }

        fun removeLast() = text.setLength(text.length - 1)

        fun build(): MappedText {
            if (text.isNotEmpty() && text.last() == ' ') text.setLength(text.length - 1)
            return MappedText(text.toString(), starts.copyOf(text.length), ends.copyOf(text.length))
        }
    }
}

/** User-editable character substitutions plus the built-in fallbacks for everything else. */
class CharMap(val entries: Map<String, String>) {
    private val single = HashMap<String, String>()
    private val sequences: List<Pair<String, String>>

    init {
        val multi = ArrayList<Pair<String, String>>()
        for ((key, value) in entries) {
            val k = Normalizer.normalize(key, Normalizer.Form.NFC)
            if (k.codePointCount(0, k.length) == 1) single[k] = value else multi += k to value
        }
        sequences = multi.sortedByDescending { it.first.length }
    }

    /**
     * Converts source[from, to) to sendable uppercase text. Characters with no Morse equivalent and
     * no substitution are left out and counted in [dropped], keyed by the character. Text inside the
     * [hidden] notes is passed over, or replaced by a word from [marks] if their kind has one there.
     */
    fun normalize(
        source: String,
        from: Int = 0,
        to: Int = source.length,
        dropped: MutableMap<String, Int>? = null,
        hidden: List<Note> = emptyList(),
        marks: Map<NoteKind, String> = emptyMap(),
    ): MappedText {
        val first = MappedText.Builder()
        var i = from
        var note = 0
        while (i < to) {
            if (note < hidden.size && i >= hidden[note].start) {
                val n = hidden[note++]
                marks[n.kind]?.let { mark -> " $mark".forEach { first.add(it, n.start, n.end) } }
                i = maxOf(i, n.end)
                continue
            }
            var end = i + Character.charCount(source.codePointAt(i))
            // Keep combining accents with their base letter.
            while (end < to && isCombining(source.codePointAt(end))) {
                end += Character.charCount(source.codePointAt(end))
            }
            convertCluster(source, i, end, first, dropped)
            i = end
        }
        return applySequences(first.build())
    }

    /** An entry for a letter also serves its other case, unless that is listed too. */
    private fun listed(c: String): String? =
        single[c] ?: if (c[0] < '\u0080') null else single[c.uppercase(Locale.ROOT)] ?: single[c.lowercase(Locale.ROOT)]

    private fun convertCluster(
        source: String, start: Int, end: Int, out: MappedText.Builder, dropped: MutableMap<String, Int>?,
    ) {
        fun emit(s: String) = s.uppercase(Locale.ROOT).forEach { out.add(it, start, end) }

        val cluster = Normalizer.normalize(source.substring(start, end), Normalizer.Form.NFC)
        val cp = cluster.codePointAt(0)
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) return emit(" ")

        val inGreekWord = isGreek(cp) &&
            ((start > 0 && isGreek(source.codePointBefore(start))) ||
                (end < source.length && isGreek(source.codePointAt(end))))
        if (!inGreekWord) listed(cluster)?.let {
            var s = it
            // "29½" needs a space before the fraction, "(½)" does not.
            if (s.startsWith(' ') && out.text.lastOrNull()?.isLetterOrDigit() != true) s = s.trimStart()
            if (s.startsWith('(') && s.endsWith(')') && start > 0 && isSuperscript(cp) &&
                isSuperscript(source.codePointBefore(start)) && out.text.endsWith(")")
            ) {
                out.removeLast()
                s = s.drop(1)
            }
            return emit(s)
        }
        if (cluster.length == 1 && MorseCode.canSend(cluster[0].uppercaseChar())) return emit(cluster)

        // Decompose: accents fall away, ligatures and full-width forms become plain letters.
        val parts = StringBuilder()
        var unknown = false
        val decomposed = Normalizer.normalize(cluster, Normalizer.Form.NFKD)
        var i = 0
        while (i < decomposed.length) {
            val p = decomposed.codePointAt(i)
            i += Character.charCount(p)
            if (isCombining(p) || Character.getType(p) == Character.FORMAT.toInt() || Character.isISOControl(p)) continue
            val s = String(Character.toChars(p))
            val replacement = when {
                Character.isSpaceChar(p) -> " "
                !inGreekWord && listed(s) != null -> listed(s)
                s.length == 1 && MorseCode.canSend(s[0].uppercaseChar()) -> s
                else -> Transliteration.of(p)
            }
            if (replacement == null) unknown = true else parts.append(replacement)
        }
        if (unknown && dropped != null) dropped.merge(cluster, 1, Int::plus)
        emit(parts.toString())
    }

    private fun applySequences(t: MappedText): MappedText {
        if (sequences.none { t.text.contains(it.first, ignoreCase = true) }) return t
        val out = MappedText.Builder()
        var i = 0
        while (i < t.text.length) {
            val hit = sequences.firstOrNull { t.text.startsWith(it.first, i, ignoreCase = true) }
            if (hit == null) {
                out.add(t.text[i], t.srcStart[i], t.srcEnd[i])
                i++
            } else {
                val last = i + hit.first.length - 1
                hit.second.uppercase(Locale.ROOT).forEach { out.add(it, t.srcStart[i], t.srcEnd[last]) }
                i = last + 1
            }
        }
        return out.build()
    }

    fun format(): String = buildString {
        append(HEADER)
        for ((k, v) in entries) {
            val key = if (k.startsWith("#") || k.isBlank()) "U+%04X".format(k.codePointAt(0)) else k
            append(key).append('\t').append(v).append('\n')
        }
    }

    companion object {
        private const val HEADER =
            "# Character substitutions: text <TAB> replacement. An empty replacement drops the text.\n" +
                "# A key may be written U+XXXX (needed for '#').\n"
        private val CODE_POINT = Regex("""[Uu]\+([0-9A-Fa-f]{4,6})""")

        fun parse(text: String): CharMap {
            val map = LinkedHashMap<String, String>()
            for (raw in text.removePrefix("\uFEFF").lineSequence()) {
                val line = raw.trimEnd('\r')
                if (line.isEmpty() || line.startsWith("#")) continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                parseKey(line.substring(0, tab))?.let { map[it] = line.substring(tab + 1) }
            }
            return CharMap(map)
        }

        /** The text a typed key stands for, or null if it is empty or not a valid code point. */
        fun parseKey(key: String): String? {
            val match = CODE_POINT.matchEntire(key) ?: return key.ifEmpty { null }
            val cp = match.groupValues[1].toInt(16)
            return if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null
        }

        fun default(): CharMap = parse(resourceText("charmap.txt"))

        internal fun isCombining(cp: Int) = when (Character.getType(cp).toByte()) {
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
            else -> false
        }

        private fun isSuperscript(cp: Int) = cp == 0xB9 || cp == 0xB2 || cp == 0xB3 || cp in 0x2070..0x207F

        private fun isGreek(cp: Int) = Character.isLetter(cp) && (cp in 0x370..0x3FF || cp in 0x1F00..0x1FFF)
    }
}

/** Last-resort letter-by-letter transliteration for Greek and Cyrillic words. */
internal object Transliteration {
    private val table: Map<Char, String> = buildMap {
        fun add(letters: String, latin: String) =
            letters.toList().zip(latin.split(' ')).forEach { (c, s) -> put(c, if (s == "~") "" else s) }
        add("αβγδεζηθικλμνξοπρσςτυφχψω", "A V G D E Z I TH I K L M N X O P R S S T Y F CH PS O")
        add(
            "абвгдежзийклмнопрстуфхцчшщъыьэюяєіґ",
            "A B V G D E ZH Z I I K L M N O P R S T U F KH TS CH SH SHCH ~ Y ~ E YU YA YE I G",
        )
    }

    fun of(cp: Int): String? =
        if (cp > 0xFFFF) null else table[cp.toChar().lowercaseChar()]
}

internal fun resourceText(name: String): String =
    CharMap::class.java.getResourceAsStream("/kz4ap/morse/core/$name")!!
        .use { it.readBytes().toString(Charsets.UTF_8) }
