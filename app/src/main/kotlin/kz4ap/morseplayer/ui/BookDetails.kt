package kz4ap.morseplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.Collator
import java.util.Locale
import kz4ap.morse.core.NoteKind
import kz4ap.morse.core.languageOf
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.languageName

/** A book's options and sections. The player and the list of books both open this. [pos] is the listener's place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetails(app: MorseApp, id: String, pos: Int, onGo: (Int) -> Unit, onClose: () -> Unit) {
    val books by app.library.books.collectAsStateWithLifecycle()
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val book = books.firstOrNull { it.id == id } ?: return
    var pickingLanguage by remember { mutableStateOf(false) }
    LaunchedEffect(id) { if (book.language == null) runCatching { app.library.findLanguage(id, app.library.text(id)) } }
    val current = book.sections.indexOfLast { it.start <= pos }
    val above = listOf(book.notes.isNotEmpty(), book.dropped.isNotEmpty(), true).count { it }
    val small = MaterialTheme.typography.bodyMedium
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleLarge)
            if (book.author.isNotEmpty()) Text(book.author, color = quiet)
            Row(Modifier.fillMaxWidth().clickable { pickingLanguage = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Language")
                    Text(if (book.language.isNullOrEmpty()) "Not known" else languageName(book.language), color = quiet, style = small)
                }
                Text("Change", color = MaterialTheme.colorScheme.primary)
            }
            val abbreviate = { on: Boolean -> app.engine.change(id) { it.copy(abbreviate = on) } }
            Row(
                Modifier.fillMaxWidth().clickable { abbreviate(!book.usesAbbreviations) }.padding(bottom = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Use abbreviations")
                    Text(
                        if (settings.abbreviate == 0.0) "The chance of abbreviating in Settings is 0%, so only entries with a chance of their own are used."
                        else "The built-in list is English.",
                        color = quiet, style = small,
                    )
                }
                Switch(book.usesAbbreviations, abbreviate)
            }
        }
        // Opens at the listener's place, or at the top near the start of a book. Not rememberLazyListState, which can bring
        // back the position from an earlier opening after the screen is rebuilt.
        LazyColumn(state = remember(id) { LazyListState(if (current <= 2) 0 else above + current - 2) }) {
            if (book.notes.isNotEmpty()) item {
                fun count(kind: NoteKind) = book.notes.count { it.kind == kind }
                Text(
                    "Notes: ${count(NoteKind.FOOTNOTE)} marked * or †, ${count(NoteKind.COMMENT)} that explain something, " +
                        "${count(NoteKind.CITATION)} that only cite a source. Settings decides which are sent.",
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = small,
                )
            }
            if (book.dropped.isNotEmpty()) item {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    Text("These characters have no Morse equivalent and will be left out. You can give them one in Settings, Characters.", style = small)
                    book.dropped.entries.sortedByDescending { it.value }.take(30).forEach { (c, n) ->
                        val name = Character.getName(c.codePointAt(0))?.lowercase() ?: "unknown"
                        Text("$c  $name, $n×", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            stickyHeader {
                Surface(Modifier.fillMaxWidth(), color = BottomSheetDefaults.ContainerColor) {
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                        Text("Sections", style = MaterialTheme.typography.titleMedium)
                        Text("Unchecked sections are skipped. Tap a title to go there.", color = quiet, style = small)
                    }
                }
            }
            itemsIndexed(book.sections) { i, s ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !s.skip) { onGo(s.start) }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(!s.skip, { app.engine.setSkip(id, i, !it) })
                    Text(
                        s.title,
                        color = if (s.skip) quiet else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (i == current) FontWeight.Bold else null,
                    )
                }
            }
        }
    }
    if (pickingLanguage) {
        LanguagePicker(
            book.language.orEmpty(),
            onPick = { code -> pickingLanguage = false; app.engine.change(id) { it.copy(language = code) } }, onClose = { pickingLanguage = false },
        )
    }
}

@Composable
private fun LanguagePicker(current: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    val languages = remember {
        // Those with a two-letter code. Android knows hundreds more, many of them extinct.
        val named = (Locale.getISOLanguages().map(::languageOf).filter { it.length == 2 } + current).filter { it.isNotEmpty() }.distinct().map { it to languageName(it) }
        listOf("" to "Not known") + named.filter { (code, name) -> !name.equals(code, ignoreCase = true) }.sortedWith(compareBy(Collator.getInstance()) { it.second })
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Language of this book") },
        text = {
            LazyColumn(state = remember { LazyListState(languages.indexOfFirst { it.first == current }.coerceAtLeast(0)) }) {
                items(languages, key = { it.first }) { (code, name) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(code) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(code == current, { onPick(code) })
                        Text(name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
