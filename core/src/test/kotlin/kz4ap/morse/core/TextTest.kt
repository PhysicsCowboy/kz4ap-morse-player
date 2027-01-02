package kz4ap.morse.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    private val map = CharMap.default()
    private fun norm(s: String) = map.normalize(s).text

    @Test
    fun defaultFilesAreUsable() {
        val list = Abbreviations.default().entries
        assertEquals(201, list.size)
        assertEquals("ES", list.single { it.phrase == "AND" }.short)
        // The app substitutes in one pass, so no abbreviation may itself be a phrase to abbreviate.
        val phrases = list.map { it.phrase }.toSet()
        assertEquals(emptyList<String>(), list.map { it.short }.filter { it in phrases })
        for ((_, v) in map.entries) assertTrue(v, v.uppercase().all { it == ' ' || MorseCode.canSend(it) })
    }

    @Test
    fun charactersFromTheOldScripts() {
        assertEquals("\"DON'T,\" HE SAID - TWICE...", norm("“Don’t,” he said — twice…"))
        assertEquals("GOEDEL AE OE UEBER AESIR", norm("Gödel ä ö über Æsir"))
        assertEquals("CAFE CORTES FACADE", norm("café Cortés façade"))
        assertEquals("5 0/0 OF GBP 3 1/2", norm("5% of £3½"))
        assertEquals("WELL... YES", norm("well . . . yes"))
        assertEquals("WELL... YES", norm("well\u00A0.\u00A0.\u00A0. yes"))
        assertEquals("AT ES T", norm("AT & T"))
        assertEquals("(SIC)", norm("[sic]"))
        assertEquals("NR 1", norm("#1"))
    }

    @Test
    fun charactersNobodyListed() {
        assertEquals("DVORAK LODZ ISTANBUL", norm("Dvořák Łódź İstanbul"))
        assertEquals("E", norm("e\u0327")) // letter plus combining cedilla
        assertEquals("FILE OFFICE", norm("ﬁle oﬃce"))
        assertEquals("ABC 12", norm("ＡＢＣ １２"))
        assertEquals("7/8 X", norm("⅞ 𝑥"))
        assertEquals("THE ALPHA PARTICLE", norm("the α particle"))
        assertEquals("LOGOS", norm("λόγος"))
        assertEquals("PRAVDA", norm("Правда"))
        assertEquals("ABC", norm("a\u200Bb\u00ADc"))
        val dropped = HashMap<String, Int>()
        assertEquals("OK DONE", map.normalize("ok 👍 中 done", dropped = dropped).text)
        assertEquals(mapOf("👍" to 1, "中" to 1), dropped)
    }

    @Test
    fun fractionsAndSuperscripts() {
        assertEquals("29 1/2 29 2/3 29 7/8", norm("29½ 29⅔ 29⅞"))
        assertEquals("(1/2) 3/4", norm("(½) ¾"))
        assertEquals("1/2 3/4", norm("1/2 3/4"))
        assertEquals("M(2) 10(4) 10(12) 10(-3)", norm("m² 10⁴ 10¹² 10⁻³"))
        assertEquals("H2O", norm("H₂O"))
        assertEquals("WORD.(23) THE 19TH", norm("word.²³ the 19ᵗʰ"))
        for (c in "¼½¾⅐⅑⅒⅓⅔⅕⅖⅗⅘⅙⅚⅛⅜⅝⅞↉") assertTrue("$c", Regex("5 \\d/\\d+").matches(norm("5$c")))
    }

    @Test
    fun oneEntryServesBothCases() {
        assertEquals("E E A A NG", norm("É é Å å ŋ"))
        assertEquals("EH EH", CharMap(mapOf("É" to "eh")).normalize("É é").text)
        assertEquals("EH E", CharMap(mapOf("é" to "eh", "É" to "e")).normalize("é É").text)
    }

    @Test
    fun everyCharacterKeepsItsOrigin() {
        val s = "A… “b” ½ ﬁ"
        val t = map.normalize(s)
        assertEquals("A... \"B\" 1/2 FI", t.text)
        for (i in 1..3) assertEquals("…", s.substring(t.srcStart[i], t.srcEnd[i]))
        assertEquals("ﬁ", s.substring(t.srcStart[t.text.length - 1], t.srcEnd[t.text.length - 1]))
    }

    @Test
    fun charMapRoundTrips() {
        assertEquals(map.entries, CharMap.parse(map.format()).entries)
        val a = Abbreviations(listOf(Abbreviation("AND", "ES", 0.25), Abbreviation("SEE YOU", "CU")))
        assertEquals(a.entries, Abbreviations.parse(a.format()).entries)
    }

    private fun abbreviate(s: String, p: Double, seed: Long = 1) =
        Abbreviations.default().render(map.normalize(s), p, seed).sent

    @Test
    fun abbreviatesWholeWordsLongestFirst() {
        assertEquals("U ES I, CUAGN SAND", abbreviate("You and I, see you again sand", 1.0))
        assertEquals("GB OM TTS UR", abbreviate("Good-bye old man, that’s you’re".replace(",", ""), 1.0))
        assertEquals("YOU AND I", abbreviate("you and i", 0.0))
    }

    @Test
    fun abbreviationIsRandomButRepeatable() {
        val s = "and ".repeat(20_000)
        val half = abbreviate(s, 0.5)
        assertEquals(half, abbreviate(s, 0.5))
        assertTrue(half != abbreviate(s, 0.5, seed = 2))
        // 20 000 draws: the standard deviation of the fraction is 0.0035.
        assertEquals(0.5, half.split(' ').count { it == "ES" } / 20_000.0, 0.018)
        // Raising the probability only adds substitutions.
        val more = abbreviate(s, 0.7).split(' ')
        half.split(' ').forEachIndexed { i, w -> if (w == "ES") assertEquals("ES", more[i]) }
    }

    @Test
    fun entryProbabilityOverridesTheGlobalOne() {
        val a = Abbreviations.parse("AND\tES\t1\nYOU\tU\t0")
        assertEquals("ES YOU", a.render(map.normalize("and you"), 0.5, 1).sent)
        assertNull(Abbreviations.entry("AND", ""))
        assertNull(Abbreviations.entry("AND", "中"))
        assertNotNull(Abbreviations.entry(" see  you ", "cu"))
    }

    @Test
    fun paragraphs() {
        val t = "One\ntwo\n\nThree\n\n\n\nFour\n"
        assertEquals(
            listOf("One\ntwo" to 0, "Three" to 1, "Four" to 3),
            splitParagraphs(t).map { t.substring(it.start, it.end) to it.blankLinesBefore },
        )
    }

    @Test
    fun textFiles() {
        assertEquals("café", TextImporter.decode("café".toByteArray(charset("windows-1252"))))
        assertEquals("café", TextImporter.decode("\uFEFFcafé".toByteArray()))
        assertEquals("A Sample Title", TextImporter.titleFromFileName("A_Sample_Title_edited.txt_reformatted.txt"))
        assertEquals(
            "An information age.\n\nIt was a well-known fact of information.",
            TextImporter.reflow("An infor-\nmation age.\nIt was a well-\nknown fact\nof information."),
        )
    }

    @Test
    fun languageTags() {
        assertEquals(listOf("it", "en", "en", "de", "de", "fil"), listOf("it-IT", " en_US ", "eng", "ger", "deu", "fil").map(::languageOf))
        assertEquals(listOf("", "", "", ""), listOf("", "und", "English", "qq").map(::languageOf))
        assertEquals(languageOf("he"), languageOf("iw"))
    }

    @Test
    fun theTextDecidesTheLanguageUnlessItIsShort() {
        assertEquals("it", bookLanguage("en", "it", 10_000))
        assertEquals("en", bookLanguage("en-GB", "it", 400))
        assertEquals("it", bookLanguage("", "it", 400))
        assertEquals("fr", bookLanguage("fr", "", 10_000))
        assertEquals("", bookLanguage("und", "", 10_000))
    }
}
