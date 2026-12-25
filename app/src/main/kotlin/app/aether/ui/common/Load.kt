package app.aether.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import app.aether.Container
import app.aether.core.model.Outcome
import app.aether.core.model.SourceError

val LocalContainer = staticCompositionLocalOf<Container> { error("No container") }

/** A screen's data: on its way, there, or not coming (with why, and what to do). */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Failed(val title: String, val body: String) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

fun SourceError.explain(): Load.Failed = when (this) {
    SourceError.Offline -> Load.Failed("Estás sin conexión", "Conéctate a internet y vuelve a intentarlo. Tu biblioteca sigue reproduciendo lo que hay en este teléfono.")
    SourceError.Network -> Load.Failed("Se perdió la conexión", "Revisa tu red y vuelve a intentarlo.")
    is SourceError.RateLimited -> Load.Failed("El servicio de música está ocupado", "Dale un momento y vuelve a intentarlo.")
    SourceError.AuthRequired -> Load.Failed("Esto no está disponible", "Busca la canción, el álbum o el artista y escúchalo desde ahí.")
    // The session was refused: it ended (signed out elsewhere, or a password changed), not the page.
    SourceError.AuthExpired -> Load.Failed("Esto no está disponible", "Busca la canción, el álbum o el artista y escúchalo desde ahí.")
    is SourceError.NotFound -> Load.Failed("Esto ya no está aquí", "Puede que el servicio de música lo haya quitado.")
    is SourceError.NotPlayable -> Load.Failed("Esto no se puede reproducir ahora", reason ?: "Inténtalo más tarde.")
    SourceError.Unsupported -> Load.Failed("No disponible", "Esta fuente no lo ofrece.")
    is SourceError.Server -> Load.Failed("El servicio de música no respondió", "Inténtalo de nuevo en un momento.")
}

/**
 * Answers kept for a while, so going back to a page shows it at once instead of loading it again.
 * Keys are the request; a failure is never kept.
 */
class Catalog(private val ttlMs: Long = 15 * 60 * 1000L, private val capacity: Int = 200) {
    private class Entry(val at: Long, val value: Any?)
    private val map = object : LinkedHashMap<String, Entry>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > capacity
    }

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    fun <T> peek(key: String): T? = map[key]?.takeIf { System.currentTimeMillis() - it.at < ttlMs }?.value as T?

    @Synchronized
    fun put(key: String, value: Any?) { map[key] = Entry(System.currentTimeMillis(), value) }

    @Synchronized
    fun forget(key: String) { map.remove(key) }

    /** Everything: after signing in or out, every page is the account's (or the guest's) afresh. */
    @Synchronized
    fun clear() { map.clear() }
}

/**
 * Loads [key]'s data once (or takes it from the catalog), and offers a retry. The state survives
 * recomposition; leaving and coming back reads the catalog.
 */
@Composable
fun <T> rememberLoad(key: String, load: suspend () -> Outcome<T>): Pair<Load<T>, () -> Unit> {
    val catalog = LocalContainer.current.catalog
    val attempt = remember(key) { mutableIntStateOf(0) }
    val state: MutableState<Load<T>> = remember(key) {
        mutableStateOf(catalog.peek<T>(key)?.let { Load.Ready(it) } ?: Load.Loading)
    }
    LaunchedEffect(key, attempt.intValue) {
        if (state.value is Load.Ready && attempt.intValue == 0) return@LaunchedEffect
        state.value = Load.Loading
        state.value = when (val r = load()) {
            is Outcome.Ok -> { catalog.put(key, r.value); Load.Ready(r.value) }
            is Outcome.Err -> r.error.explain()
        }
    }
    return state.value to { attempt.intValue++ }
}
