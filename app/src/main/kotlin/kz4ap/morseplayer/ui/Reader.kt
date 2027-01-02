package kz4ap.morseplayer.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kz4ap.morse.core.BookScript
import kz4ap.morse.core.Match
import kz4ap.morse.core.Note
import kz4ap.morseplayer.Sending

/** One paragraph as displayed, and how display positions relate to the book. */
private class Shown(
    val text: AnnotatedString,
    /** Display ranges of the current word and character. */
    val word: (Sending) -> IntRange?,
    val char: (Sending) -> IntRange?,
    /** Display range of a piece of the book. */
    val range: (Match) -> IntRange?,
    /** Where a place in this paragraph of the book is displayed. */
    val toDisplay: (Int) -> Int,
    val toSource: (Int) -> Int,
    val noteAt: (Int) -> Note?,
)

private const val NOTE_MARKER = " [†]"

private fun shownAsSent(script: BookScript, paragraph: Int): Shown {
    val r = script.render(paragraph)
    return Shown(
        AnnotatedString(r.sent),
        word = { s -> s.word?.let { it.sentStart until it.sentEnd } },
        char = { s -> s.sentIndex..s.sentIndex },
        range = { m ->
            val from = r.indexAt(m.start)
            var to = from
            while (to < r.sent.length && r.srcStart(to) < m.end) to++
            (from until to).takeUnless { it.isEmpty() }
        },
        toDisplay = r::indexAt,
        toSource = { i -> if (r.sent.isEmpty()) script.paragraphs[paragraph].start else r.srcStart(i.coerceIn(r.sent.indices)) },
        // Where a note is not sent, its mark may be.
        noteAt = { i -> if (i !in r.sent.indices) null else script.hiddenIn(r.srcStart(i), r.srcStart(i) + 1).firstOrNull { it.end == r.srcEnd(i) } },
    )
}

/** The book's own text, with each note that is not being sent folded into a small marker. */
private fun shownOriginal(script: BookScript, paragraph: Int, noteColor: Color): Shown {
    val p = script.paragraphs[paragraph]
    val hidden = script.hiddenIn(p.start, p.end)
    val markers = ArrayList<IntRange>()
    val text = buildAnnotatedString {
        var at = p.start
        for (n in hidden) {
            append(script.text, at, n.start)
            markers += length until length + NOTE_MARKER.length
            withStyle(SpanStyle(color = noteColor)) { append(NOTE_MARKER) }
            at = n.end
        }
        append(script.text, at, p.end)
    }

    fun toDisplay(source: Int): Int {
        var folded = 0
        hidden.forEachIndexed { i, n ->
            if (source >= n.end) folded += n.end - n.start - NOTE_MARKER.length
            else if (source > n.start) return markers[i].first
        }
        return (source - p.start - folded).coerceIn(0, text.length)
    }

    fun toSource(display: Int): Int {
        var source = display + p.start
        hidden.forEachIndexed { i, n -> if (display > markers[i].last) source += n.end - n.start - NOTE_MARKER.length }
        return source.coerceIn(p.start, p.end)
    }

    return Shown(
        text,
        word = { s -> s.word?.let { toDisplay(it.srcStart) until toDisplay(it.srcEnd) } },
        // An abbreviation stands for the whole phrase, so no single letter of it is being sent.
        char = { s -> if (s.word?.abbreviated == true) null else toDisplay(s.srcStart) until toDisplay(s.srcEnd) },
        range = { m -> (toDisplay(m.start) until toDisplay(m.end)).takeUnless { it.isEmpty() } },
        toDisplay = ::toDisplay,
        toSource = ::toSource,
        noteAt = { i -> markers.indexOfFirst { i in it }.takeIf { it >= 0 }?.let { hidden[it] } },
    )
}

private fun shown(script: BookScript, paragraph: Int, asSent: Boolean, noteColor: Color) =
    if (asSent) shownAsSent(script, paragraph) else shownOriginal(script, paragraph, noteColor)

/** What is visible while text is being held back: all before [end] in the book. [newest] is the last word to appear. */
class Revealed(val end: Int, val newest: Sending?)

