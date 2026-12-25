// The equaliser's filters ported from the phone (player/.../Equaliser.kt, after PODIUM's
// EqualizerProcessor, GPL-3.0); the crossfade's rules copied from player/.../Crossfade.kt (PODIUM, GPL-3.0).
package app.shiny.desktop.audio

import app.aether.core.model.EqMath
import app.aether.core.model.EqProfile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * One profile's filters at the mixing rate, with each channel's memory (transposed direct form II).
 * Everything is lowered first by the curve's highest point, so a boost can't clip.
 */
internal class EqFilters(profile: EqProfile) {
    private val b0: DoubleArray
    private val b1: DoubleArray
    private val b2: DoubleArray
    private val a1: DoubleArray
    private val a2: DoubleArray
    private val headroom: Float
    private val bands: Int
    private val z1: DoubleArray
    private val z2: DoubleArray

    init {
        val fs = MixRate.toDouble()
        val audible = profile.filters.filter { it.hz < fs * 0.45 }
        val c = audible.map { EqMath.coefficients(it, fs) }
        bands = c.size
        b0 = DoubleArray(bands) { c[it][0] }
        b1 = DoubleArray(bands) { c[it][1] }
        b2 = DoubleArray(bands) { c[it][2] }
        a1 = DoubleArray(bands) { c[it][3] }
        a2 = DoubleArray(bands) { c[it][4] }
        headroom = 10.0.pow(-EqMath.peakDb(audible, fs).coerceAtLeast(0.0) / 20).toFloat()
        z1 = DoubleArray(bands * MixChannels)
        z2 = DoubleArray(bands * MixChannels)
    }

    fun process(channel: Int, sample: Float): Float {
        var x = (sample * headroom).toDouble()
        val base = channel * bands
        for (b in 0 until bands) {
            val i = base + b
            val y = b0[b] * x + z1[i]
            z1[i] = b1[b] * x - a1[b] * y + z2[i]
            z2[i] = b2[b] * x - a2[b] * y
            x = y
        }
        return x.toFloat()
    }

    fun clear() {
        z1.fill(0.0)
        z2.fill(0.0)
    }
}

/**
 * The equaliser in the mix. With nothing to do the sound passes through untouched, sample for sample.
 * A change of profile is crossfaded over [SwapSeconds], so it never clicks. Engine thread only, except
 * [update], which any thread may call.
 */
internal class Equaliser {
    @Volatile private var wanted: EqProfile? = null
    @Volatile private var changed = false
    private var live: EqFilters? = null
    private var leaving: EqFilters? = null
    private var fadeLeft = 0
    private val fadeFrames = (MixRate * SwapSeconds).toInt()

    /** From any thread: what the sound should go through; null (or a profile that changes nothing) for nothing. */
    fun update(profile: EqProfile?) {
        val audible = profile?.takeIf { it.shaping }
        if (audible == wanted) return
        wanted = audible
        changed = true
    }

    /** Shapes [frames] stereo frames of [samples] in place. */
    fun process(samples: FloatArray, frames: Int) {
        if (changed) {
            changed = false
            leaving = live
            live = wanted?.let(::EqFilters)
            fadeLeft = fadeFrames
        }
        val now = live
        val old = leaving
        if (now == null && old == null) return
        for (f in 0 until frames) {
            val fading = fadeLeft > 0
            val mix = if (fading) 1f - fadeLeft.toFloat() / fadeFrames else 1f
            for (ch in 0 until MixChannels) {
                val i = f * MixChannels + ch
                val x = samples[i]
                val shaped = now?.process(ch, x) ?: x
                samples[i] = if (fading) {
                    val was = old?.process(ch, x) ?: x
                    was + (shaped - was) * mix
                } else shaped
            }
            if (fading && --fadeLeft == 0) leaving = null
        }
    }

    /** After a seek or another song: the filters' memory of what came before is let go. */
    fun clear() {
        live?.clear()
        leaving = null
        fadeLeft = 0
    }

    private companion object {
        const val SwapSeconds = 0.03
    }
}

/**
 * When to crossfade (the phone's own rules). Never across songs that run into each other on an
 * album, and never on songs too short for the overlap.
 */
object CrossfadeRules {
    /** The lengths offered, in seconds; 0 is off. */
    val Choices = listOf(0, 2, 4, 6, 8, 12)

    data class Song(val album: String?, val trackNumber: Int?, val durationMs: Long?)

    fun applies(seconds: Int, current: Song, next: Song?): Boolean {
        if (seconds <= 0 || next == null) return false
        val overlap = seconds * 1_000L
        if ((current.durationMs ?: 0) < overlap * 3 || (next.durationMs ?: 0) < overlap * 3) return false
        return !gapless(current, next)
    }

    /** The next track of the same album: they're mastered to run into each other. */
    fun gapless(current: Song, next: Song): Boolean {
        val album = current.album ?: return false
        if (album != next.album) return false
        val a = current.trackNumber ?: return false
        val b = next.trackNumber ?: return false
        return b == a + 1
    }

    /** Equal-power curves: the outgoing song's volume [p] of the way through the fade… */
    fun fadeOut(p: Float): Float = cos(p.coerceIn(0f, 1f) * (PI.toFloat() / 2))

    /** …and the incoming song's. Together they keep the loudness steady. */
    fun fadeIn(p: Float): Float = sin(p.coerceIn(0f, 1f) * (PI.toFloat() / 2))
}
