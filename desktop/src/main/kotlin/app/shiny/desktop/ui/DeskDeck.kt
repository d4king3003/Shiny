package app.shiny.desktop.ui

import androidx.compose.runtime.Composable
import app.shiny.desktop.Playback
import app.shiny.desktop.audio.Sound
import app.shiny.desktop.spotify.SpotifyHub
import kotlinx.coroutines.flow.StateFlow

/** What desktop mode plays from: Shiny's own player, or Spotify on this computer. */
class DeskDeck(
    val spotify: Boolean,
    val playback: StateFlow<Playback>,
    val sound: StateFlow<Sound>,
    val toggle: () -> Unit,
    val next: () -> Unit,
    val previous: () -> Unit,
    val seekTo: (Long) -> Unit,
    val jumpTo: (Int) -> Unit,
    val pause: () -> Unit,
)

fun deskDeck(app: AppServices, nav: Nav): DeskDeck {
    val p = app.player
    return if (nav.deskSpotify) DeskDeck(true, SpotifyHub.playback, SpotifyHub.sound, SpotifyHub::toggle, SpotifyHub::next, SpotifyHub::previous, SpotifyHub::seekTo, SpotifyHub::jumpTo, { if (SpotifyHub.sound.value.playing) SpotifyHub.toggle() })
    else DeskDeck(false, p.playback, p.engine.sound, p::toggle, p::next, p::previous, p::seekTo, p::jumpTo, { p.engine.setPlaying(false) })
}

@Composable
fun deck(): DeskDeck = deskDeck(LocalApp.current, LocalNav.current)
