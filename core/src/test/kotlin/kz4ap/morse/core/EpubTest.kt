package kz4ap.morse.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class EpubTest {
    /** A minimal EPUB whose files are named by [bodies]' keys and read in that order. */
    private fun read(vararg bodies: Pair<String, String>): BookText {
        val file = File.createTempFile("test", ".epub")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                fun put(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                }
                put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""")
                put(
                    "b.opf",
                    "<package><metadata><title>T</title><dc:language>it-IT</dc:language></metadata><manifest>" +
                        bodies.joinToString("") { (n, _) -> """<item id="$n" href="$n.html" media-type="application/xhtml+xml"/>""" } +
                        "</manifest><spine>" + bodies.joinToString("") { (n, _) -> """<itemref idref="$n"/>""" } + "</spine></package>",
                )
                for ((n, body) in bodies) put("$n.html", "<html><body>$body</body></html>")
            }
            return EpubImporter.read(file)
        } finally {
            file.delete()
        }
    }

    private fun notesOf(book: BookText) = book.notes.map { book.text.substring(maxOf(0, it.start - 4), it.end) }

    @Test
    fun numberedNotesWithoutLinksAreMatchedByChapter() {
        val one = "one" to "<h1>1</h1><p>Alpha.¹ 10<sup>2</sup> times, 5 m² each. Beta.<small><sup>2</sup></small> End.</p>"
        val two = "two" to "<h1>2</h1><p>Gamma.<sup>1</sup> End.</p>"
        val notes = "<p>NOTES</p><p>1 • First</p><p>1. Note A.</p><p>2. Note B.</p><p>More of B.</p>"
        // The last note of a chapter does not swallow the next chapter's heading.
        assertEquals(
            listOf("pha. [Note A.]", "eta. [Note B.]", "mma. [Note C.]"),
            notesOf(read(one, two, "n" to "$notes<p>2 • Second</p><p>1. Note C.</p>")).map { it.replace(" More of B.", "") },
        )
        // A chapter whose numbers do not add up is left alone, and so is everything if a chapter is missing.
        assertEquals(listOf("mma. [Note C.]"), notesOf(read(one, two, "n" to "<p>Notes</p><p>1. Note A.</p><p>1. Note C.</p>")))
        assertEquals(emptyList<String>(), notesOf(read(one, two, "n" to notes)))
    }

    @Test
    fun theLanguageTagIsRead() = assertEquals("it-IT", read("one" to "<p>Ciao.</p>").languageTag)

    /** What is sent of a one-chapter book, with every kind of note switched on. */
    private fun sentText(book: BookText) = BookScript(
        book.text, emptyList(), book.notes, 1,
        RenderOptions(Abbreviations(emptyList()), CharMap.default(), 0.0, sendNotes = NoteKind.entries.toSet()),
    ).let { s -> s.paragraphs.indices.joinToString(" | ") { s.render(it).sent } }

    @Test
    fun notesAtTheEndOfAChapterMoveIntoTheText() {
        val end = "<p>Next.</p>"
        // Numbers only.
        assertEquals(
            "TITLE | ALPHA. (NOTE A.) BETA. (NOTE B.) | NEXT.",
            sentText(read("one" to "<h1>Title</h1><p>Alpha.<sup>1</sup> Beta.<sup>2</sup></p>$end<h3>Notes</h3><p>1. Note A.</p><p>2. Note B.</p>")),
        )
        // Links from the text, without superscript markup.
        assertEquals(
            "TITLE | ALPHA. (NOTE A.) BETA. | NEXT.",
            sentText(read("one" to """<h1>Title</h1><p>Alpha.<a href="#n1">[1]</a> Beta.</p>$end<h3>Notes</h3><p id="n1">1. Note A.</p>""")),
        )
        // Links only from the note back to a phrase.
        assertEquals(
            "TITLE | ALPHA IS FIRST. (NOTE A.) BETA. | NEXT.",
            sentText(read("one" to """<h1>Title</h1><p>Alpha <span id="p">is</span> first. Beta.</p>$end<h3>Notes</h3><p><a href="#p">is first:</a> Note A.</p>""")),
        )
    }

    @Test
    fun superscriptsThatAreNotNotes() {
        assertEquals("T | 10(4) AND 5 1/2 AND THE 19TH.", sentText(read("one" to "<h1>T</h1><p>10<sup>4</sup> and 5<sup>1</sup>/<sub>2</sub> and the 19<sup>th</sup>.</p>")))
    }
}
