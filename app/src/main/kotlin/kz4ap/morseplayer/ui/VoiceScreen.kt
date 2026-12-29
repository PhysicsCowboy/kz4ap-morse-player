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

/** Picks the voice that reads passages aloud. Tapping one plays a sample. */
@Composable
fun VoiceScreen(app: MorseApp, onBack: () -> Unit) {
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    var voices by remember { mutableStateOf<List<VoiceChoice>?>(null) }
    val context = LocalContext.current
    // Read again on coming back from downloading one.
    LifecycleResumeEffect(Unit) {
        app.engine.voice.choices { voices = it }
        onPauseOrDispose {}
    }

    fun choose(name: String) {
        app.settings.update { it.copy(voice = name) }
        app.engine.tryVoice()
    }

    Page("Voice", onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Text(
                    "Tap a voice to hear it. This only affects this app.",
                    Modifier.padding(16.dp),
                )
            }
            item { VoiceRow("The phone's default", "", settings.voice.isEmpty()) { choose("") } }
            items(voices.orEmpty(), key = { it.name }) { v ->
                val about = if (!v.installed) "Not on this phone. Tap to download it." else if (v.needsInternet) "Needs an internet connection" else ""
                VoiceRow(v.label, about, settings.voice == v.name) {
                    if (v.installed) choose(v.name)
                    else runCatching { context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                        .onFailure { runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } }
                }
            }
            if (voices?.isEmpty() == true) item { Text("The phone offers no other voices for its language.", Modifier.padding(16.dp)) }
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
