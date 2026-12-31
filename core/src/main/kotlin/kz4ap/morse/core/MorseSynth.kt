package kz4ap.morse.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Turns items into 16-bit mono samples. Edges are raised cosines of [riseSeconds] (0 to 100%), and
 * marks are timed between their half-amplitude points, so the rise time does not change the weight.
 * Sample positions come from one running fractional clock, so rounding never accumulates.
 */
class MorseSynth(
    private val sampleRate: Int,
    private val toneHz: Double,
    private val riseSeconds: Double,
    private val amplitude: Double,
) {
    private var clock = 0.0
    private var written = 0L

    /** [gapUnitSeconds] is the unit for the gap after the character, which Farnsworth timing makes longer. */
    fun render(pattern: String, gapUnits: Double, unitSeconds: Double, gapUnitSeconds: Double = unitSeconds): ShortArray {
        val unit = unitSeconds * sampleRate
        val gap = gapUnits * gapUnitSeconds * sampleRate
        val out = ShortArray((clock + Timing.patternUnits(pattern) * unit + gap).roundToLong().minus(written).toInt())
        // An edge longer than a dit would never reach full amplitude.
        val rise = min(riseSeconds * sampleRate, unit)
        pattern.forEachIndexed { n, element ->
            val length = if (element == '-') 3 * unit else unit
            mark(out, clock, length, rise)
            clock += length + if (n < pattern.length - 1) Timing.ELEMENT_GAP * unit else gap
        }
        written += out.size
        return out
    }

    private fun mark(out: ShortArray, start: Double, length: Double, rise: Double) {
        val total = length + rise
        val first = (start - written).roundToInt()
        val w = 2 * PI * toneHz / sampleRate
        for (n in 0 until total.roundToInt()) {
            if (first + n !in out.indices) continue
            val edge = min(n.toDouble(), total - n)
            val envelope = if (edge < rise) 0.5 * (1 - cos(PI * edge / rise)) else 1.0
            out[first + n] = (amplitude * envelope * sin(w * n) * Short.MAX_VALUE).roundToInt().toShort()
        }
    }
}
