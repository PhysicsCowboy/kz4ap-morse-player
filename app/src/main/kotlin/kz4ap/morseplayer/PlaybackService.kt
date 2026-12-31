package kz4ap.morseplayer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps playback alive in the background and connects the lock screen and headset buttons. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, MorsePlayer((application as MorseApp).engine)).setSessionActivity(open)
            .setCallback(ButtonCallback(this)).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

/**
 * Keeps the phone awake while a headset or remote button is handled. Media3 waits out Android's double-press
 * time (300 ms) before it acts on play/pause, and with the screen off the phone could fall asleep in that wait,
 * leaving the press stuck until something else woke it. The engine holds its own wake lock once it plays.
 */
@OptIn(UnstableApi::class)
private class ButtonCallback(context: Context) : MediaSession.Callback {
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "morseplayer:button").apply { setReferenceCounted(false) }

    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
        wakeLock.acquire(5_000)
        return false // Media3 handles the button as usual.
    }
}

/**
 * Presents the engine to Android as a media player. "Previous" and "rewind" are the back button,
 * "next" and "fast forward" the forward one. The lock screen gets no seek bar on purpose: one stray
 * touch would lose the listener's place.
 */
@OptIn(UnstableApi::class)
private class MorsePlayer(private val engine: MorseEngine) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val scope = MainScope()

    init {
        scope.launch {
            engine.state.map { it.book?.id to it.playing }.distinctUntilChanged().collect { invalidateState() }
        }
    }

    override fun getState(): State {
        val s = engine.state.value
        val builder = State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(s.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setContentPositionMs(PositionSupplier.getConstant(0))
        val book = s.book ?: return builder.setPlaybackState(Player.STATE_IDLE).build()
        val metadata = MediaMetadata.Builder().setTitle(book.title).setArtist(book.author.ifEmpty { "Morse code" }).build()
        val item = MediaItemData.Builder(book.id)
            .setMediaItem(MediaItem.Builder().setMediaId(book.id).setMediaMetadata(metadata).build())
            .setMediaMetadata(metadata)
            .setDurationUs(C.TIME_UNSET)
            .build()
        return builder.setPlaybackState(Player.STATE_READY).setPlaylist(listOf(item)).build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = done { if (playWhenReady) engine.play() else engine.pause() }
    override fun handlePrepare() = done {}
    override fun handleStop() = done { engine.pause() }
    override fun handleRelease() = done { scope.cancel() }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = done {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_BACK -> engine.back()
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_FORWARD -> engine.forward()
        }
    }

    private fun done(action: () -> Unit): ListenableFuture<*> {
        action()
        return Futures.immediateVoidFuture()
    }

    private companion object {
        val COMMANDS: Player.Commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
        ).build()
    }
}

/** Starts the service from a headset button, but only when there is a book to play. */
@OptIn(UnstableApi::class)
class PlayButtonReceiver : MediaButtonReceiver() {
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean =
        (context.applicationContext as MorseApp).engine.state.value.book != null
}
