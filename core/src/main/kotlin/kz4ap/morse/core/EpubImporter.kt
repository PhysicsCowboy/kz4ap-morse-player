package kz4ap.morse.core

import java.io.File
import java.net.URLDecoder
import java.text.Normalizer
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

class ImportException(message: String) : Exception(message)

/**
 * Reads an EPUB into a [BookText], doing the clean-up that used to be done by hand:
 * sections come from the table of contents (with front and back matter marked to skip), notes move to
 * where they are referenced, and repeated site stamps disappear.
 */
object EpubImporter {
    fun read(file: File): BookText = ZipFile(file).use { zip -> Reader(zip).read() }

    private class Toc(val path: String, val fragment: String?, val title: String)

    private class Block(val text: String, val heading: Boolean, val ids: List<String>, val afterRule: Boolean)

    private class Chapter(val path: String, val doc: Document, var blocks: List<Block> = emptyList())

    private class Reader(private val zip: ZipFile) {
        private val names = zip.entries().asSequence().map { it.name }.toList()

        fun read(): BookText {
            checkNotEncrypted()
            val opfPath = packageXml("META-INF/container.xml")
                ?.selectFirst("rootfile[full-path]")?.attr("full-path")
                ?: names.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
                ?: throw ImportException("This is not a valid EPUB: it has no package file.")
            val opf = packageXml(opfPath) ?: throw ImportException("This EPUB's package file is missing.")
            val manifest = opf.select("manifest > item").associateBy { it.attr("id") }
            val spine = opf.select("spine > itemref").mapNotNull { manifest[it.attr("idref")] }
            val chapters = spine.mapNotNull { item ->
                val path = resolve(opfPath, item.attr("href")).first
                // The navigation document repeats the table of contents.
                if ("nav" in item.attr("properties").split(' ')) null
                else xml(path)?.let { Chapter(path, it) }
            }
            if (chapters.isEmpty()) throw ImportException("This EPUB has no readable text.")

            stripMarkers(chapters)
            markNotes(chapters)
            chapters.forEach { it.blocks = Blocks().of(it.doc) }
            val stamps = repeatedStamps(chapters)
            val title = opf.selectFirst("metadata title")?.text().orEmpty()
            val author = opf.select("metadata creator").joinToString(", ") { it.text() }
            val language = opf.selectFirst("metadata language")?.text().orEmpty()
            return assemble(chapters, toc(opfPath, manifest.values), stamps, title.ifBlank { "Untitled" }, author, language)
        }

        private fun stripMarkers(chapters: List<Chapter>) {
            for (c in chapters) for (e in c.doc.allElements) for (n in e.textNodes()) {
                if (n.wholeText.any { it in MARK_HERE..MARK_END }) n.text(n.wholeText.filter { it !in MARK_HERE..MARK_END })
            }
        }

        private fun checkNotEncrypted() {
            val encryption = packageXml("META-INF/encryption.xml") ?: return
            // Obfuscated fonts are listed here too and do not matter.
            val locked = encryption.getElementsByTag("*").any {
                it.tagName() == "CipherReference" &&
                    Regex("""\.x?html?$""", RegexOption.IGNORE_CASE).containsMatchIn(it.attr("URI"))
            }
            if (locked) throw ImportException("This EPUB is copy-protected (DRM), so its text cannot be read.")
        }

        private fun xml(path: String): Document? {
            val entry = zip.getEntry(path)
                ?: names.firstOrNull { it.equals(path, ignoreCase = true) }?.let(zip::getEntry)
                ?: return null
            return zip.getInputStream(entry).use { Jsoup.parse(it, null, "", Parser.xmlParser()) }
        }

        /** For the package files, where any element may or may not carry a namespace prefix. */
        private fun packageXml(path: String): Document? = xml(path)?.also { doc ->
            doc.allElements.forEach { if (':' in it.tagName()) it.tagName(it.tagName().substringAfter(':')) }
        }

