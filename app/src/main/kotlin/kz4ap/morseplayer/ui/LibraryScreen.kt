package kz4ap.morseplayer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kz4ap.morse.core.ImportException
import kz4ap.morseplayer.BookMeta
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.R

@Composable
fun LibraryScreen(app: MorseApp, onOpen: (id: String, at: Int?) -> Unit, onSettings: () -> Unit) {
    val books by app.library.books.collectAsStateWithLifecycle()
    val places by app.library.places.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var askParagraphs by remember { mutableStateOf<Uri?>(null) }
    var details by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<BookMeta?>(null) }

    fun import(uri: Uri, rebuild: Boolean) {
        importing = true
        scope.launch {
            try {
                details = app.library.import(uri, rebuild).id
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
                                    DropdownMenuItem({ Text("Details") }, { menu = false; details = book.id })
                                    DropdownMenuItem({ Text("Delete") }, { menu = false; deleting = book })
                                }
                            }
                        },
                        modifier = Modifier.clickable { onOpen(book.id, null) },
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
    details?.let { id ->
        BookDetails(app, id, places[id]?.pos ?: 0, onGo = { details = null; onOpen(id, it) }, onClose = { details = null })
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
