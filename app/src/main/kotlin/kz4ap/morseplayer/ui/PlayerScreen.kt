package kz4ap.morseplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kz4ap.morse.core.Match
import kz4ap.morse.core.TextSearch
import kz4ap.morseplayer.MorseApp
import kz4ap.morseplayer.PlayerState
import kz4ap.morseplayer.R
import kz4ap.morseplayer.Sending
import kz4ap.morseplayer.sendingAt

@Composable
fun PlayerScreen(app: MorseApp, onBack: () -> Unit, onSettings: () -> Unit) {
    val state by app.engine.state.collectAsStateWithLifecycle()
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var following by remember { mutableStateOf(true) }
    var picked by remember(state.script) { mutableStateOf<Sending?>(null) }
    var finding by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var matches by remember(state.script) { mutableStateOf<List<Match>?>(null) }
    var matchAt by remember { mutableIntStateOf(0) }
    // Shows text that is being held back, until the listener returns to the current word or presses play.
    var peeking by remember { mutableStateOf(false) }
    LaunchedEffect(state.playing) { if (state.playing && following) peeking = false }
    val holding = settings.hideUnsent && !peeking && !finding
    val revealed = remember(state.script, state.sending, holding, settings.recallWords) {
        if (holding) revealed(state, settings.recallWords) else null
    }
    val found = if (finding) matches?.getOrNull(matchAt) else null
    fun show(i: Int) {
        val script = state.script ?: return
        val list = matches ?: return
        matchAt = i.mod(list.size)
        picked = sendingAt(script, list[matchAt].start)
        following = false
        peeking = true
    }
    fun follow() {
        picked = null
        peeking = false
        following = true
    }
    val search by produceState<TextSearch?>(null, state.script, finding) {
        val script = state.script
        value = if (finding && script != null) withContext(Dispatchers.Default) { TextSearch(script) } else null
    }
    LaunchedEffect(search, query) {
        val s = search ?: return@LaunchedEffect
        delay(200)
        val list = withContext(Dispatchers.Default) { s.find(query) }
        matches = list.takeIf { query.trim().length >= 2 }
        picked = null
        // Begin with the first one after the place being played.
        if (list.isNotEmpty()) show(list.indexOfFirst { it.start >= app.engine.state.value.pos }.coerceAtLeast(0))
    }
    BackHandler(finding) { finding = false }
    fun playFrom(pos: Int) {
        finding = false
        follow()
        app.engine.playFrom(pos)
    }

    LaunchedEffect(snackbar) {
        app.engine.state.collect { s ->
            s.message?.let {
                app.engine.messageShown()
                snackbar.showSnackbar(it)
            }
        }
    }

    Page(
        state.book?.title ?: "Player", onBack, snackbar,
        actions = {
            TextButton({ app.settings.update { it.copy(showAsSent = !it.showAsSent) } }) {
                Text(if (settings.showAsSent) "As sent" else "Original")
            }
            IconAction(R.drawable.ic_search, "Find in the book") { finding = true }
            IconAction(R.drawable.ic_list, "Details") { showDetails = true }
            IconAction(R.drawable.ic_settings, "Settings", onSettings)
        },
        bottomBar = {
            Controls(
                state, revealed, settings.backChars, settings.forwardChars, following,
                onToggle = app.engine::toggle, onRewind = app.engine::back, onForward = app.engine::forward,
                onSpeed = { app.engine.setSpeed(state.wpm + it) },
                onFurthest = { follow(); app.engine.goTo(state.furthest) },
            )
        },
        topBar = if (!finding) null else ({
            FindBar(query, matches?.size, matchAt, { query = it }, onStep = { show(matchAt + it) }, onClose = { finding = false })
        }),
    ) { padding ->
        val script = state.script
        if (state.unreadable) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), Alignment.Center) {
                Text("This book could not be opened. Delete it from the list of books, then add it again.", textAlign = TextAlign.Center)
            }
        } else if (script == null) {
            Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) { CircularProgressIndicator() }
        } else {
            Box(Modifier.fillMaxSize()) {
                Reader(
                    script, state.sending, settings.showAsSent, settings.textSize, padding, following, picked, found, revealed,
                    onScrolledAway = { following = false },
                    // Tapping the same word again lets go of it.
                    onPick = { pos ->
                        picked = sendingAt(script, pos).takeIf { it?.word != picked?.word || it?.paragraph != picked?.paragraph }
                        // Hold still, or the word would scroll away while Morse is playing.
                        if (picked != null) following = false
                    },
                    onPlayFrom = ::playFrom,
                    onNote = { note = script.text.substring(it.start, it.end).trim().removeSurrounding("[", "]") },
                )
                // Over the text, so that nothing moves when they come and go.
                val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = maxOf(padding.calculateBottomPadding(), keyboard) + 8.dp), Arrangement.spacedBy(8.dp),
                ) {
                    picked?.let { ElevatedButton({ playFrom(it.srcStart) }) { Text("Play from here") } }
                    if (revealed != null && picked == null && (!following || !state.playing)) ElevatedButton({ peeking = true }) { Text("Show text") }
                    if (!following) ElevatedButton({ follow() }) { Text("Scroll to current word") }
                }
            }
        }
    }

    note?.let {
        AlertDialog(
            onDismissRequest = { note = null },
            title = { Text("Note") },
            text = { Text(it, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ note = null }) { Text("Close") } },
        )
    }
    state.book?.takeIf { showDetails }?.let { book ->
        BookDetails(
            app, book.id, state.pos,
            onGo = { showDetails = false; follow(); app.engine.goTo(it) }, onClose = { showDetails = false },
        )
    }
}