        /** (path inside the archive, fragment) for a link found in [base]. */
        private fun resolve(base: String, href: String): Pair<String, String?> {
            val fragment = href.substringAfter('#', "").ifEmpty { null }
            val raw = href.substringBefore('#')
            if (raw.isEmpty()) return base to fragment
            val decoded = runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
            val parts = ArrayList(base.split('/').dropLast(1))
            for (p in decoded.split('/')) when (p) {
                "", "." -> {}
                ".." -> parts.removeLastOrNull()
                else -> parts += p
            }
            return parts.joinToString("/") to fragment
        }

        private fun toc(opfPath: String, items: Collection<Element>): List<Toc> {
            fun entry(base: String, href: String, title: String): Toc? {
                val (path, fragment) = resolve(base, href)
                val clean = title.replace(Regex("[\\s|]+"), " ").trim()
                return if (href.isBlank() || clean.isEmpty()) null else Toc(path, fragment, clean)
            }
            items.firstOrNull { "nav" in it.attr("properties").split(' ') }?.let { item ->
                val path = resolve(opfPath, item.attr("href")).first
                val navs = xml(path)?.select("nav").orEmpty()
                val nav = navs.firstOrNull { "toc" in it.attr("epub:type").split(' ') } ?: navs.firstOrNull()
                val found = nav?.select("a[href]").orEmpty().mapNotNull { entry(path, it.attr("href"), it.text()) }
                if (found.isNotEmpty()) return found
            }
            val ncx = items.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" } ?: return emptyList()
            val path = resolve(opfPath, ncx.attr("href")).first
            return packageXml(path)?.select("navPoint").orEmpty().mapNotNull { point ->
                val label = point.selectFirst("> navLabel > text")?.text() ?: return@mapNotNull null
                entry(path, point.selectFirst("> content")?.attr("src").orEmpty(), label)
            }
        }

        private class FoundNote(val text: String, val symbol: Boolean)

        private val notes = ArrayList<FoundNote>()

