package kz4ap.morseplayer.ui

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.VoiceChoice
import kz4ap.morseplayer.languageName

/** Picks the voice that reads passages aloud. Tapping one plays a sample. */
@Composable
fun VoiceScreen(app: MorseApp, onBack: () -> Unit) {
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    var voices by remember { mutableStateOf<List<VoiceChoice>?>(null) }
    val state by app.engine.state.collectAsStateWithLifecycle()
    val ofBook = !state.book?.language.isNullOrEmpty()
    val language = app.engine.speechLanguage
    val name = languageName(language)
    val chosen = settings.voices[language].orEmpty()
    val context = LocalContext.current
    // Read again on coming back from downloading one.
    LifecycleResumeEffect(language) {
        app.engine.voice.choices(language) { voices = it }
        onPauseOrDispose {}
    }

    fun choose(voice: String) = app.engine.chooseVoice(language, voice)

    Page("Voice", onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Text(
                    "These voices speak $name, the language of ${if (ofBook) "the open book" else "this phone"}. Your choice is used for " +
                        "every book in $name, in this app only. Tap a voice to hear it.",
                    Modifier.padding(16.dp),
                )
            }
            item { VoiceRow("The phone's default", "", chosen.isEmpty()) { choose("") } }
            items(voices.orEmpty(), key = { it.name }) { v ->
                val about = if (!v.installed) "Not on this phone. Tap to download it." else if (v.needsInternet) "Needs an internet connection" else ""
                VoiceRow(v.label, about, chosen == v.name) {
                    if (v.installed) choose(v.name)
                    else runCatching { context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                        .onFailure { runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } }
                }
            }
            if (voices?.isEmpty() == true) item { Text("The phone offers no voices for $name. You may be able to add one in Android's text-to-speech settings.", Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun VoiceRow(label: String, about: String, selected: Boolean, onClick: () -> Unit) = ListItem(
    leadingContent = { RadioButton(selected, onClick) },
    headlineContent = { Text(label) },
    supportingContent = if (about.isEmpty()) null else ({ Text(about) }),
    modifier = Modifier.clickable(onClick = onClick),
)
