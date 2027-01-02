package kz4ap.morseplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.roundToInt
import kz4ap.morse.core.MAX_WPM
import kz4ap.morse.core.MIN_WPM
import kz4ap.morse.core.MorseCode
import kz4ap.morse.core.Timing
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.Settings
import kz4ap.morseplayer.languageName

@Composable
fun SettingsScreen(app: MorseApp, onBack: () -> Unit, onAbbreviations: () -> Unit, onCharacters: () -> Unit, onVoice: () -> Unit, onAbout: () -> Unit) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val state by app.engine.state.collectAsStateWithLifecycle()
    val abbreviations by app.library.abbreviations.collectAsStateWithLifecycle()
    val characters by app.library.charMap.collectAsStateWithLifecycle()
    fun set(change: (Settings) -> Settings) = app.settings.update(change)

    Page("Settings", onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Heading("Speed")
            NumberRow("Speed now", if (s.farnsworth) "wpm overall, PARIS timing" else "wpm, PARIS timing", state.wpm, MIN_WPM..MAX_WPM, 2) { app.engine.setSpeed(it) }
            SwitchRow("Farnsworth spacing", "Faster characters with longer gaps between them, for building up speed", s.farnsworth) { v -> set { it.copy(farnsworth = v) } }
            if (s.farnsworth) {
                NumberRow("Character speed", farnsworthSummary(state.wpm, s.characterWpm), s.characterWpm, MIN_WPM..MAX_WPM, 2) { v -> set { it.copy(characterWpm = v) } }
            }
            RampRow(s.rampStep, s.rampMinutes) { step, minutes -> set { it.copy(rampStep = step ?: it.rampStep, rampMinutes = minutes ?: it.rampMinutes) } }

            Heading("Back and forward")
            NumberRow("Back button", "characters, then to the start of that word", s.backChars.toDouble(), 1.0..2000.0, 0) { v -> set { it.copy(backChars = v.toInt()) } }
            NumberRow("Forward button", "characters", s.forwardChars.toDouble(), 1.0..2000.0, 0) { v -> set { it.copy(forwardChars = v.toInt()) } }
            NumberRow("Double-tap back to hear it", "milliseconds allowed between the two taps. 0 turns this off. Three or more quick taps just go back.", s.doubleTapMs.toDouble(), 0.0..1500.0, 0) { v -> set { it.copy(doubleTapMs = v.toInt()) } }
            val language = app.engine.speechLanguage
            LinkRow("Voice", "${languageName(language)}: ${if (language in s.voices) "chosen in this app" else "the phone's default"}", onVoice)
            SliderRow("Voice speed", "%.1f×".format(s.voiceRate), s.voiceRate, 0.5..3.0, 24) { v -> set { it.copy(voiceRate = (v * 10).roundToInt() / 10.0) } }

            Heading("Text")
            SliderRow("Chance of abbreviating", "${(s.abbreviate * 100).roundToInt()}%", s.abbreviate, 0.0..1.0, 19) { v -> set { it.copy(abbreviate = (v * 20).roundToInt() / 20.0) } }
            LinkRow("Abbreviations", "${abbreviations.entries.size} entries", onAbbreviations)
            LinkRow("Characters", "${characters.entries.size} substitutions for symbols and accents", onCharacters)
            NoteRow("Notes marked * or †", "Usually asides from the author", s.sendFootnotes, s.markFootnotes) { send, mark -> set { it.copy(sendFootnotes = send, markFootnotes = mark) } }
            NoteRow("Other notes that explain something", "Numbered footnotes and endnotes that read like sentences", s.sendComments, s.markComments) { send, mark -> set { it.copy(sendComments = send, markComments = mark) } }
            NoteRow("Other notes that only cite a source", "Often hundreds in a book", s.sendCitations, s.markCitations) { send, mark -> set { it.copy(sendCitations = send, markCitations = mark) } }
            MarkRow(s.noteMark) { v -> set { it.copy(noteMark = v) } }
            SwitchRow("Send BT between paragraphs", "One per blank line, up to three at a chapter", s.paragraphBreaks) { v -> set { it.copy(paragraphBreaks = v) } }
            NumberRow("Extra pause after BT", "dit lengths, added to the usual 7", s.extraBreakUnits.toDouble(), 0.0..100.0, 0) { v -> set { it.copy(extraBreakUnits = v.toInt()) } }

            Heading("Sound and display")
            NumberRow("Tone", "Hz", s.toneHz.toDouble(), 200.0..1500.0, 0) { v -> set { it.copy(toneHz = v.toInt()) } }
            SliderRow("Rise and fall time", "%.1f ms".format(s.riseMs), s.riseMs, 1.0..10.0, 17) { v -> set { it.copy(riseMs = (v * 2).roundToInt() / 2.0) } }
            SwitchRow(
                "Hide text until it is sent", "Copy by ear, then check. To look ahead, pause or scroll, then tap Show text.", s.hideUnsent,
            ) { v -> set { it.copy(hideUnsent = v) } }
            if (s.hideUnsent) {
                NumberRow("Words to wait", "before a word appears, to give you time to recall it", s.recallWords.toDouble(), 0.0..20.0, 0) { v -> set { it.copy(recallWords = v.toInt()) } }
            }
            SliderRow("Text size", "${s.textSize}", s.textSize.toDouble(), 12.0..40.0, 27) { v -> set { it.copy(textSize = v.roundToInt()) } }

            Heading("About")
            LinkRow("About and licenses", "Version ${appVersion(LocalContext.current)}", onAbout, "Open")
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
)

@Composable
private fun NumberRow(title: String, about: String, value: Double, range: ClosedFloatingPointRange<Double>, decimals: Int, onChange: (Double) -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(about) },
    trailingContent = { NumberField(value, range, decimals, Modifier.width(110.dp), onChange = onChange) },
)