        /**
         * Finds notes and leaves a marker in the text for each: MARK_HERE where a reference stood, or
         * MARK_NEAR at a phrase that an unmarked endnote points back to.
         */
        private fun markNotes(chapters: List<Chapter>) {
            val order = HashMap<Element, Int>()
            for (c in chapters) c.doc.allElements.forEach { order[it] = order.size }
            val byPath = chapters.associateBy { it.path }
            fun target(chapter: Chapter, link: Element): Element? {
                val (path, id) = resolve(chapter.path, link.attr("href"))
                return id?.let { byPath[path]?.doc?.getElementById(it) }
            }

            val used = HashSet<Element>()
            val here = ArrayList<Pair<Element, FoundNote>>()
            val near = ArrayList<Pair<Element, FoundNote>>()
            val remove = ArrayList<Element>()

            for (chapter in chapters) for (link in chapter.doc.select("a[href*=#]")) {
                val mark = link.text().trim().trim('[', ']', '(', ')')
                if (link.attr("role") == "doc-backlink" || !NOTE_MARK.matches(mark)) continue
                val declared = "noteref" in link.attr("epub:type").split(' ') || link.attr("role") == "doc-noteref"
                val superscript = link.selectFirst("sup") != null || link.parents().any { it.tagName() == "sup" }
                val symbol = mark.first() in NOTE_SYMBOLS
                val body = target(chapter, link)?.let(::noteBody) ?: continue
                if (!declared && !superscript && !symbol && !isPlainReference(link, mark, body)) continue
                // A link to something earlier leads from a note back to its reference.
                if (order.getValue(body) < order.getValue(link) || !used.add(body)) continue
                var text = noteText(body)
                if (text.startsWith(mark) && text.getOrNull(mark.length)?.isLetterOrDigit() == false) text = text.drop(mark.length).trimStart('.', ')', ']', ' ')
                if (text.isNotEmpty()) here += link to FoundNote(text, symbol)
                if (body.ownerDocument() === chapter.doc) remove.add(body)
            }
            for (chapter in chapters) {
                val heading = notesHeading(chapter.doc)
                val isNotes = heading != null || chapter.doc.selectFirst("[role=doc-endnotes], [epub:type~=notes?\\b]") != null ||
                    chapter.doc.select("h1, h2, .h1").any { it.text().trim().equals("notes", ignoreCase = true) }
                if (!isNotes) continue
                // Notes at the end of a chapter point back into the same file.
                val headingAt = heading?.let(order::getValue) ?: Int.MAX_VALUE
                for (link in chapter.doc.select("a[href*=#]")) {
                    if (link.attr("role") == "doc-backlink") continue
                    val anchor = target(chapter, link) ?: continue
                    val body = noteBody(link)
                    val sameFile = anchor.ownerDocument() === chapter.doc
                    if (order.getValue(anchor) > order.getValue(link)) continue
                    if (sameFile && headingAt !in order.getValue(anchor)..order.getValue(link)) continue
                    // Headings and page links are not notes.
                    if (HEADING.matches(body.tagName()) || HEADING.matches(anchor.tagName()) || anchor.tagName() in BLOCK_TAGS) continue
                    if (!used.add(body)) continue
                    val text = noteText(body)
                    if (text.isNotEmpty()) near += anchor to FoundNote(text, false)
                    if (sameFile) remove.add(body)
                }
            }

            here += numberedNotes(chapters, order, remove)

            fun mark(kind: Char, note: FoundNote): TextNode {
                notes += note
                return TextNode("$kind${notes.size - 1}$MARK_END")
            }
            here.forEach { (link, note) -> link.before(mark(MARK_HERE, note)) }
            near.forEach { (anchor, note) -> anchor.before(mark(MARK_NEAR, note)) }
            remove.forEach { it.remove() }
            // A "Notes" heading whose notes have all moved into the text.
            for (c in chapters) {
                val heading = notesHeading(c.doc) ?: continue
                val at = order.getValue(heading)
                val texts = textBlocks(c.doc).filter { it !== heading && heading !in it.parents() && it !in heading.parents() }
                if (texts.isNotEmpty() && texts.none { order.getValue(it) > at }) heading.remove()
            }
            for (c in chapters) {
                // References that led nowhere, notes nothing refers to, and navigation text.
                c.doc.select("a[epub:type~=noteref], a[role=doc-noteref]").forEach { it.remove() }
                here.forEach { (link, _) -> if (link.parent() != null) link.remove() }
                c.doc.select("aside[epub:type*=footnote], [role=doc-footnote]").forEach { it.remove() }
                c.doc.select("a").filter { NOTE_NAVIGATION.matches(it.text().trim()) }.forEach { it.remove() }
            }
        }

        /** The last line of a file that says only "Notes": what follows it are notes, not text. */
        private fun notesHeading(doc: Document): Element? =
            doc.body().select("p, li, div, h1, h2, h3, h4, h5, h6").lastOrNull { NOTES_HEADING.matches(it.text().trim()) }

        private fun textBlocks(doc: Document): List<Element> =
            doc.body().select("p, li, h1, h2, h3, h4, h5, h6").filter { it.hasText() }

        /** A bare or bracketed number inside a paragraph, linked to a note that starts with the same number. */
        private fun isPlainReference(link: Element, mark: String, body: Element): Boolean {
            val around = noteBody(link).text().trim()
            val text = body.text().trim().trimStart('[', '(')
            return !around.startsWith(link.text().trim()) && !HEADING.matches(body.tagName()) &&
                text.startsWith(mark) && text.length > mark.length + 3 && !text[mark.length].isLetterOrDigit()
        }

        private class NumberedNote(val text: StringBuilder, val elements: ArrayList<Element>)

