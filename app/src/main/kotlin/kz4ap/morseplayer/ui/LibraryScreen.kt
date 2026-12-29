package kz4ap.morseplayer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kz4ap.morse.core.ImportException
import kz4ap.morse.core.NoteKind
import kz4ap.morseplayer.BookMeta
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.R

@Composable
fun LibraryScreen(app: MorseApp, onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val books by app.library.books.collectAsStateWithLifecycle()
    val places by app.library.places.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var askParagraphs by remember { mutableStateOf<Uri?>(null) }
    var details by remember { mutableStateOf<BookMeta?>(null) }
    var deleting by remember { mutableStateOf<BookMeta?>(null) }

    fun import(uri: Uri, rebuild: Boolean) {
        importing = true
        scope.launch {
            try {
                details = app.library.import(uri, rebuild)
            } catch (e: ImportException) {
                error = e.message
            } catch (e: Exception) {
                error = "This file could not be read. (${e.message ?: e.javaClass.simpleName})"
            }
            importing = false
        }
    }

    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            if (app.library.fileName(uri).endsWith(".epub", ignoreCase = true)) import(uri, false) else askParagraphs = uri
        }
    }

    Page(
        "Books", onBack = null,
        actions = { IconAction(R.drawable.ic_settings, "Settings", onSettings) },
        floating = {
            if (!importing) {
                ExtendedFloatingActionButton({ pick.launch(arrayOf("application/epub+zip", "text/*", "application/octet-stream")) }) {
                    Icon(painterResource(R.drawable.ic_add), null)
                    Text("Add book", Modifier.padding(start = 12.dp))
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (books.isEmpty() && !importing) {
                Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
                    Text("Add an EPUB or a text file to start listening.", textAlign = TextAlign.Center)
                }
            }
            LazyColumn {
                items(books, key = { it.id }) { book ->
                    var menu by remember { mutableStateOf(false) }
                    val percent = 100.0 * (places[book.id]?.pos ?: 0) / book.length.coerceAtLeast(1)
                    ListItem(
                        headlineContent = { Text(book.title) },
                        supportingContent = {
                            Text(listOf(book.author, "%.1f%%".format(percent)).filter { it.isNotEmpty() }.joinToString(" · "))
                        },
                        trailingContent = {
                            Box {
                                IconAction(R.drawable.ic_more, "More for ${book.title}") { menu = true }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Details") }, { menu = false; details = book })
                                    DropdownMenuItem({ Text("Delete") }, { menu = false; deleting = book })
                                }
                            }
                        },
                        modifier = Modifier.clickable { onOpen(book.id) },
                    )
                }
            }
        }
    }

    askParagraphs?.let { uri ->
        AlertDialog(
            onDismissRequest = { askParagraphs = null },
            title = { Text("How does this text file mark paragraphs?") },
            text = {
                Text(
                    "Usually there is a blank line between paragraphs. If instead every line ends in a line break, as in " +
                        "text copied from a scan, the paragraphs have to be rebuilt.",
                )
            },
            confirmButton = { TextButton({ askParagraphs = null; import(uri, false) }) { Text("Blank lines") } },
            dismissButton = { TextButton({ askParagraphs = null; import(uri, true) }) { Text("Rebuild them") } },
        )
    }
    details?.let { shown ->
        // The library's copy changes as sections are checked and unchecked.
        val book = books.firstOrNull { it.id == shown.id } ?: shown
        Details(
            book, onSkip = { i, skip -> if (app.engine.state.value.book?.id == book.id) app.engine.setSkip(i, skip) else app.library.setSkip(book.id, i, skip) },
            onOpen = { details = null; onOpen(book.id) }, onClose = { details = null },
        )
    }
    error?.let {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Could not add the book") },
            text = { Text(it) },
            confirmButton = { TextButton({ error = null }) { Text("OK") } },
        )
    }
    deleting?.let { book ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${book.title}?") },
            text = { Text("This removes the book and your place in it from this app. The file you added it from is not touched.") },
            confirmButton = {
                TextButton({
                    app.engine.bookDeleted(book.id)
                    app.library.delete(book.id)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Details(book: BookMeta, onSkip: (Int, Boolean) -> Unit, onOpen: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(book.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                if (book.author.isNotEmpty()) Text(book.author)
                if (book.notes.isNotEmpty()) {
                    fun count(kind: NoteKind) = book.notes.count { it.kind == kind }
                    Text(
                        "Notes: ${count(NoteKind.FOOTNOTE)} marked * or †, ${count(NoteKind.COMMENT)} that explain something, " +
                            "${count(NoteKind.CITATION)} that only cite a source. Settings decides which are sent.",
                    )
                }
                if (book.dropped.isNotEmpty()) {
                    Text("These characters have no Morse equivalent and will be left out. You can give them one in Settings, Characters.")
                    book.dropped.entries.sortedByDescending { it.value }.take(30).forEach { (c, n) ->
                        val name = Character.getName(c.codePointAt(0))?.lowercase() ?: "unknown"
                        Text("$c  $name, $n×", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Checked sections will be sent. You can change this later with the list button in the player.")
                Column {
                    book.sections.forEachIndexed { i, s ->
                        Row(Modifier.fillMaxWidth().clickable { onSkip(i, !s.skip) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(!s.skip, { onSkip(i, !it) })
                            Text(s.title, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onOpen) { Text("Open") } },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}