/** The book, scrolling to keep the text being sent a third of the way down the screen. */
@Composable
fun Reader(
    script: BookScript, sending: Sending?, asSent: Boolean, textSize: Int, padding: PaddingValues, following: Boolean,
    /** The word the reader has tapped. */
    picked: Sending?,
    /** The search result to show. */
    found: Match?,
    /** Null shows everything. */
    revealed: Revealed?,
    onScrolledAway: () -> Unit, onPick: (Int) -> Unit, onPlayFrom: (Int) -> Unit, onNote: (Note) -> Unit,
) {
    val list = rememberLazyListState(sending?.paragraph ?: 0)
    val colors = MaterialTheme.colorScheme
    val headings = remember(script) { script.sections.map { it.start }.toSet() }
    val scrolledAway by rememberUpdatedState(onScrolledAway)
    val pick by rememberUpdatedState(onPick)
    val playFrom by rememberUpdatedState(onPlayFrom)
    val openNote by rememberUpdatedState(onNote)

    val current = sending?.paragraph
    var layout by remember { mutableStateOf<Pair<Int, TextLayoutResult>?>(null) }
    val currentShown = remember(script, current, asSent, colors.primary) { current?.let { shown(script, it, asSent, colors.primary) } }
    // Top of the line being sent, once its paragraph has been laid out.
    val lineTop = layout?.takeIf { it.first == current }?.second?.let { result ->
        val i = sending?.let { currentShown?.word(it)?.first } ?: 0
        result.getLineTop(result.getLineForOffset(i.coerceIn(0, result.layoutInput.text.length))).toInt()
    } ?: 0

    val foundIn = found?.let { script.paragraphAt(it.start) }
    var foundLayout by remember { mutableStateOf<Pair<Int, TextLayoutResult>?>(null) }
    LaunchedEffect(found, asSent) {
        if (found == null || foundIn == null) return@LaunchedEffect
        val third = list.layoutInfo.viewportSize.height / 3
        list.scrollToItem(foundIn, -third)
        // Once the paragraph has been laid out, bring the right line of it into view.
        val target = shown(script, foundIn, asSent, colors.primary)
        val result = snapshotFlow { foundLayout }.filterNotNull().first { it.first == foundIn && it.second.layoutInput.text.text == target.text.text }.second
        val line = result.getLineForOffset(target.range(found)?.first ?: 0)
        list.scrollToItem(foundIn, result.getLineTop(line).toInt() - third)
    }

    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) scrolledAway() }
    }
    LaunchedEffect(current, lineTop, following, asSent) {
        if (current != null && following) list.animateScrollToItem(current, lineTop - list.layoutInfo.viewportSize.height / 3)
    }

    LazyColumn(Modifier.fillMaxSize(), list, padding) {
        itemsIndexed(script.paragraphs) { i, p ->
            val shown = remember(script, asSent, colors.primary) { shown(script, i, asSent, colors.primary) }
            val here = (if (revealed == null) sending else revealed.newest)?.takeIf { it.paragraph == i && !it.isBreak }
            val blankFrom = revealed?.takeIf { it.end < p.end }?.let { if (it.end <= p.start) 0 else shown.toDisplay(it.end) }
            val chosen = picked?.takeIf { it.paragraph == i }
            val match = found?.takeIf { foundIn == i }
            val text = if (here == null && chosen == null && match == null && blankFrom == null) shown.text else buildAnnotatedString {
                append(shown.text)
                match?.let(shown.range)?.let { addStyle(SpanStyle(background = colors.secondaryContainer, color = colors.onSecondaryContainer), it.first, it.last + 1) }
                chosen?.let(shown.word)?.let {
                    addStyle(SpanStyle(background = colors.secondaryContainer, color = colors.onSecondaryContainer, textDecoration = TextDecoration.Underline), it.first, it.last + 1)
                }
                if (here != null) shown.word(here)?.let { addStyle(SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer), it.first, it.last + 1) }
                if (here != null && revealed == null) shown.char(here)?.let { addStyle(SpanStyle(background = colors.primary, color = colors.onPrimary), it.first, it.last + 1) }
                // Still laid out, so nothing moves when it appears.
                if (blankFrom != null && blankFrom < length) addStyle(SpanStyle(color = Color.Transparent, background = Color.Transparent, textDecoration = TextDecoration.None), blankFrom, length)
            }
            val visibleTo by rememberUpdatedState(revealed?.end ?: Int.MAX_VALUE)
            var own by remember { mutableStateOf<TextLayoutResult?>(null) }
            if (i == current) LaunchedEffect(own) { own?.let { layout = i to it } }
            if (i == foundIn) LaunchedEffect(own) { own?.let { foundLayout = i to it } }
            Text(
                text,
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).pointerInput(shown) {
                    detectTapGestures(
                        onTap = { at ->
                            own?.getOffsetForPosition(at)?.takeIf { shown.toSource(it) < visibleTo }?.let { offset ->
                                val note = shown.noteAt(offset)
                                if (note != null) openNote(note) else if (script.isEnabled(i)) pick(shown.toSource(offset))
                            }
                        },
                        onLongPress = { at -> own?.let { shown.toSource(it.getOffsetForPosition(at)) }?.takeIf { it < visibleTo }?.let(playFrom) },
                    )
                },
                color = if (script.isEnabled(i)) colors.onSurface else colors.onSurface.copy(alpha = 0.4f),
                fontSize = textSize.sp,
                lineHeight = (textSize * 1.45).sp,
                fontWeight = if (p.start in headings) FontWeight.Bold else null,
                onTextLayout = { own = it },
            )
        }
    }
}