        /**
         * Notes tied to the text only by their numbers, with no links, at the end of a chapter or of
         * the book. Both the references and the notes are split into runs that count up from 1,
         * normally one per chapter. Runs are paired in order, and only if there are equally many; a
         * pair of different lengths is left alone, because a wrong note is worse than none.
         */
        private fun numberedNotes(
            chapters: List<Chapter>, order: Map<Element, Int>, remove: MutableList<Element>,
        ): List<Pair<Element, FoundNote>> {
            val references = ArrayList<ArrayList<Element>>()
            val bodies = ArrayList<ArrayList<NumberedNote>>()
            val atChapterEnd = HashSet<NumberedNote>()
            for (chapter in chapters) {
                val headingAt = notesHeading(chapter.doc)?.let(order::getValue) ?: Int.MAX_VALUE
                isolateSuperscripts(chapter.doc)
                var here = false
                for (sup in chapter.doc.select("sup, span.$SUPERSCRIPT")) {
                    if ((order[sup] ?: order[sup.parent()] ?: 0) > headingAt) continue
                    val number = Normalizer.normalize(sup.text().trim(), Normalizer.Form.NFKC).toIntOrNull() ?: continue
                    if (sup.select("a, span.$SUPERSCRIPT").any { it !== sup } || sup.parents().any { it.tagName() == "a" }) continue
                    // An exponent: 10², m³.
                    val before = (sup.previousSibling() as? TextNode)?.wholeText.orEmpty().takeLastWhile { it.isLetterOrDigit() }
                    if (before.isNotEmpty() && (before.length <= 2 || before.last().isDigit())) continue
                    if (number == 1) references.add(ArrayList())
                    else if (number != (references.lastOrNull()?.size ?: continue) + 1) continue
                    references.last().add(sup)
                    here = true
                }
                // A paragraph without the next number continues the note before it, or is a chapter heading.
                val loose = ArrayList<Element>()
                for (block in textBlocks(chapter.doc)) {
                    if (order.getValue(block) <= headingAt) continue
                    val text = block.text().trim()
                    val match = NUMBERED_NOTE.find(text)
                    val number = match?.groupValues?.get(1)?.toInt()
                    val run = bodies.lastOrNull()
                    if (number != 1 && (run == null || number != run.size + 1)) {
                        loose.add(block)
                        continue
                    }
                    if (number == 1) bodies.add(ArrayList())
                    else run!!.last().let { note ->
                        loose.forEach { note.text.append(' ').append(it.text().trim()) }
                        note.elements.addAll(loose)
                    }
                    loose.clear()
                    val note = NumberedNote(StringBuilder(text.substring(match!!.range.last + 1)), arrayListOf(block))
                    bodies.last().add(note)
                    if (here) atChapterEnd += note
                }
            }
            if (references.size != bodies.size) return emptyList()
            return references.zip(bodies).filter { (r, b) -> r.size == b.size }.flatMap { (r, b) ->
                b.filter { it in atChapterEnd }.forEach { remove.addAll(it.elements) }
                r.zip(b) { sup, note -> sup to FoundNote(note.text.toString(), false) }
            }
        }

        /** Puts superscript digit characters (¹²³) in elements of their own, so they can be handled like <sup>. */
        private fun isolateSuperscripts(doc: Document) {
            val nodes = ArrayList<TextNode>()
            doc.body().traverse { node, _ -> if (node is TextNode && SUPERSCRIPT_DIGITS.containsMatchIn(node.wholeText)) nodes += node }
            for (node in nodes) {
                val text = node.wholeText
                var from = 0
                for (m in SUPERSCRIPT_DIGITS.findAll(text)) {
                    if (m.range.first > from) node.before(TextNode(text.substring(from, m.range.first)))
                    node.before(Element("span").addClass(SUPERSCRIPT).text(m.value))
                    from = m.range.last + 1
                }
                node.text(text.substring(from))
            }
        }

        private fun noteText(body: Element): String {
            val copy = body.clone()
            copy.select("a").filter {
                val t = it.text().trim()
                NOTE_MARK.matches(t.trim('[', ']', '(', ')', '.')) || NOTE_NAVIGATION.matches(t)
            }.forEach { it.remove() }
            return copy.text().replace(MARKERS, "").trim().trimStart('*', '†', '‡', '§', '.', ' ')
        }

