package kz4ap.morse.core

import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs the importers over a folder of real books: gradlew :core:test -PepubDir=... Prints a summary. */
class RealBooksTest {
    @Test
    fun importsRealTextFiles() {
        val dir = System.getProperty("epubDir").orEmpty()
        assumeTrue(dir.isNotEmpty())
        for (file in File(dir).listFiles { f -> f.name.endsWith("edited.txt") }!!.sorted()) {
            val book = TextImporter.read(file.readBytes(), file.name, false)
            println("=== ${book.title}: ${book.sections.map { it.title }}")
        }
    }

    @Test
    fun importsRealBooks() {
        val dir = System.getProperty("epubDir").orEmpty()
        assumeTrue(dir.isNotEmpty())
        for (file in File(dir).listFiles { f -> f.extension == "epub" }!!.sorted()) {
            val book = EpubImporter.read(file)
            val options = RenderOptions(Abbreviations(emptyList()), CharMap.default(), 0.0)
            val script = BookScript(book.text, book.sections, book.notes, 1, options)
            File(dir, file.nameWithoutExtension + ".out.txt").writeText(script.spokenText(0, book.text.length))
            println("=== ${file.name}: ${book.title} / ${book.author}, ${book.text.length} chars, ${book.sections.size} sections")
            println("  sent: " + book.sections.filter { !it.skip }.map { it.title }.let { if (it.size > 40) it.take(40) + "..." else it })
            println("  skipped: " + book.sections.filter { it.skip }.map { "${it.title} (${it.end - it.start})" })
            for (kind in NoteKind.entries) {
                val notes = book.notes.filter { it.kind == kind }
                println("  $kind ${notes.size}")
                val every = maxOf(1, notes.size / 5)
                notes.filterIndexed { i, _ -> i % every == 0 }.take(5).forEach {
                    println("     ..." + book.text.substring(maxOf(0, it.start - 70), it.end).take(330).replace('\n', '/'))
                }
            }
            val dropped = HashMap<String, Int>()
            val map = CharMap.default()
            splitParagraphs(book.text).forEach { map.normalize(book.text, it.start, it.end, dropped) }
            println("  dropped: " + dropped.map { (k, v) -> "$k ${Character.getName(k.codePointAt(0))} x$v" })
        }
    }
}
