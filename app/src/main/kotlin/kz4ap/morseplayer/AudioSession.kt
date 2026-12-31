package kz4ap.morseplayer

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.util.ArrayDeque
import kz4ap.morse.core.BookScript
import kz4ap.morse.core.MorseItem
import kz4ap.morse.core.MorseSynth
import kz4ap.morse.core.Sequencer
import kz4ap.morse.core.Timing
import kz4ap.morse.core.rampedWpm

/**
 * One uninterrupted run of Morse from [start] until [stop] or the end of the book. A thread
 * generates sound up to [AHEAD_SECONDS] ahead; [current] says what is being heard now.
 */
class AudioSession(
    private val script: BookScript,
    private val start: Int,
    /** Which letter of an abbreviation at [start] to begin with. */
    private val sentIndex: Int,
    private val wpm: Double,
    /** Speed rises only for text at or beyond this offset, so replays do not count. */
    private val rampFrom: Int,
    private val settings: Settings,
    private val onEnd: (failed: Boolean) -> Unit,
) {
    class Mark(val frame: Long, val item: MorseItem, val wpm: Double)

    private val main = Handler(Looper.getMainLooper())
    private val marks = ArrayDeque<Mark>()
    private var heard: Mark? = null
    @Volatile private var stopped = false
    @Volatile private var track: AudioTrack? = null
    private val timestamp = AudioTimestamp()
    private var timestampAt = 0L
    private var timestampValid = false
    private val thread = Thread(::run, "morse-audio")

    fun begin() = thread.start()

    /** Silences the output at once. */
    fun stop() {
        stopped = true
        synchronized(this) {
            runCatching { track?.pause(); track?.flush() }
        }
    }

    /** The latest character whose sound has started, or null before the first one. Main thread only. */
    fun current(): Mark? {
        val frame = framesHeard()
        synchronized(marks) {
            while (marks.isNotEmpty() && marks.first().frame <= frame) heard = marks.removeFirst()
        }
        return heard
    }

    private fun framesHeard(): Long = synchronized(this) {
        val t = track ?: return -1
        runCatching {
            val now = System.nanoTime()
            // The timestamp accounts for output delay, Bluetooth included, where the device reports it.
            if (now - timestampAt > 500_000_000L) {
                timestampAt = now
                timestampValid = t.getTimestamp(timestamp) && timestamp.framePosition > 0
            }
            val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            if (!timestampValid) head
            else minOf(head, timestamp.framePosition + (now - timestamp.nanoTime) * RATE / 1_000_000_000L)
        }.getOrDefault(-1)
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val failed = runCatching { play() }.isFailure
        synchronized(this) {
            track?.release()
            track = null
        }
        if (!stopped) main.post { if (!stopped) onEnd(failed) }
    }

    private fun play() {
        val bufferBytes = maxOf(
            2 * AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
            2 * RATE * AHEAD_SECONDS,
        )
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        // Begin once half a second is ready. The rest of the buffer is opened when sound is running.
        t.setBufferSizeInFrames(RATE / 2)
        if (Build.VERSION.SDK_INT >= 31) t.setStartThresholdInFrames(RATE / 2)
        var filling = false
        synchronized(this) {
            track = t
            if (!stopped) t.play()
        }

        // Bluetooth links swallow the first moments of sound after silence.
        var frame = write(t, ShortArray(RATE * LEAD_IN_MS / 1000))
        val synth = MorseSynth(RATE, settings.toneHz.toDouble(), settings.riseMs / 1000, AMPLITUDE)
        val sequencer = Sequencer(script, start, sentIndex)
        var speed = wpm
        while (!stopped) {
            val item = sequencer.next() ?: break
            if (!filling && t.playbackHeadPosition > 0) {
                t.setBufferSizeInFrames(t.bufferCapacityInFrames)
                filling = true
            }
            val characterWpm = if (settings.farnsworth) maxOf(settings.characterWpm, speed) else speed
            val unit = Timing.unitSeconds(characterWpm)
            val gapUnit = Timing.gapUnitSeconds(speed, characterWpm)
            if (item.srcStart >= rampFrom) {
                speed = rampedWpm(speed, item.seconds(unit, gapUnit), settings.rampStep, settings.rampMinutes)
            }
            synchronized(marks) { marks.addLast(Mark(frame, item, speed)) }
            frame += write(t, synth.render(item.pattern, item.gapUnits, unit, gapUnit))
        }
        if (stopped) return
        // Push the last sounds through, then wait until they have been heard.
        write(t, ShortArray(RATE / 2))
        val deadline = System.nanoTime() + (AHEAD_SECONDS + 5) * 1_000_000_000L
        while (!stopped && System.nanoTime() < deadline && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < frame) {
            Thread.sleep(20)
        }
    }

    private fun write(t: AudioTrack, samples: ShortArray): Long {
        var done = 0
        while (done < samples.size && !stopped) {
            val n = t.write(samples, done, samples.size - done)
            check(n >= 0) { "AudioTrack error $n" }
            done += n
        }
        return samples.size.toLong()
    }

    private companion object {
        const val RATE = 48_000
        const val AMPLITUDE = 0.5
        /** How long the app can be held up without a gap in the sound. Stopping discards it, so nothing waits for it. */
        const val AHEAD_SECONDS = 4
        const val LEAD_IN_MS = 250
    }
}
