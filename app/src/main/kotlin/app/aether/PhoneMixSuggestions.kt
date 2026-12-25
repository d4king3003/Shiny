package app.aether

import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.mix.SongAnalysis
import app.aether.mix.keyDistance
import app.aether.mix.tempoDistance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/*
 * Songs that mix well with a playlist, as on the computer (desktop/.../MixSuggestions.kt): of its own kind (from the
 * catalogue's radios of its songs, which keep to a style), and measured to be in a key and at a tempo that go with one of
 * its songs. Each is measured from its sound before it's offered, so nothing is suggested on a guess; that means reading
 * each one whole, so it's done on Wi-Fi only.
 */

/** A song that mixes with [with] (one of the playlist's), and why. */
class MixSuggestion(val track: Track, val measured: SongAnalysis, val with: Track, val sameKey: Boolean, val tempoGap: Float) {
    val reason: String get() = "Va con ${with.title}: ${if (sameKey) "mismo tono" else "tono vecino"}, ${if (tempoGap < 0.01f) "mismo tempo" else "tempo parecido"}"
}

class PhoneMixSuggestions(private val scope: CoroutineScope, private val source: () -> MusicSource, private val analysis: PhoneAnalysis) {
    data class State(val found: List<MixSuggestion> = emptyList(), val listened: Int = 0, val total: Int = 0, val searching: Boolean = false, val note: String? = null)

    private val _states = MutableStateFlow<Map<Long, State>>(emptyMap())
    val states: StateFlow<Map<Long, State>> = _states
    private val jobs = HashMap<Long, Job>()
    private val heard = HashMap<Long, MutableSet<String>>()

    /** Looks for songs that mix with the playlist [id]'s [tracks]: up to [wanted], from up to [listen] candidates. */
    fun search(id: Long, tracks: List<Track>, wanted: Int = 10, listen: Int = 40) {
        if (jobs[id]?.isActive == true) return
        jobs[id] = scope.launch(Dispatchers.IO) {
            val before = _states.value[id]?.found.orEmpty().filter { f -> tracks.none { it.id == f.track.id } }
            _states.update { it + (id to State(found = before, searching = true)) }
            val already = heard.getOrPut(id) { HashSet() }
            val mine = tracks.mapNotNull { t -> analysis.now(t)?.let { t to it } }.filter { it.second.bpm != null || it.second.camelot != null }
            if (mine.isEmpty()) {
                _states.update { it + (id to State(before, note = "No pude medir las canciones de la playlist: sin Wi-Fi solo se miden las descargadas.")) }
                return@launch
            }
            val have = tracks.map { it.id.value }.toSet() + already + before.map { it.track.id.value }
            val seeds = mine.map { it.first }.shuffled().take(8)
            val candidates = LinkedHashMap<String, Track>()
            for (seed in seeds) {
                val radio = (source().upNext(seed) as? Outcome.Ok)?.value?.tracks.orEmpty()
                radio.filter { it.available && it.id.value !in have }.take(listen / seeds.size + 4).forEach { candidates.putIfAbsent(it.id.value, it) }
                if (candidates.size >= listen) break
            }
            // Only those that can be read whole now (on Wi-Fi, or kept).
            val pool = candidates.values.filter { analysis.mayFetch(it.id) }.take(listen)
            if (pool.isEmpty()) {
                _states.update { it + (id to State(before, note = if (candidates.isEmpty()) "Ya escuché todas las de su estilo que encontré." else "Conéctate a un Wi-Fi: para sugerir, cada canción se mide entera.")) }
                return@launch
            }
            _states.update { it + (id to State(before, searching = true, total = pool.size)) }
            val found = ArrayList(before)
            pool.forEachIndexed { i, c ->
                already += c.id.value
                val m = analysis.now(c)
                if (m != null) best(c, m, mine)?.let { s -> found += s; found.sortWith(compareBy({ !it.sameKey }, { it.tempoGap })) }
                _states.update { it + (id to State(found.toList(), i + 1, pool.size, searching = i + 1 < pool.size)) }
                if (found.size >= before.size + wanted) { _states.update { it + (id to State(found, i + 1, pool.size)) }; return@launch }
            }
            _states.update { it + (id to State(found.toList(), pool.size, pool.size, note = if (found.size == before.size) "Ninguna de estas ${pool.size} va en tono y tempo con tus canciones. Prueba «Buscar más»." else null)) }
        }
    }

    fun stop(id: Long) { jobs[id]?.cancel(); _states.update { s -> s[id]?.let { s + (id to it.copy(searching = false)) } ?: s } }

    /** Forgets one suggestion (it was added). */
    fun taken(id: Long, track: Track) = _states.update { s -> s[id]?.let { st -> s + (id to st.copy(found = st.found.filter { it.track.id != track.id })) } ?: s }

    companion object {
        /** The playlist song a candidate mixes with best: a key that fits and a tempo within reach; null if none. */
        fun best(c: Track, m: SongAnalysis, mine: List<Pair<Track, SongAnalysis>>): MixSuggestion? = mine.mapNotNull { (t, a) ->
            val key = keyDistance(m.camelot, a.camelot) ?: return@mapNotNull null
            val tempo = tempoDistance(m.bpm, a.bpm)?.takeIf { it <= app.aether.mix.TempoReach } ?: return@mapNotNull null
            MixSuggestion(c, m, t, key == 0, tempo)
        }.minWithOrNull(compareBy({ !it.sameKey }, { it.tempoGap }))
    }
}
