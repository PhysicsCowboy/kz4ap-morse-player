package kz4ap.morseplayer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kz4ap.morse.core.Abbreviations
import kz4ap.morse.core.CharMap
import kz4ap.morse.core.MorseCode
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.R

/** One line of either list. [chance] is an abbreviation's own probability in percent, or blank. */
private data class Entry(val from: String, val to: String, val chance: String = "")

@Composable
fun AbbreviationsScreen(app: MorseApp, onBack: () -> Unit) {
    val list by app.library.abbreviations.collectAsStateWithLifecycle()
    fun parse(e: Entry) = Abbreviations.entry(e.from, e.to, e.chance.trim().toDoubleOrNull()?.div(100))
    EditableList(
        app, "Abbreviations", "abbreviations.txt", onBack,
        rows = list.entries.map { Entry(it.phrase, it.short, it.probability?.let { p -> (p * 100).roundToInt().toString() }.orEmpty()) },
        fromLabel = "Phrase", toLabel = "Abbreviation", chanceLabel = "Chance in %, blank for default",
        describe = { e -> e.to + if (e.chance.isEmpty()) "" else "  (${e.chance}%)" },
        isValid = { e -> parse(e) != null && (e.chance.isBlank() || e.chance.trim().toDoubleOrNull()?.let { it in 0.0..100.0 } == true) },
        onSave = { old, new ->
            val entry = parse(new)!!
            // Saving under an existing phrase replaces that entry.
            val rest = list.entries.filter { it.phrase != old?.from && it.phrase != entry.phrase }
            app.library.setAbbreviations(Abbreviations((rest + entry).sortedBy { it.phrase }))
        },
        onDelete = { e -> app.library.setAbbreviations(Abbreviations(list.entries.filter { it.phrase != e.from })) },
        onReset = { app.library.setAbbreviations(null) },
        format = { list.format() },
        load = { text -> Abbreviations.parse(text).also { if (it.entries.isNotEmpty()) app.library.setAbbreviations(it) }.entries.size },
    )
}

@Composable
fun CharactersScreen(app: MorseApp, onBack: () -> Unit) {
    val map by app.library.charMap.collectAsStateWithLifecycle()
    EditableList(
        app, "Characters", "characters.txt", onBack,
        rows = map.entries.map { Entry(it.key, it.value) },
        fromLabel = "Character, text, or code like U+00E9", toLabel = "Send as, blank to leave out", chanceLabel = null,
        // An entry for a capital also serves the small letter, unless that has its own.
        label = { e ->
            val small = e.from.lowercase(Locale.ROOT)
            if (small != e.from && small.length == 1 && small !in map.entries) "${e.from} $small" else e.from
        },
        describe = { e -> e.to.ifEmpty { "left out" } },
        isValid = { e -> CharMap.parseKey(e.from) != null && e.to.uppercase(Locale.ROOT).all { it == ' ' || MorseCode.canSend(it) } },
        onSave = { old, new ->
            val key = CharMap.parseKey(new.from)!!
            app.library.setCharMap(CharMap(map.entries.filterKeys { it != old?.from } + (key to new.to.uppercase(Locale.ROOT))))
        },
        onDelete = { e -> app.library.setCharMap(CharMap(map.entries - e.from)) },
        onReset = { app.library.setCharMap(null) },
        format = { map.format() },
        load = { text -> CharMap.parse(text).also { if (it.entries.isNotEmpty()) app.library.setCharMap(it) }.entries.size },
    )
}

@Composable
private fun EditableList(
    app: MorseApp, title: String, fileName: String, onBack: () -> Unit, rows: List<Entry>,
    fromLabel: String, toLabel: String, chanceLabel: String?,
    label: (Entry) -> String = { it.from }, describe: (Entry) -> String, isValid: (Entry) -> Boolean,
    onSave: (old: Entry?, new: Entry) -> Unit, onDelete: (Entry) -> Unit, onReset: () -> Unit,
    format: () -> String, load: (String) -> Int,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var search by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<Entry?, Entry>?>(null) }
    var resetting by remember { mutableStateOf(false) }

    fun withFile(uri: Uri?, action: suspend (Uri) -> String) {
        if (uri == null) return
        scope.launch { snackbar.showSnackbar(runCatching { action(uri) }.getOrElse { "That did not work: ${it.message}" }) }
    }
    val importer = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        withFile(uri) {
            val n = load(app.library.read(it))
            if (n == 0) "No entries found. Each line needs a tab between its two parts." else "Loaded $n entries."
        }
    }
    val exporter = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        withFile(uri) { app.library.write(it, format()); "Saved." }
    }

    Page(
        title, onBack, snackbar,
        actions = {
            Box {
                IconAction(R.drawable.ic_more, "More") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Replace from file") }, { menu = false; importer.launch(arrayOf("text/*", "application/octet-stream")) })
                    DropdownMenuItem({ Text("Save to file") }, { menu = false; exporter.launch(fileName) })
                    DropdownMenuItem({ Text("Restore the original list") }, { menu = false; resetting = true })
                }
            }
        },
        floating = { FloatingActionButton({ editing = null to Entry(search.trim(), "") }) { Icon(painterResource(R.drawable.ic_add), "Add") } },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            OutlinedTextField(
                search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text("Search") }, singleLine = true,
            )
            LazyColumn {
                items(rows.filter { it.from.contains(search.trim(), true) || it.to.contains(search.trim(), true) }) { e ->
                    ListItem(
                        headlineContent = { Text(label(e)) },
                        trailingContent = { Text(describe(e)) },
                        modifier = Modifier.clickable { editing = e to e },
                    )
                }
            }
        }
    }

    editing?.let { (old, new) ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (old == null) "New entry" else "Edit entry") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(new.from, { editing = old to new.copy(from = it) }, label = { Text(fromLabel) }, singleLine = true)
                    OutlinedTextField(new.to, { editing = old to new.copy(to = it) }, label = { Text(toLabel) }, singleLine = true)
                    if (chanceLabel != null) {
                        OutlinedTextField(new.chance, { editing = old to new.copy(chance = it) }, label = { Text(chanceLabel) }, singleLine = true)
                    }
                    if (old != null) TextButton({ onDelete(old); editing = null }) { Text("Delete this entry") }
                }
            },
            confirmButton = { TextButton({ onSave(old, new); editing = null }, enabled = isValid(new)) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
    if (resetting) {
        AlertDialog(
            onDismissRequest = { resetting = false },
            title = { Text("Restore the original list?") },
            text = { Text("Your changes to this list will be lost.") },
            confirmButton = { TextButton({ onReset(); resetting = false }) { Text("Restore") } },
            dismissButton = { TextButton({ resetting = false }) { Text("Cancel") } },
        )
    }
}
