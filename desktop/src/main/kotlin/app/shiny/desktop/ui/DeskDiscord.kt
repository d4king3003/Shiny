package app.shiny.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.model.Artwork
import app.shiny.desktop.discord.DiscordHub
import app.shiny.desktop.discord.DiscordMember
import app.shiny.desktop.discord.DiscordView

private val Green = Color(0xFF3BD17A)
private val Red = Color(0xFFFF5C64)

/** Desktop mode's little Discord: who's in your voice channel, and mute, deafen and leave. */
@Composable
internal fun DeskDiscord(modifier: Modifier) {
    // Connected only while it's open.
    DisposableEffect(Unit) {
        DiscordHub.open()
        onDispose { DiscordHub.close() }
    }
    val view by DiscordHub.view.collectAsState()
    DiscordCard(view, modifier)
}

@Composable
internal fun DiscordCard(view: DiscordView, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(Color(0xE6202428), Color(0xE62B3036)))).border(1.5.dp, DeskRim, shape).padding(14.dp),
    ) {
        when {
            view.linked -> InChannel(view)
            view.busy -> DeskText(view.said ?: "Conectando…", 15.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 3)
            else -> SignIn(view.said)
        }
    }
}

@Composable
private fun InChannel(view: DiscordView) {
    DeskText(view.channel ?: "Discord", 18.sp, weight = FontWeight.SemiBold)
    DeskText(if (view.channel == null) "No estás en un canal de voz" else "Voz conectada", 13.sp, color = if (view.channel == null) Color.White.copy(alpha = 0.6f) else Green)
    if (view.members.isNotEmpty()) LazyColumn(Modifier.padding(top = 10.dp).heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(view.members, key = { it.id }) { Member(it, it.id in view.speaking) }
    }
    view.said?.let { DeskText(it, 12.sp, Modifier.padding(top = 8.dp), Red, maxLines = 3) }
    if (view.canControl) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        Control(if (view.muted) DeskIcon.MicOff else DeskIcon.Mic, view.muted) { DiscordHub.mute() }
        Control(if (view.deafened) DeskIcon.HeadOff else DeskIcon.Head, view.deafened) { DiscordHub.deafen() }
        if (view.channel != null && view.canShare) Control(DeskIcon.Screen, false) { DiscordHub.share() }
        if (view.channel != null) Control(DeskIcon.Leave, true) { DiscordHub.leave() }
    } else DeskText("Discord solo dejó mirar.", 12.sp, Modifier.padding(top = 8.dp), Color.White.copy(alpha = 0.5f))
    if (!view.canShare) Box(Modifier.padding(top = 8.dp).pressable({ DiscordHub.connect(DiscordHub.savedClient, "") }, hover = 0.6f)) {
        DeskText("Permitir compartir pantalla", 12.5.sp, color = Color(0xFF9AA5FF))
    }
    val app = LocalApp.current
    val showing by app.settings.prefs.collectAsState()
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).pressable({ app.settings.change { it.copy(discordPresence = !it.discordPresence) } }, hover = 0.8f), verticalAlignment = Alignment.CenterVertically) {
        DeskText("Mostrar lo que escucho", 12.5.sp, Modifier.weight(1f), Color.White.copy(alpha = 0.8f))
        Box(Modifier.size(8.dp).background(if (showing.discordPresence) Green else Color.White.copy(alpha = 0.25f), CircleShape))
    }
    Box(Modifier.padding(top = 8.dp).pressable({ DiscordHub.forget() }, hover = 0.6f)) { DeskText("Desconectar Discord", 11.5.sp, color = Color.White.copy(alpha = 0.45f)) }
}

@Composable
private fun Member(who: DiscordMember, speaking: Boolean) {
    val ring by animateFloatAsState(if (speaking) 1f else 0f, Motion.fluid(0.2f, 1f, 0.01f))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).border(2.5.dp, Green.copy(alpha = ring.coerceIn(0f, 1f)), CircleShape), contentAlignment = Alignment.Center) {
            Picture(Artwork.single(who.avatar, 64, 64), 64, Modifier.size(31.dp), CircleShape)
        }
        Spacer(Modifier.width(10.dp))
        DeskText(who.name, 14.5.sp, Modifier.weight(1f), if (speaking) Color.White else Color.White.copy(alpha = 0.75f))
        if (who.muted) DeskMark(DeskIcon.MicOff, 16.dp, Red.copy(alpha = 0.85f), Modifier.padding(start = 6.dp))
        if (who.deafened) DeskMark(DeskIcon.HeadOff, 16.dp, Red.copy(alpha = 0.85f), Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Control(mark: DeskIcon, red: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(46.dp).clip(CircleShape).background(if (red) Red.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.1f)).pressable(onClick), contentAlignment = Alignment.Center) {
        DeskMark(mark, 22.dp, if (red) Color(0xFFFF9DA2) else Color.White)
    }
}

@Composable
private fun SignIn(said: String?) {
    var client by remember { mutableStateOf(DiscordHub.savedClient) }
    var secret by remember { mutableStateOf("") }
    DeskText("Conectar Discord", 17.sp, weight = FontWeight.SemiBold)
    DeskText("De tu aplicación en el portal de Discord (OAuth2).", 12.sp, Modifier.padding(top = 2.dp), Color.White.copy(alpha = 0.55f), maxLines = 2)
    Field("Client ID", client, false) { client = it }
    Field(if (DiscordHub.savedClient.isEmpty()) "Client Secret" else "Client Secret (vacío: el guardado)", secret, true) { secret = it }
    Box(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF5865F2)).pressable({ DiscordHub.connect(client, secret) }).padding(10.dp), contentAlignment = Alignment.Center) {
        DeskText("Conectar", 14.sp, weight = FontWeight.SemiBold)
    }
    said?.let { DeskText(it, 12.sp, Modifier.padding(top = 8.dp), Color.White.copy(alpha = 0.8f), maxLines = 4) }
}

@Composable
private fun Field(label: String, value: String, hidden: Boolean, onChange: (String) -> Unit) {
    DeskText(label, 12.sp, Modifier.padding(top = 10.dp, bottom = 4.dp), Color.White.copy(alpha = 0.6f))
    Box(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(8.dp)).padding(8.dp)) {
        BasicTextField(
            value, { onChange(it.trim()) }, singleLine = true,
            textStyle = TextStyle(fontFamily = DeskSans, fontSize = 13.sp, color = Color.White), cursorBrush = SolidColor(Color.White), modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        )
    }
}
