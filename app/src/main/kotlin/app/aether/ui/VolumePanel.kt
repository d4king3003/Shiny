package app.aether.ui

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.glass.translucent
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shiny's own volume bar, in place of Android's, while the app is open (Ajustes → «Panel de volumen»): the volume
 * keys move the music's volume and show it here, at the screen's right edge; a slide on the bar sets it too.
 */
object VolumePanel {
    /** The music's volume (0 to 1) and when it was last moved, for the bar to show a while. */
    data class Shown(val level: Float, val at: Long)

    private val _shown = MutableStateFlow<Shown?>(null)
    val shown = _shown.asStateFlow()

    /** A volume key pressed while the app is open: the music's volume a step up or down, without Android's bar. */
    fun press(context: Context, up: Boolean) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        show(am)
    }

    /** The volume set to [level] from a slide on the bar. */
    fun set(context: Context, level: Float) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(level.coerceIn(0f, 1f) * max), 0)
        show(am)
    }

    private fun show(am: AudioManager) {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        _shown.value = Shown(am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max, System.currentTimeMillis())
    }
}

/** The bar itself, for a while after each change. */
@Composable
fun BoxScope.VolumePanelOverlay() {
    val context = LocalContext.current
    val shown by VolumePanel.shown.collectAsStateWithLifecycle()
    var visible by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(shown) {
        val s = shown ?: return@LaunchedEffect
        visible = true
        delay((1_800 - (System.currentTimeMillis() - s.at)).coerceAtLeast(0))
        visible = false
    }
    val level by animateFloatAsState(shown?.level ?: 0f, tween(160), label = "volume")
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)) + slideInHorizontally(tween(260)) { it / 2 },
        exit = fadeOut(tween(260)) + slideOutHorizontally(tween(320)) { it / 2 },
        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
    ) {
        val shape = RoundedCornerShape(26.dp)
        Column(
            Modifier
                .width(52.dp)
                .translucent(shape, lit = true)
                .padding(vertical = 14.dp)
                .semantics { contentDescription = "Volumen ${Math.round(level * 100)} por ciento" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Txt("${Math.round(level * 100)}", Type.Label, color = Ink.White, maxLines = 1)
            Spacer(Modifier.height(10.dp))
            // The bar: filled from the bottom to the volume; a slide sets it.
            Box(
                Modifier
                    .width(10.dp)
                    .height(180.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Ink.White.copy(alpha = 0.14f))
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, _ ->
                            change.consume()
                            VolumePanel.set(context, 1f - change.position.y / size.height)
                        }
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(level.coerceIn(0f, 1f)).background(Ink.White))
            }
            Spacer(Modifier.height(10.dp))
            app.aether.core.designsystem.component.Icon(app.aether.core.designsystem.component.Glyph.Speaker, size = 16.dp, color = if (level == 0f) Ink.Dim else Ink.Grey)
        }
    }
}
