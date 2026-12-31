package kz4ap.morse.core

/**
 * One character to send: its marks, then [gapUnits] of silence.
 * [char] is null for a paragraph-break BT, whose source span is the empty start of the next paragraph.
 */
class MorseItem(
    val pattern: String,
    val char: Char?,
    val gapUnits: Double,
    val paragraph: Int,
    val sentIndex: Int,
    val srcStart: Int,
    val srcEnd: Int,
) {
    /** Total length in dit units, including the trailing gap. */
    val units: Double get() = Timing.patternUnits(pattern) + gapUnits

    fun seconds(unitSeconds: Double, gapUnitSeconds: Double): Double = Timing.patternUnits(pattern) * unitSeconds + gapUnits * gapUnitSeconds
}

/** Standard (PARIS) timing. "PARIS" plus its word space is 50 units, so one unit is 1.2/wpm seconds. */
object Timing {
    const val ELEMENT_GAP = 1.0
    const val CHARACTER_GAP = 3.0
    const val WORD_GAP = 7.0

    fun unitSeconds(wpm: Double): Double = 1.2 / wpm

    /**
     * Farnsworth timing by the ARRL standard (QEX, April 1990): characters at [characterWpm], with the gaps
     * between characters and words stretched so that PARIS still takes 60/[wpm] seconds. PARIS has 31 units inside
     * its characters and 19 in the gaps. This is the length of one of those 19; without Farnsworth it is an ordinary unit.
     */
    fun gapUnitSeconds(wpm: Double, characterWpm: Double): Double =
        if (characterWpm <= wpm) unitSeconds(wpm) else (60 / wpm - 31 * unitSeconds(characterWpm)) / 19

    fun patternUnits(pattern: String): Double =
        pattern.sumOf { if (it == '-') 3.0 else 1.0 } + (pattern.length - 1) * ELEMENT_GAP
}

/** Speed after [seconds] more of new material, rising linearly by [step] wpm every [minutes]. */
fun rampedWpm(wpm: Double, seconds: Double, step: Double, minutes: Double): Double =
    if (step == 0.0 || minutes <= 0.0) wpm else (wpm + step * seconds / 60.0 / minutes).coerceIn(MIN_WPM, MAX_WPM)

const val MIN_WPM = 5.0
const val MAX_WPM = 150.0

/**
 * Walks a book from [start] and yields what to send, one character at a time. All the letters of an
 * abbreviation share one source offset; [sentIndex] says which of them to begin with.
 */
class Sequencer(private val script: BookScript, start: Int, sentIndex: Int = -1) {
    private var paragraph: Int
    private var index: Int
    private var breaksLeft = 0

    init {
        val at = script.locate(start)
        paragraph = at?.first ?: script.paragraphs.size
        index = when {
            at == null -> 0
            script.render(at.first).let { sentIndex in it.sent.indices && it.sent[sentIndex] != ' ' && it.srcStart(sentIndex) == start } -> sentIndex
            else -> at.second
        }
    }

    fun next(): MorseItem? {
        if (paragraph >= script.paragraphs.size) return null
        if (breaksLeft > 0) {
            breaksLeft--
            val at = script.paragraphs[paragraph].start
            val gap = Timing.WORD_GAP + if (breaksLeft == 0) script.options.extraBreakUnits else 0.0
            return MorseItem(MorseCode.BT, null, gap, paragraph, 0, at, at)
        }
        val r = script.render(paragraph)
        val i = index
        val p = paragraph
        val c = r.sent[i]
        val gap = if (i + 1 < r.sent.length && r.sent[i + 1] != ' ') Timing.CHARACTER_GAP else Timing.WORD_GAP
        index = if (i + 1 < r.sent.length && r.sent[i + 1] == ' ') i + 2 else i + 1
        if (index >= r.sent.length) advanceParagraph()
        return MorseItem(MorseCode.pattern(c)!!, c, gap, p, i, r.srcStart(i), r.srcEnd(i))
    }

    private fun advanceParagraph() {
        paragraph = script.nextPlayable(paragraph + 1) ?: script.paragraphs.size
        index = 0
        if (paragraph < script.paragraphs.size && script.options.paragraphBreaks) {
            breaksLeft = script.paragraphs[paragraph].blankLinesBefore.coerceIn(1, 3)
        }
    }
}

/**
 * Tells a double tap from going back several times quickly. The first tap acts at once. The second
 * is held: if no third follows within the window it was a double tap; if one does, both count as
 * ordinary presses.
 */
class TapCounter {
    private var last = Long.MIN_VALUE / 2
    private var run = 0

    /** How many steps back to take now. 0 means wait [window] ms and, if nothing else is pressed, treat it as a double tap. */
    fun press(now: Long, window: Long): Int {
        run = if (now - last <= window) run + 1 else 1
        last = now
        return when (run) {
            2 -> 0
            3 -> 2
            else -> 1
        }
    }

    fun reset() {
        run = 0
        last = Long.MIN_VALUE / 2
    }
}