/**
 * The value is applied when editing ends, by the keyboard's Done key or by leaving the field or the screen.
 * Until then [onTyping] gets each valid number typed, and null once editing ends.
 */
@Composable
private fun NumberField(
    value: Double, range: ClosedFloatingPointRange<Double>, decimals: Int, modifier: Modifier,
    onTyping: (Double?) -> Unit = {}, onChange: (Double) -> Unit,
) {
    val focus = LocalFocusManager.current
    val shown = String.format(Locale.ROOT, "%.${decimals}f", value).let { if (decimals > 0) it.trimEnd('0').trimEnd('.') else it }
    var typed by remember { mutableStateOf<String?>(null) }
    fun parse(s: String?) = s?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in range && (decimals > 0 || it % 1.0 == 0.0) }
    val number = parse(typed)
    val apply by rememberUpdatedState {
        if (number != null) onChange(number)
        typed = null
        onTyping(null)
    }
    DisposableEffect(Unit) { onDispose { apply() } }
    OutlinedTextField(
        typed ?: shown, { typed = it; onTyping(parse(it)) },
        modifier.onFocusChanged { if (!it.isFocused) apply() },
        textStyle = MaterialTheme.typography.bodyLarge,
        isError = typed != null && number == null, singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (decimals == 0) KeyboardType.Number else KeyboardType.Decimal, imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

/** The two numbers that set how fast the speed rises, as one sentence, and what they amount to. */
@Composable
private fun RampRow(step: Double, minutes: Double, onChange: (step: Double?, minutes: Double?) -> Unit) {
    var typedStep by remember { mutableStateOf<Double?>(null) }
    var typedMinutes by remember { mutableStateOf<Double?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Speed up as you listen", style = MaterialTheme.typography.bodyLarge)
        // Wraps when the phone's text size is large.
        FlowRow(
            Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Add")
            NumberField(step, 0.0..5.0, 3, Modifier.width(84.dp).semantics { contentDescription = "wpm to add" }, { typedStep = it }) { onChange(it, null) }
            Text("wpm every")
            NumberField(minutes, 0.1..600.0, 1, Modifier.width(84.dp).semantics { contentDescription = "minutes between increases" }, { typedMinutes = it }) { onChange(null, it) }
            Text("minutes")
        }
        Text(
            rampSummary(typedStep ?: step, typedMinutes ?: minutes),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun farnsworthSummary(wpm: Double, characterWpm: Double): String {
    if (characterWpm <= wpm) return "wpm. No effect now, because the overall speed is already this fast. Raise this or lower \"Speed now\"."
    val stretch = Timing.gapUnitSeconds(wpm, characterWpm) / Timing.unitSeconds(characterWpm)
    return "wpm. The gaps between letters and words are %.1f times the usual length for this speed.".format(stretch)
}

private fun rampSummary(step: Double, minutes: Double): String {
    if (step == 0.0) return "At 0, the speed stays the same. For a slow, steady push, try 0.01."
    val perWpm = minutes / step
    val time = when {
        perWpm < 1.5 -> "%.0f seconds".format(perWpm * 60)
        perWpm < 90 -> "%.0f minutes".format(perWpm)
        perWpm < 600 -> "%.1f hours".format(perWpm / 60)
        else -> "%.0f hours".format(perWpm / 60)
    }
    return "The speed rises smoothly, by 1 wpm in about $time of listening. Text you replay does not count."
}

@Composable
private fun SliderRow(title: String, shown: String, value: Double, range: ClosedFloatingPointRange<Double>, steps: Int, onChange: (Double) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(shown)
        }
        Slider(value.toFloat(), { onChange(it.toDouble()) }, valueRange = range.start.toFloat()..range.endInclusive.toFloat(), steps = steps)
    }
}

@Composable
private fun SwitchRow(title: String, about: String, value: Boolean, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(about) },
    trailingContent = { Switch(value, onChange) },
    modifier = Modifier.fillMaxWidth().clickable { onChange(!value) },
)

/** A note is sent in full, marked by a short word, or passed over. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteRow(title: String, about: String, send: Boolean, mark: Boolean, onChange: (send: Boolean, mark: Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val chosen = if (send) 0 else if (mark) 1 else 2
            listOf("Send", "Mark", "Leave out").forEachIndexed { i, label ->
                SegmentedButton(i == chosen, { onChange(i == 0, i == 1) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
            }
        }
    }
}

@Composable
private fun MarkRow(value: String, onChange: (String) -> Unit) {
    var typed by remember { mutableStateOf(value) }
    fun clean(s: String) = s.trim().uppercase(Locale.ROOT)
    val ok = clean(typed).let { it.isNotEmpty() && it.all(MorseCode::canSend) }
    ListItem(
        headlineContent = { Text("Mark to send") },
        supportingContent = { Text("Sent as a word where a marked note is. Open the app and tap it to read the note.") },
        trailingContent = {
            OutlinedTextField(
                typed, { typed = it; if (clean(it).let { m -> m.isNotEmpty() && m.all(MorseCode::canSend) }) onChange(clean(it)) },
                Modifier.width(110.dp), isError = !ok, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge,
            )
        },
    )
}

@Composable
private fun LinkRow(title: String, about: String, onClick: () -> Unit, action: String = "Edit") = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(about) },
    trailingContent = { Text(action, color = MaterialTheme.colorScheme.primary) },
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
)
