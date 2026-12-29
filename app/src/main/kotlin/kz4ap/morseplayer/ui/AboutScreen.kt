package kz4ap.morseplayer.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kz4ap.morseplayer.R

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    // License texts are wrapped to a fixed width, so rejoin the lines of each paragraph.
    val paragraphs = remember {
        context.resources.openRawResource(R.raw.licenses).bufferedReader().use { it.readText() }
            .split(Regex("\n\\s*\n")).filter { it.isNotBlank() }
            .map { it.trim().replace(Regex("\\s*\n\\s*(?!-|https)"), " ").replace(Regex("(?<!\n) {2,}"), " ") }
    }
    Page("About and licenses", onBack) { padding ->
        SelectionContainer {
            LazyColumn(contentPadding = padding) {
                item { Text("Morse Player ${appVersion(context)}", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) }
                items(paragraphs) { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