/** What to show of a book whose text is being held back. */
private fun revealed(state: PlayerState, recallWords: Int): Revealed? {
    val script = state.script ?: return null
    // At the end of the book everything has been sent.
    val at = state.sending ?: return null
    val held = script.wordBefore(at.paragraph, at.sentIndex, recallWords)
    val newest = script.wordBefore(at.paragraph, at.sentIndex, recallWords + 1)
    return Revealed(held?.second?.srcStart ?: 0, newest?.let { (p, w) -> Sending(p, w.sentStart, w.srcStart, w.srcEnd, w, false) })
}

/** Finds text in the book. [count] is null until there is something to look for. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindBar(query: String, count: Int?, at: Int, onQuery: (String) -> Unit, onStep: (Int) -> Unit, onClose: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    // The last search comes back selected, so that typing replaces it.
    var field by remember { mutableStateOf(TextFieldValue(query, TextRange(0, query.length))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val clear = Color.Transparent
    TopAppBar(
        navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Close search", onClose) },
        title = {
            TextField(
                field, { field = it; onQuery(it.text) }, Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text("Find in the book", maxLines = 1) },
                suffix = { if (count != null) Text(if (count == 0) "None" else "${at + 1} of $count", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true, textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = clear, unfocusedContainerColor = clear, focusedIndicatorColor = clear, unfocusedIndicatorColor = clear,
                ),
            )
        },
        actions = {
            if (count != null && count > 1) {
                IconAction(R.drawable.ic_up, "Previous match") { onStep(-1) }
                IconAction(R.drawable.ic_down, "Next match") { onStep(1) }
            }
        },
    )
}

@Composable
private fun Controls(
    state: PlayerState, revealed: Revealed?, backChars: Int, forwardChars: Int, following: Boolean,
    onToggle: () -> Unit, onRewind: () -> Unit, onForward: () -> Unit,
    onSpeed: (Double) -> Unit, onFurthest: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NowSending(state, revealed)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                FilledTonalIconButton(onRewind, Modifier.size(72.dp)) {
                    Icon(painterResource(R.drawable.ic_back), "Back $backChars characters", Modifier.size(36.dp))
                }
                FilledIconButton(onToggle, Modifier.size(84.dp)) {
                    Icon(
                        painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play),
                        if (state.playing) "Pause" else "Play", Modifier.size(48.dp),
                    )
                }
                FilledTonalIconButton(onForward, Modifier.size(72.dp)) {
                    Icon(painterResource(R.drawable.ic_forward), "Forward $forwardChars characters", Modifier.size(36.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ onSpeed(-0.5) }) { Text("−", fontSize = 22.sp) }
                    Text("%.2f wpm".format(state.wpm))
                    TextButton({ onSpeed(0.5) }) { Text("+", fontSize = 22.sp) }
                }
                // Only worth offering once it is further than a few back presses.
                if (following && state.furthest > state.pos + 10 * backChars) TextButton(onFurthest) { Text("Go to furthest") }
            }
        }
    }
}

/** The word on the air, with the current character picked out, or the last one to appear if text is being held back. */
@Composable
private fun NowSending(state: PlayerState, revealed: Revealed?) {
    val sending = if (revealed == null) state.sending else revealed.newest
    val script = state.script
    val highlight = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    val text = buildAnnotatedString {
        val word = sending?.word
        when {
            state.speaking -> append("Reading aloud")
            sending != null && sending.isBreak -> withStyle(highlight) { append("BT") }
            word == null || script == null -> append(" ")
            else -> {
                append(script.render(sending.paragraph).sent, word.sentStart, word.sentEnd)
                val i = sending.sentIndex - word.sentStart
                if (revealed == null && i in 0 until length) addStyle(highlight, i, i + 1)
            }
        }
    }
    Text(
        text, Modifier.padding(vertical = 4.dp), fontFamily = FontFamily.Monospace, fontSize = 24.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
