package app.aether.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.aether.core.designsystem.art.LocalPageColour
import app.aether.core.designsystem.art.rememberPageColour
import app.aether.core.model.Artwork

/**
 * A page (a playlist, an album, an artist) on the colour of its picture, when Color is on: its ground
 * behind everything, and its accent for what's lit on it. In black and white, the page as it was.
 */
@Composable
fun TintedPage(artwork: Artwork?, content: @Composable () -> Unit) {
    val colour = artwork?.let { rememberPageColour(it) }
    CompositionLocalProvider(LocalPageColour provides colour) {
        Box(Modifier.fillMaxSize().then(if (colour != null) Modifier.background(colour.ground) else Modifier.background(Color.Transparent))) { content() }
    }
}
