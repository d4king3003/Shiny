package app.aether

import android.content.Context
import app.aether.core.lyrics.LyricsProvider
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.ProviderAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The listener's own pick of lyrics library for a song (BitChord's "Elegir proveedor de letras"):
 * each library asked on its own, its answer kept for the session, and the pick kept on the phone.
 */
class LyricsChoice(context: Context, private val libraries: () -> List<LyricsProvider>) {
    private val prefs = context.getSharedPreferences("lyrics_choice", Context.MODE_PRIVATE)
    private val answers = ConcurrentHashMap<String, ProviderAnswer>()
    private val _changed = MutableStateFlow(0)

    /** Ticks each time a pick changes, so the words are looked for again. */
    val changed: StateFlow<Int> = _changed

    val providers: List<LyricsProvider> get() = libraries()

    fun chosen(key: String): LyricsProvider? = prefs.getString(key, null)?.let { id -> libraries().firstOrNull { it.id == id } }

    fun choose(key: String, provider: LyricsProvider) {
        prefs.edit().putString(key, provider.id).apply()
        _changed.value++
    }

    /** What [provider] has for the song; a found or missing answer is remembered, a failure asked again next time. */
    suspend fun ask(provider: LyricsProvider, request: LyricsRequest): ProviderAnswer {
        val key = provider.id + "|" + request.key
        answers[key]?.let { return it }
        val answer = withContext(Dispatchers.IO) {
            try {
                withTimeoutOrNull(12_000) { provider.lookup(request) } ?: ProviderAnswer.Failed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProviderAnswer.Failed
            }
        }
        if (answer is ProviderAnswer.Found || answer == ProviderAnswer.NotFound) answers[key] = answer
        return answer
    }
}