        /**
         * Replaces note markers in a paragraph with the notes themselves, as " [note]", and returns
         * where each one landed.
         */
        private fun placeNotes(marked: String): Pair<String, List<Note>> {
            if (MARKERS.find(marked) == null) return marked to emptyList()
            val plain = marked.replace(MARKERS, "")
            val placed = ArrayList<Pair<Int, FoundNote>>()
            var removed = 0
            for (m in MARKERS.findAll(marked)) {
                val at = m.range.first - removed
                removed += m.value.length
                val note = notes[m.groupValues[2].toInt()]
                if (m.value[0] == MARK_HERE) {
                    placed += at to note
                } else {
                    // The phrase the note is about is already in the sentence being read.
                    val phrase = lettersOf(note.text.substringBefore(':', ""))
                    val text = if (phrase.length in 1..200 && phrase in lettersOf(plain)) {
                        note.text.substringAfter(':').trimStart('"', '”', '’', ' ')
                    } else note.text
                    placed += sentenceEnd(plain, at) to FoundNote(text, false)
                }
            }
            val out = StringBuilder()
            val spans = ArrayList<Note>()
            var from = 0
            for ((at, note) in placed.sortedBy { it.first }) {
                out.append(plain, from, at)
                from = at
                val start = out.length
                if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
                out.append('[').append(note.text).append(']')
                val kind = when {
                    note.symbol -> NoteKind.FOOTNOTE
                    isCitation(note.text) -> NoteKind.CITATION
                    else -> NoteKind.COMMENT
                }
                spans += Note(start, out.length, kind)
            }
            out.append(plain, from, plain.length)
            return out.toString() to spans
        }

        private fun lettersOf(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

        private fun sentenceEnd(text: String, from: Int): Int =
            SENTENCE_END.findAll(text, from).firstOrNull { m ->
                val word = text.substring(0, m.range.first).takeLastWhile { it.isLetter() || it == '.' }
                m.value[0] != '.' || (word.length > 1 && '.' !in word && word.lowercase() !in TITLES)
            }?.let { it.range.last + 1 } ?: text.length

        /** The whole note around the element a reference points to. */
        private fun noteBody(e: Element): Element {
            val chain = listOf(e) + e.parents()
            return chain.firstOrNull {
                it.tagName() == "aside" || it.tagName() == "li" || it.attr("role") == "doc-footnote" ||
                    it.attr("epub:type").split(' ').any { t -> t == "footnote" || t == "endnote" || t == "rearnote" }
            } ?: chain.firstOrNull { it.tagName() in BLOCK_TAGS } ?: e
        }

        /** Short lines that begin or end a large share of the files, such as a download site's name. */
        private fun repeatedStamps(chapters: List<Chapter>): Set<String> {
            val counts = HashMap<String, Int>()
            for (c in chapters) {
                listOfNotNull(c.blocks.firstOrNull(), c.blocks.lastOrNull()).map { it.text }.toSet()
                    .filter { it.length in 1..60 }.forEach { counts.merge(it, 1, Int::plus) }
            }
            return counts.filterValues { it >= maxOf(5, chapters.size * 2 / 5) }.keys
        }

        private fun assemble(
            chapters: List<Chapter>, toc: List<Toc>, stamps: Set<String>, title: String, author: String, language: String,
        ): BookText {
            val out = StringBuilder()
            val starts = ArrayList<Pair<Int, String>>()
            val spans = ArrayList<Note>()
            val listed = toc.groupBy { it.path }
            var seenListed = false
            for (c in chapters) {
                val entries = listed[c.path].orEmpty()
                val ids = c.blocks.flatMap { it.ids }.toSet()
                // Entries that point at the file, or at an anchor that is not in it, start at its top.
                val (atTop, inside) = entries.partition { it.fragment == null || it.fragment !in ids }
                var pending: String? = atTop.lastOrNull()?.title
                if (entries.isNotEmpty()) seenListed = true
                else if (!seenListed) pending = c.blocks.firstOrNull { it.text.isNotEmpty() }?.text?.replace('\n', ' ')?.take(60)
                var blankLines = 3
                for (b in c.blocks) {
                    inside.firstOrNull { it.fragment in b.ids }?.let { pending = it.title }
                    if (b.text.isEmpty() || b.text in stamps || SCENE_BREAK.matches(b.text)) {
                        if (b.text.isNotEmpty() && b.text !in stamps) blankLines = maxOf(blankLines, 2)
                        continue
                    }
                    val (placed, found) = placeNotes(b.text)
                    var text = placed
                    if (b.heading || b.afterRule) blankLines = maxOf(blankLines, 2)
                    pending?.let { name ->
                        blankLines = 3
                        text = chapterNumber(text, name)
                    }
                    if (out.isNotEmpty()) repeat(blankLines + 1) { out.append('\n') }
                    pending?.let { starts += out.length to it }
                    pending = null
                    found.mapTo(spans) { Note(it.start + out.length, it.end + out.length, it.kind) }
                    out.append(text)
                    blankLines = 1
                }
            }
            if (out.isEmpty()) throw ImportException("This EPUB has no readable text. It may contain only page images.")
            if (starts.isEmpty() || starts[0].first > 0) starts.add(0, 0 to title)
            val sections = starts.mapIndexed { i, (at, name) ->
                val end = starts.getOrNull(i + 1)?.first ?: out.length
                val opening = out.substring(at, minOf(end, at + 200))
                Section(name, at, end, SKIPPED_TITLES.containsMatchIn(name) || PRAISE.containsMatchIn(opening))
            }
            return BookText(title, author, out.toString(), sections, spans, language)
        }

        /** A bare "1" or "| 1 |" opening a section becomes "Chapter 1". */
        private fun chapterNumber(text: String, sectionTitle: String): String {
            val number = BARE_NUMBER.matchEntire(text)?.groupValues?.get(1) ?: return text
            val kind = if (sectionTitle.startsWith("part", ignoreCase = true)) "Part" else "Chapter"
            return "$kind $number"
        }
    }

