package kz4ap.morseplayer

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kz4ap.morseplayer.ui.AbbreviationsScreen
import kz4ap.morseplayer.ui.AboutScreen
import kz4ap.morseplayer.ui.CharactersScreen
import kz4ap.morseplayer.ui.LibraryScreen
import kz4ap.morseplayer.ui.PlayerScreen
import kz4ap.morseplayer.ui.SettingsScreen
import kz4ap.morseplayer.ui.VoiceScreen

enum class Screen { LIBRARY, PLAYER, SETTINGS, ABBREVIATIONS, CHARACTERS, VOICE, ABOUT }

class MainActivity : ComponentActivity() {
    private val app get() = application as MorseApp
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) DARK else LIGHT) {
                Surface { Screens() }
            }
        }
    }

    @Composable
    private fun Screens() {
        var screen by rememberSaveable {
            mutableStateOf(if (app.engine.state.value.book != null) Screen.PLAYER else Screen.LIBRARY)
        }
        // Settings opens from two places and returns to whichever it was.
        var beforeSettings by rememberSaveable { mutableStateOf(Screen.LIBRARY) }
        val back = {
            screen = when (screen) {
                Screen.ABBREVIATIONS, Screen.CHARACTERS, Screen.VOICE, Screen.ABOUT -> Screen.SETTINGS
                Screen.SETTINGS -> beforeSettings
                else -> Screen.LIBRARY
            }
        }
        val settings = { beforeSettings = screen; screen = Screen.SETTINGS }
        BackHandler(enabled = screen != Screen.LIBRARY) { back() }
        when (screen) {
            Screen.LIBRARY -> LibraryScreen(app, onOpen = { id, at -> app.engine.open(id, at); screen = Screen.PLAYER }, onSettings = settings)
            Screen.PLAYER -> PlayerScreen(app, onBack = back, onSettings = settings)
            Screen.SETTINGS -> SettingsScreen(
                app, onBack = back,
                onAbbreviations = { screen = Screen.ABBREVIATIONS }, onCharacters = { screen = Screen.CHARACTERS },
                onVoice = { screen = Screen.VOICE },
                onAbout = { screen = Screen.ABOUT },
            )
            Screen.ABBREVIATIONS -> AbbreviationsScreen(app, onBack = back)
            Screen.CHARACTERS -> CharactersScreen(app, onBack = back)
            Screen.VOICE -> VoiceScreen(app, onBack = back)
            Screen.ABOUT -> AboutScreen(onBack = back)
        }
    }

    override fun onStart() {
        super.onStart()
        app.engine.visible = true
        // Holding a controller keeps the playback service created while the app is on screen.
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        app.engine.visible = false
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }

    private companion object {
        val DARK = darkColorScheme(
            primary = Color(0xFFFFC857), onPrimary = Color(0xFF2B1D00),
            primaryContainer = Color(0xFF5A4300), onPrimaryContainer = Color(0xFFFFE2A6),
            secondaryContainer = Color(0xFF1F3B50), onSecondaryContainer = Color(0xFFD3E8FA),
            background = Color(0xFF101418), surface = Color(0xFF101418), onSurface = Color(0xFFE1E5EA),
            surfaceVariant = Color(0xFF252C33), onSurfaceVariant = Color(0xFFB3BDC7),
            surfaceContainerLow = Color(0xFF161B21), surfaceContainer = Color(0xFF1A2027), surfaceContainerHigh = Color(0xFF232A32), surfaceContainerHighest = Color(0xFF2B333C),
        )
        val LIGHT = lightColorScheme(
            primary = Color(0xFF7A5900), onPrimary = Color.White,
            primaryContainer = Color(0xFFFFDE9C), onPrimaryContainer = Color(0xFF261A00),
            secondaryContainer = Color(0xFFD3E6F5), onSecondaryContainer = Color(0xFF0C1D29),
            background = Color(0xFFFAFAF7), surface = Color(0xFFFAFAF7),
            surfaceContainerLow = Color(0xFFF4F4F0), surfaceContainer = Color(0xFFEEEEE9),
            surfaceContainerHigh = Color(0xFFE8E8E3), surfaceContainerHighest = Color(0xFFE2E2DD),
        )
    }
}
