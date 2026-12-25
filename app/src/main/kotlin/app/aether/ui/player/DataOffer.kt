package app.aether.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.NetworkChoice
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackState
import app.aether.ui.LocalActions
import app.aether.ui.common.LocalContainer

/**
 * What a song that couldn't play says under its title. When the reason is the connection, it offers the way out:
 * on a Wi-Fi without internet, the mobile data (the song plays again as soon as it's on); with no network at all,
 * the phone's own switches for Wi-Fi and data.
 */
@Composable
internal fun FailedLine(state: PlaybackState, align: TextAlign? = null) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val offer by container.network.offer.collectAsStateWithLifecycle()
    when (offer) {
        NetworkChoice.Offer.None -> Txt(state.error ?: "No se pudo reproducir", Type.Meta, color = Ink.Grey, align = align, maxLines = 1)
        NetworkChoice.Offer.UseMobile -> Txt(
            "El Wi-Fi no tiene internet · Usar datos",
            Type.Meta,
            Modifier.clickable { container.network.useMobile { on -> if (on) actions.playback.toggle() } },
            color = Ink.White,
            align = align,
            maxLines = 1,
        )
        NetworkChoice.Offer.TurnOn -> Txt(
            "Sin conexión · Activar datos o Wi-Fi",
            Type.Meta,
            Modifier.clickable { container.network.openSwitches() },
            color = Ink.White,
            align = align,
            maxLines = 1,
        )
    }
}