    /** Splits a document's body into paragraphs. */
    private class Blocks {
        private val blocks = ArrayList<Block>()
        private val text = StringBuilder()
        private var ids = ArrayList<String>()
        private var heading = false
        private var afterRule = false

        fun of(doc: Document): List<Block> {
            visit(doc.selectFirst("body") ?: doc, false)
            flush()
            return blocks
        }

        private fun flush() {
            val clean = text.lineSequence().map { it.replace(SPACES, " ").trim() }
                .filter { it.isNotEmpty() }.joinToString("\n")
            text.setLength(0)
            if (clean.isEmpty()) return
            blocks += Block(clean, heading, ids, afterRule)
            ids = ArrayList()
            afterRule = false
        }

        /** Keeps 10<sup>4</sup> from turning into 104, and 1<sup>1</sup>/<sub>2</sub> into 11/2. */
        private fun visitSuperscript(e: Element): Boolean {
            val s = e.text().trim().replace('−', '-')
            if (!Regex("[-+]?\\d+").matches(s)) return false
            val next = (e.nextSibling() as? TextNode)?.wholeText.orEmpty()
            if (next.startsWith('/') || next.startsWith('⁄')) {
                if (text.lastOrNull()?.isDigit() == true) text.append(' ')
                text.append(s)
            } else s.forEach { text.append(if (it == '-') '⁻' else if (it == '+') '⁺' else "⁰¹²³⁴⁵⁶⁷⁸⁹"[it - '0']) }
            return true
        }

        private fun visit(node: Node, inHeading: Boolean) {
            if (node is TextNode) {
                text.append(node.wholeText.replace(SPACES, " ").filter { Character.getType(it) != Character.FORMAT.toInt() })
                return
            }
            if (node !is Element) return
            val tag = node.tagName().lowercase()
            when (tag) {
                "script", "style", "head", "svg", "math", "rt", "rp" -> return
                "br" -> { text.append('\n'); return }
                "hr" -> { flush(); afterRule = true; return }
                "sup" -> if (visitSuperscript(node)) return
            }
            val block = tag in BLOCK_TAGS
            val isHeading = inHeading || HEADING.matches(tag)
            if (block) flush()
            if (node.id().isNotEmpty()) ids += node.id()
            if (block) heading = isHeading
            node.childNodes().forEach { visit(it, isHeading) }
            if (tag == "td" || tag == "th") text.append(' ')
            if (block) {
                heading = isHeading
                flush()
                heading = inHeading
            }
        }
    }

