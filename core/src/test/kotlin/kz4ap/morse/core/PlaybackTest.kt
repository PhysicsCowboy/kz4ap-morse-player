package kz4ap.morse.core

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTest {
    private fun script(
        text: String, p: Double = 0.0, sections: List<Section> = emptyList(), notes: List<Note> = emptyList(),
        send: Set<NoteKind> = setOf(NoteKind.FOOTNOTE),
    ) = BookScript(text, sections, notes, 1, RenderOptions(Abbreviations.default(), CharMap.default(), p, sendNotes = send))

    private fun items(s: BookScript, start: Int = 0) = Sequencer(s, start).let { q -> generateSequence { q.next() }.toList() }

    private fun sent(items: List<MorseItem>) = items.joinToString("") { (it.char?.toString() ?: "<BT>") + if (it.gapUnits >= 7) " " else "" }

    @Test
    fun searchIgnoresHowTextIsTypeset() {
        val text = "Café “life” — it’s\nfine.\n\nSkipped life.\n\nWord [life note] after life. CAFE"
        val note = text.indexOf(" [")
        val skipped = text.indexOf("Skipped")
        val last = text.indexOf("Word")
        val search = TextSearch(
            script(
                text, sections = listOf(Section("a", 0, skipped), Section("b", skipped, last, skip = true), Section("c", last, text.length)),
                notes = listOf(Note(note, text.indexOf("]") + 1, NoteKind.CITATION)),
            ),
        )
        fun found(q: String) = search.find(q).map { text.substring(it.start, it.end) }
        assertEquals(listOf("Café", "CAFE"), found("cafe"))
        assertEquals(listOf("“life” — it’s\nfine"), found("\"LIFE\" - it's  fine"))
        assertEquals(2, found("life").size)
        assertEquals(1, found("word after").size)
        assertEquals(emptyList<String>(), found("fine. word"))
        assertEquals(emptyList<String>(), found("l"))
    }

    @Test
    fun countsWordsBackAcrossSkippedSections() {
        val text = "One two.\n\nSkipped words.\n\nThree four five"
        val a = text.indexOf("Skipped")
        val b = text.indexOf("Three")
        val s = script(text, sections = listOf(Section("a", 0, a), Section("b", a, b, skip = true), Section("c", b, text.length)))
        val (p, i) = s.locate(text.indexOf("five") + 2)!!
        fun back(n: Int) = s.wordBefore(p, i, n)?.let { (_, w) -> text.substring(w.srcStart, w.srcEnd) }
        assertEquals(listOf("five", "four", "Three", "two.", "One", null), (0..5).map(::back))
    }

    @Test
    fun parisIsFiftyUnits() {
        assertEquals(50.0, items(script("PARIS")).sumOf { it.units }, 1e-9)
        assertEquals(60.0, 50 * 53.5 * Timing.unitSeconds(53.5), 1e-9)
    }

    @Test
    fun farnsworthKeepsTheOverallSpeed() {
        for ((wpm, characterWpm) in listOf(5.0 to 18.0, 10.0 to 20.0, 19.9 to 20.0, 20.0 to 20.0)) {
            val paris = items(script("PARIS")).sumOf { it.seconds(Timing.unitSeconds(characterWpm), Timing.gapUnitSeconds(wpm, characterWpm)) }
            assertEquals(60.0, paris * wpm, 1e-9)
        }
        // The standard's own formula, for 5/18: ta = (60c - 37.2s) / sc, and a character gap is 3ta/19.
        assertEquals((60 * 18 - 37.2 * 5) / (5 * 18) * 3 / 19, 3 * Timing.gapUnitSeconds(5.0, 18.0), 1e-9)
        assertEquals(Timing.unitSeconds(25.0), Timing.gapUnitSeconds(25.0, 20.0), 1e-12)
    }

    /** Measures marks and gaps in the rendered audio at half amplitude, as an ear or a scope would. */
    @Test
    fun audioHasParisTiming() {
        val rate = 48000
        for ((wpm, characterWpm) in listOf(20.0 to 20.0, 53.1 to 53.1, 60.5 to 60.5, 10.0 to 20.0, 13.0 to 25.0)) {
            val synth = MorseSynth(rate, 600.0, 0.004, 0.5)
            val unit = Timing.unitSeconds(characterWpm)
            val gapUnit = Timing.gapUnitSeconds(wpm, characterWpm)
            val audio = items(script("PARIS PARIS\n\nPARIS")).flatMap { synth.render(it.pattern, it.gapUnits, unit, gapUnit).asIterable() }
            assertEquals(3 * 60 / wpm + 13 * unit + 7 * gapUnit, audio.size.toDouble() / rate, 1.0 / rate)

            // Envelope from the signal and its quarter-period delay (20 samples at 600 Hz).
            val on = audio.indices.map { i ->
                val a = audio[i].toDouble()
                val b = audio.getOrElse(i + 20) { 0 }.toDouble()
                sqrt(a * a + b * b) > 0.25 * Short.MAX_VALUE
            }
            val runs = ArrayList<Pair<Boolean, Int>>()
            for (v in on) if (runs.lastOrNull()?.first == v) runs[runs.size - 1] = v to runs.last().second + 1 else runs += v to 1
            val tolerance = 0.0015 / unit // 1.5 ms, about one tone period
            // Right at the threshold the envelope estimate can flicker for a few samples.
            var i = 1
            while (i < runs.size - 1) {
                if (runs[i].second < 20) {
                    runs[i - 1] = runs[i - 1].first to runs[i - 1].second + runs[i].second + runs[i + 1].second
                    runs.subList(i, i + 2).clear()
                } else i++
            }
            assertEquals("marks", 3 * 14 + 5, runs.count { it.first })
            for ((isOn, n) in runs.drop(1).dropLast(1)) {
                val units = n.toDouble() / rate / unit
                val allowed = if (isOn) listOf(1.0, 3.0) else listOf(1.0, 3 * gapUnit / unit, 7 * gapUnit / unit)
                assertTrue("$wpm/$characterWpm wpm: $isOn $units", allowed.any { abs(it - units) < tolerance })
            }
        }
    }

    @Test
    fun longRunsDoNotDrift() {
        val synth = MorseSynth(48000, 600.0, 0.004, 0.5)
        var samples = 0L
        repeat(10_000) { samples += synth.render("...", 3.0, 1.2 / 57.7).size }
        assertEquals(10_000 * 8 * 1.2 / 57.7 * 48000, samples.toDouble(), 1.0)
    }

    /** Going back over a paragraph break, or rendering afresh, must not redraw the abbreviations. */
    @Test
    fun replayIsIdentical() {
        val text = List(40) { "You and I will see that people have been with you and for the time being." }.joinToString("\n\n")
        val first = sent(items(script(text, 0.5)))
        assertEquals(first, sent(items(script(text, 0.5))))
        val s = script(text, 0.5)
        val all = items(s)
        for (from in listOf(700, 1500, 2300)) {
            val start = s.back(from, 200)
            assertEquals(sent(all.filter { it.srcStart >= start }), sent(items(s, start)))
        }
    }

    @Test
    fun rampsWithNewMaterial() {
        assertEquals(60.01, rampedWpm(60.0, 390.0, 0.01, 6.5), 1e-9)
        assertEquals(60.0, rampedWpm(60.0, 390.0, 0.0, 6.5), 0.0)
    }

    @Test
    fun sequencerSendsBreaksAndSkips() {
        val text = "Hi you.\n\nAnd\n\n\n\nX"
        assertEquals("HI YOU. <BT> AND <BT> <BT> <BT> X ", sent(items(script(text))))
        assertEquals("HI U. <BT> ES <BT> <BT> <BT> X ", sent(items(script(text, 1.0))))
        assertEquals("OU. <BT> AND <BT> <BT> <BT> X ", sent(items(script(text), 4)))
        val sections = listOf(Section("a", 0, 9), Section("b", 9, 16, skip = true), Section("c", 16, text.length))
        assertEquals("HI YOU. <BT> <BT> <BT> X ", sent(items(script(text, sections = sections))))
        assertEquals("X ", sent(items(script(text, sections = sections), 10)))
        // A scene break has nothing to send, and must not stop playback.
        assertEquals("A <BT> B ", sent(items(script("a\n\n* * *\n\nb"))))
    }

    @Test
    fun resumesOnTheExactLetter() {
        val text = "He will go."
        assertEquals("LL GO. ", sent(items(script(text), 5)))
        // WL stands for the whole word, so its letters are told apart by their index.
        val s = script(text, 1.0)
        assertEquals("HE WL GO. ", sent(items(s)))
        fun from(pos: Int, index: Int) = Sequencer(s, pos, index).let { q -> sent(generateSequence { q.next() }.toList()) }
        assertEquals("L GO. ", from(3, 4))
        assertEquals("WL GO. ", from(3, 3))
        // An index left over from different settings is ignored.
        assertEquals("GO. ", from(8, 4))
    }

    @Test
    fun notesCanBeSentOrNot() {
        val text = "One. [Two] Three."
        val notes = listOf(Note(4, 10, NoteKind.CITATION))
        assertEquals("ONE. THREE. ", sent(items(script(text, notes = notes))))
        assertEquals("ONE. (TWO) THREE. ", sent(items(script(text, notes = notes, send = setOf(NoteKind.CITATION)))))
        assertEquals("One. Three.", script(text, notes = notes).spokenText(0, text.length))
        // A place inside a note that is switched off resumes just after it.
        assertEquals("THREE. ", sent(items(script(text, notes = notes), 6)))
    }

    @Test
    fun unsentNotesCanBeMarked() {
        val text = "One. [Two] Three. [Four]"
        val notes = listOf(Note(4, 10, NoteKind.COMMENT), Note(17, 24, NoteKind.CITATION))
        val options = RenderOptions(Abbreviations.default(), CharMap.default(), 0.0, noteMarks = mapOf(NoteKind.COMMENT to "FN"))
        val s = BookScript(text, emptyList(), notes, 1, options)
        assertEquals("ONE. FN THREE. ", sent(items(s)))
        // The mark stands for the whole note, so the display and the place both know which one it is.
        val mark = s.wordAt(6)!!
        assertEquals(4 to 10, mark.srcStart to mark.srcEnd)
        assertEquals("One. Three.", s.spokenText(0, text.length))
    }

    @Test
    fun backGoesToAWordStart() {
        val text = "The quick brown fox.\n\nJumps over"
        val s = script(text)
        fun wordAt(pos: Int) = s.wordAt(pos)!!.let { text.substring(it.srcStart, it.srcEnd) }
        val over = text.indexOf("over")
        assertEquals("Jumps", wordAt(s.back(over, 3)))
        assertEquals("fox.", wordAt(s.back(over, 8)))
        assertEquals("quick", wordAt(s.back(over, 20)))
        assertEquals(0, s.back(over, 500))
        assertEquals(0, s.back(0, 10))
        assertEquals("over", wordAt(s.back(text.length, 2)))
        // Every press moves, whatever the starting point and size.
        for (pos in 1 until text.length) for (n in 1..12) {
            val start = s.wordAt(pos)?.srcStart ?: continue
            if (start > 0) assertTrue("$pos $n", s.back(start, n) < start)
        }
        assertEquals("fox.", wordAt(s.forward(0, 12)))
        assertEquals("Jumps", wordAt(s.forward(0, 18)))
        assertEquals("Jumps", wordAt(s.forward(text.indexOf("fox"), 2)))
    }

    @Test
    fun doubleTapIsNotTheSameAsGoingBackQuickly() {
        fun steps(vararg times: Long) = TapCounter().let { c -> times.map { c.press(it, 400) } }
        assertEquals(listOf(1, 0), steps(0, 300))
        assertEquals(listOf(1, 1, 1), steps(0, 500, 1000))
        assertEquals(listOf(1, 0, 2, 1, 1), steps(0, 200, 400, 600, 800))
        assertEquals(listOf(1, 0, 1, 0), steps(0, 300, 5000, 5300))
    }

    @Test
    fun endOfBook() {
        val s = script("End")
        assertNull(Sequencer(s, 3).next())
        assertNull(s.wordAt(3))
        assertEquals(0, s.back(3, 1))
    }
}
