package app.shiny.desktop

import app.shiny.desktop.audio.AnalysisStore
import app.aether.mix.EqMove
import app.aether.mix.FilterMove
import app.aether.mix.SongAnalysis
import app.aether.mix.Transition
import app.aether.mix.TransitionStyle
import app.aether.mix.VolumeCurve
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * "Mezclar toda la playlist": a transition for every pair of songs next to each other in a playlist of the listener's,
 * made from the songs' own measurements, one pair after another in the background (each song has to be measured, which
 * means fetching it once). The transitions the listener already shaped are left as they are. It goes on if the page is
 * left; [progress] says how far along each playlist is.
 */
class AutoMix(private val scope: CoroutineScope, private val library: Library, private val analysis: AnalysisStore) {
    /** Where each playlist being mixed is: pairs done, pairs in all. */
    data class Progress(val done: Int, val total: Int, val made: Int)

    private val _progress = MutableStateFlow<Map<Long, Progress>>(emptyMap())
    val progress: StateFlow<Map<Long, Progress>> = _progress
    private val jobs = HashMap<Long, Job>()

    /** Mixes the playlist [id]; [done] is told how many transitions were made, once it's finished. */
    fun mixAll(id: Long, done: (Int) -> Unit = {}) {
        if (jobs[id]?.isActive == true) return
        jobs[id] = scope.launch(Dispatchers.IO) {
            val p = library.shelf.value.playlist(id) ?: return@launch
            library.setMixing(id, true)
            val pairs = p.tracks.zipWithNext()
            var made = 0
            // The style used at the change before: the next one isn't the same, so the set has variety.
            var previous: app.aether.mix.TransitionStyle? = null
            _progress.update { it + (id to Progress(0, pairs.size, 0)) }
            pairs.forEachIndexed { i, (a, b) ->
                // Asked again each time: the listener may have shaped one meanwhile. Theirs stay; Automix's own are planned again.
                val existing = library.transition(id, a, b)
                if (existing != null && !existing.automatic) previous = existing.style
                if (existing?.automatic != false) {
                    val first = analysis.now(a)
                    val second = analysis.now(b)
                    val length = a.durationMs ?: first?.durationMs ?: 0L
                    if (length > 0 && library.transition(id, a, b)?.automatic != false) {
                        // Automix's, whatever it could plan: planned again next time (better, once both can be measured).
                        val plan = app.aether.mix.DjMix.plan(first, second, length, previous)
                        previous = plan.style
                        library.setTransition(id, a, b, plan.copy(automatic = true, note = plan.note.ifEmpty { "No se pudo medir alguna de las dos canciones: mezcla sencilla de ocho compases." }))
                        made++
                    }
                }
                _progress.update { it + (id to Progress(i + 1, pairs.size, made)) }
            }
            _progress.update { it - id }
            done(made)
        }
    }

    companion object {
        /**
         * The transition a whole playlist is mixed with, pair by pair: the automatic one (eight bars on the beat, the
         * bass changing hands, the beats matched) when the two tempi can be brought together; when they can't, a short
         * fade of four bars with the bass changing hands, so two beats don't fight for long.
         */
        fun forPlaylist(outgoing: SongAnalysis?, incoming: SongAnalysis?, outgoingMs: Long): Transition {
            val auto = Transition.auto(outgoing, incoming, outgoingMs)
            val bpm = outgoing?.bpm
            // Tempi that meet (the same tempo too: nothing to change): the automatic one.
            if (bpm == null || incoming?.bpm == null || Transition.matchSpeed(outgoing, incoming) != null) return auto
            val length = Transition.barsMs(4, bpm)
            val end = auto.outStartMs + auto.lengthMs
            return auto.copy(
                style = TransitionStyle.Fade, volume = VolumeCurve.Linear, eq = EqMove.BassSwapMiddle, filter = FilterMove.None,
                lengthMs = length, outStartMs = Transition.onBeat((end - length).coerceAtLeast(0), outgoing),
            )
        }
    }
}