    /**
     * Whether a note only names its source. Heuristic: ordinary prose is mostly lowercase words,
     * while citations are mostly names, titles, numbers and abbreviations.
     */
    internal fun isCitation(text: String): Boolean {
        val words = text.split(' ').filter { it.isNotBlank() }
        val prose = words.count { w -> w.trim { !it.isLetter() }.let { it.isNotEmpty() && it.all { c -> c.isLowerCase() || c == '’' || c == '\'' || c == '-' } } }
        return words.size < 8 || prose < words.size * PROSE_SHARE
    }

    private const val PROSE_SHARE = 0.55

    private val BLOCK_TAGS = setOf(
        "address", "article", "aside", "blockquote", "body", "center", "dd", "div", "dl", "dt", "figcaption",
        "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "li", "main", "nav", "ol", "p",
        "pre", "section", "table", "tr", "ul",
    )
    private val HEADING = Regex("h[1-6]")
    private val SPACES = Regex("\\s+")
    private const val NOTE_SYMBOLS = "*†‡§"
    private val NOTE_MARK = Regex("""[*†‡§]+\d*|\d{1,4}""")
    private val NOTE_NAVIGATION = Regex("skip notes?|(go|return|back) to .*(note|text|reference).*|↩\\W*", RegexOption.IGNORE_CASE)
    private const val MARK_HERE = '\uE000'
    private const val MARK_NEAR = '\uE001'
    private const val MARK_END = '\uE002'
    private val MARKERS = Regex("([\uE000\uE001])(\\d+)\uE002")
    private val SENTENCE_END = Regex("""[.?!]['"’”)\]]*(?=\s|$)""")
    private val TITLES = setOf("mr", "mrs", "ms", "dr", "prof", "st", "gen", "col", "lt", "capt", "sgt", "sen", "rep", "gov", "jr", "sr", "vs", "no", "etc", "maj", "adm")
    private val SCENE_BREAK = Regex("""[\s*•·⁂#~—–-]+""")
    private val BARE_NUMBER = Regex("""[|\s.\[(—–-]*(\d{1,3}|[IVXLC]+)[|\s.\])—–-]*""")

    private val PRAISE = Regex("""^\W*(advance )?praise for\b""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    private val NOTES_HEADING = Regex("""\W*((chapter|end|foot)[ -]?)?notes\W*""", RegexOption.IGNORE_CASE)
    private const val SUPERSCRIPT = "superscript-digits"
    private val SUPERSCRIPT_DIGITS = Regex("[¹²³⁰⁴-⁹]+")
    private val NUMBERED_NOTE = Regex("""^(\d{1,3})(?:[.)]|\s)\s*(?=[\p{L}\p{Pi}"'(\[])""")
    /** Sections normally cut by hand. Only a suggestion: each can be switched back on. */
    private val SKIPPED_TITLES = Regex(
        """^\W*(cover|(half[- ]?)?title( page)?|e?copyright.*|imprint|(advance )?praise\b.*|""" +
            """also (available )?by\b.*|(other )?books by\b.*|by the same author|list of (figures|illustrations|tables|maps|charts)|""" +
            """index|(end|foot|source )?notes|notes (and|on) (sources|references).*|sources|references|(.* )?bibliography|works cited|""" +
            """about the publisher|newsletters?|welcome|(photo|picture|image|illustration|art)\w* (section|insert|credits?)|""" +
            """(photo|text|art) credits|credits|permissions|landmarks)\W*$""",
        RegexOption.IGNORE_CASE,
    )
}
