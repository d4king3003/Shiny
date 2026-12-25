@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.shiny.desktop.ui

import app.shiny.desktop.Downloads
import app.shiny.desktop.discord.DiscordHub
import app.shiny.desktop.keptFolder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.model.songCount
import app.shiny.desktop.audio.CrossfadeRules
import app.shiny.desktop.lyra.LyraPlace
import app.shiny.desktop.lyra.Secrets
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// --- Ajustes ---

/** A group of settings under a roman numeral and a name, as the phone heads them. */
@Composable
private fun Group(numeral: String, name: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(top = 46.dp).widthIn(max = 860.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Txt(numeral, Type.Label, Modifier.width(44.dp).padding(bottom = 6.dp), color = Ink.Dim)
            Txt(name, Type.Display)
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

/** One setting: what it is and what it does at the left, the keys that change it at the right. */
@Composable
private fun Setting(title: String, detail: String, keys: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 28.dp)) {
                Txt(title, Type.TitleSmall)
                Spacer(Modifier.height(5.dp))
                Txt(detail, Type.Body, color = Ink.Grey)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { keys() }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Hairline))
    }
}

@Composable
private fun OnOff(on: Boolean, set: (Boolean) -> Unit) {
    Pill("No", { set(false) }, lit = !on)
    Pill("Sí", { set(true) }, lit = on)
}

/** DJ Lyra: her keys, her voice, what understands her, and where her widget stands. */
@Composable
private fun LyraSettings(prefs: app.shiny.desktop.Prefs) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val lyra = app.lyra
    var keysChanged by remember { mutableStateOf(0) }
    val claudeKey = remember(keysChanged) { lyra.secrets.hint(Secrets.Claude) }
    val elevenKey = remember(keysChanged) { lyra.secrets.hint(Secrets.ElevenLabs) }
    Group("III", "DJ Lyra") {
        Setting("DJ Lyra", if (!lyra.ready) "Faltan sus archivos de voz en la carpeta de Shiny." else "Mantén ${lyra.keysName} a la vez y dile qué poner: «pon Llamado de Emergencia», «algo de Feid», «siguiente», «otra». Al soltar, lo pone y te contesta. Funciona aunque Shiny no esté delante, también en juegos.") {
            OnOff(prefs.lyraOn) { v -> app.settings.change { it.copy(lyraOn = v) } }
        }
        var recording by remember { mutableStateOf(false) }
        Setting(
            "Teclas para hablarle",
            if (recording) "Mantén ahora la combinación que quieras (1 a 3 teclas a la vez) y suéltala. Esc cancela."
            else "Ahora: ${lyra.keysName}. Mientras las mantienes, Lyra escucha; al soltarlas, actúa. Funcionan en todo Windows. Elige teclas que tu juego no use para otra cosa.",
        ) {
            if (recording) Pill("Cancelar", { lyra.stopRecordingKeys(); recording = false })
            else Pill("Cambiar", {
                recording = true
                lyra.recordKeys { name -> recording = false; if (name != null) nav.say("Ahora: $name") }
            }, icon = Glyph.Edit)
        }
        Setting("Forma de hablar", "Paisa: como en Medellín, con vos y alguna expresión de allá («listo pues», «hágale», «parce»). Neutra: español latino sin modismos. El acento lo pone la voz que elijas.") {
            Pill("Paisa", { app.settings.change { it.copy(lyraStyle = "paisa") } }, lit = prefs.lyraStyle == "paisa")
            Pill("Neutra", { app.settings.change { it.copy(lyraStyle = "neutral") } }, lit = prefs.lyraStyle == "neutral")
        }
        Setting("Que hable", "Lyra te contesta en voz alta; si no, solo lo verás en su widget.") {
            OnOff(prefs.lyraSpeaks) { v -> app.settings.change { it.copy(lyraSpeaks = v) } }
            Pill("Escuchar", { lyra.testVoice() }, icon = Glyph.Play)
        }
        Setting("Tu clave de Claude", if (claudeKey == null) "Sin clave, Lyra entiende las órdenes directas en tu equipo. Con tu clave de la API de Claude entiende frases libres y nombres mal dichos. Solo se envía el texto de lo que pediste, nunca tu voz." else "Guardada y cifrada en este equipo ($claudeKey). Solo se envía el texto de lo que pediste, nunca tu voz.") {
            Pill(if (claudeKey == null) "Pegar clave" else "Cambiar", {
                nav.prompt = Prompt("Tu clave de Claude", "Pega aquí tu clave (sk-ant-…)", secret = true) { k ->
                    when {
                        k.isBlank() -> Unit
                        // A key for the API; anything else (a key's id, a token of another kind) Claude would refuse.
                        !k.trim().startsWith("sk-ant-api") -> nav.say("Esa no es una clave de la API: las claves empiezan por sk-ant-api.")
                        else -> { lyra.secrets.set(Secrets.Claude, k); keysChanged++; nav.say("Clave guardada") }
                    }
                }
            }, icon = Glyph.Edit)
            if (claudeKey != null) Pill("Quitar", { lyra.secrets.set(Secrets.Claude, null); keysChanged++ })
        }
        if (claudeKey != null) Setting("Qué la hace entender", "Haiku 5.5 responde en menos de un segundo y cuesta centavos al mes. Opus 5.5 entiende mejor las frases enredadas, pero tarda más y cuesta unas 40 veces más.") {
            Pill("Haiku 5.5", { app.settings.change { it.copy(lyraModel = "claude-haiku-5-5") } }, lit = prefs.lyraModel == "claude-haiku-5-5")
            Pill("Opus 5.5", { app.settings.change { it.copy(lyraModel = "claude-opus-5-5") } }, lit = prefs.lyraModel == "claude-opus-5-5")
        }
        Setting("Su voz", "En tu equipo: voz femenina con acento mexicano, sin internet. ElevenLabs: una voz de tu cuenta de ElevenLabs; si no hay conexión, habla con la de tu equipo.") {
            Pill("En tu equipo", { app.settings.change { it.copy(lyraVoice = "piper") } }, lit = prefs.lyraVoice == "piper")
            Pill("ElevenLabs", { app.settings.change { it.copy(lyraVoice = "elevenlabs") } }, lit = prefs.lyraVoice == "elevenlabs")
        }
        if (prefs.lyraVoice == "elevenlabs") {
            Setting("Tu clave de ElevenLabs", if (elevenKey == null) "Pégala para usar una de tus voces de ElevenLabs. Solo se le envía la frase que Lyra dice." else "Guardada y cifrada en este equipo ($elevenKey).") {
                Pill(if (elevenKey == null) "Pegar clave" else "Cambiar", {
                    nav.prompt = Prompt("Tu clave de ElevenLabs", "Pega aquí tu clave", secret = true) { k ->
                    when {
                        k.isBlank() -> Unit
                        // ElevenLabs' list shows a key's id; the key itself begins sk_ and is shown only when it's made.
                        !k.trim().startsWith("sk_") -> nav.say("Eso es el ID de la clave. La clave empieza por sk_ y ElevenLabs solo la muestra al crearla.")
                        else -> { lyra.secrets.set(Secrets.ElevenLabs, k); keysChanged++; nav.say("Clave guardada") }
                    }
                }
                }, icon = Glyph.Edit)
                if (elevenKey != null) Pill("Quitar", { lyra.secrets.set(Secrets.ElevenLabs, null); keysChanged++ })
            }
            if (elevenKey != null) {
                val voices by produceState<List<app.shiny.desktop.lyra.Lyra.ElevenVoice>?>(null, keysChanged) { value = lyra.elevenVoices() }
                val found = voices
                Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
                    Txt("La voz de Lyra en ElevenLabs", Type.TitleSmall)
                    Spacer(Modifier.height(5.dp))
                    Txt(
                        when {
                            found == null -> "Buscando tus voces…"
                            found.isEmpty() -> lyra.elevenTrouble ?: "No se pudieron leer tus voces: revisa la clave o la conexión."
                            else -> "Elige una; con «Escuchar» la oyes."
                        },
                        Type.Body, color = Ink.Grey,
                    )
                    // Why the voice chosen didn't speak the last time, when it didn't.
                    val note by lyra.voiceNote.collectAsState()
                    note?.let { Spacer(Modifier.height(10.dp)); Txt(it, Type.Body, color = Ink.White) }
                    // ElevenLabs' own voices first: any plan may use them from Shiny. The library's need a paid plan.
                    val (own, library) = found.orEmpty().take(100).partition { it.ownMade }
                    listOf(own to "Voces de ElevenLabs · cualquier plan",
                        library to "De tu biblioteca · solo con plan de pago").forEach { (group, says) ->
                        if (group.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Strapline(says)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { v -> Pill(v.name, { app.settings.change { it.copy(lyraElevenVoice = v.id) } }, lit = prefs.lyraElevenVoice == v.id) }
                            }
                        }
                    }
                }
            }
        }
        Setting("Su widget sobre todas las ventanas", "Un círculo de cristal en una esquina o una orilla de la pantalla, encima de todo, también de los juegos en ventana sin bordes. Si no, Lyra solo se ve dentro de Shiny; la tecla funciona igual.") {
            OnOff(prefs.lyraWidget) { v -> app.settings.change { it.copy(lyraWidget = v) } }
        }
        if (prefs.lyraWidget) Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
            Txt("Dónde va", Type.TitleSmall)
            Spacer(Modifier.height(5.dp))
            Txt("En una esquina es un cuarto de círculo; en el medio de una orilla, medio círculo.", Type.Body, color = Ink.Grey)
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LyraPlace.entries.forEach { place -> Pill(place.label, { app.settings.change { it.copy(lyraPlace = place.name) } }, lit = prefs.lyraPlace == place.name) }
            }
            val screens = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.size }
            if (screens > 1) {
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0 until screens).forEach { i -> Pill("Pantalla ${i + 1}", { app.settings.change { it.copy(lyraScreen = i) } }, lit = prefs.lyraScreen == i) }
                }
            }
        }
    }
}

@Composable
fun SettingsPage() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val prefs by app.settings.prefs.collectAsState()
    val shelf by app.library.shelf.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        item {
            Column(Modifier.padding(start = PageEdge, end = PageEdge, top = 30.dp)) {
                Txt("Ajustes", Type.Monument)
                Spacer(Modifier.height(6.dp))
                Txt("Cómo suena Shiny, cómo se ve y qué guarda.", Type.Aside, color = Ink.Grey)
            }
        }
        item {
            Group("I", "Sonido") {
                Setting("Ahorro de datos", "Audio de menor bitrate para redes con datos limitados. Desactivado, suena lo mejor que tenga la fuente. Se aplica desde la siguiente canción.") {
                    OnOff(prefs.dataSaver) { v -> app.settings.change { it.copy(dataSaver = v) } }
                }
                val eqOn by app.equaliser.on.collectAsState()
                val eqChosen by app.equaliser.chosen.collectAsState()
                Setting("Ecualizador", if (eqOn) listOfNotNull(eqChosen.group, eqChosen.name).joinToString(" ") + ". Preajustes, correcciones medidas para tus audífonos o un perfil propio." else "Desactivado. Preajustes, correcciones medidas para tus audífonos o un perfil propio.") {
                    Pill("Abrir", { nav.open(Route.Equaliser) })
                }
                Setting("Automix DJ", "Cada cambio de canción se mezcla como un DJ: mide el tempo y el volumen de las dos, sale en el compás donde empieza el final de una y entra en el compás justo de la otra; sus tempos se encuentran a mitad de camino y los golpes caen juntos, con un fundido de potencia constante que quita los graves de la que se va. Desactivado, vuelve el fundido cruzado de siempre.") {
                    Pill(if (prefs.djAutomix) "Activado" else "Desactivado", { app.settings.change { it.copy(djAutomix = !it.djAutomix) } }, lit = prefs.djAutomix)
                }
                if (!prefs.djAutomix) Column(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 18.dp)) {
                        Txt("Fundido cruzado", Type.TitleSmall)
                        Spacer(Modifier.height(5.dp))
                        Txt("El final de una canción y el inicio de la siguiente suenan juntos durante estos segundos, una bajando mientras la otra sube. Nunca entre canciones de un álbum que van enlazadas. Sin fundido, las canciones se siguen sin pausa.", Type.Body, color = Ink.Grey)
                        Spacer(Modifier.height(16.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CrossfadeRules.Choices.forEach { s ->
                                Pill(if (s == 0) "No" else "$s s", { app.settings.change { it.copy(crossfade = s) } }, lit = prefs.crossfade == s)
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Hairline))
                }
            }
        }
        item {
            Group("II", "Reproduciendo") {
                Setting("Discord: mostrar lo que escucho", if (DiscordHub.savedClient.isEmpty()) "Tu perfil de Discord dirá «Escuchando» con la canción, el artista, la portada y el tiempo. Primero conecta Discord: en el modo escritorio, la tecla de los audífonos." else "Tu perfil de Discord dice «Escuchando» con la canción, el artista, la portada y el tiempo, mientras suena algo y Discord está abierto. Usa tu propia aplicación de Discord.") {
                    OnOff(prefs.discordPresence) { v -> app.settings.change { it.copy(discordPresence = v) } }
                }
                Setting("Letras sincronizadas", "Letras al compás de la canción, palabra por palabra donde una biblioteca las tenga. La consulta envía el título, artista, álbum y duración de la canción, nada más.") {
                    OnOff(prefs.timedLyrics) { v -> app.settings.change { it.copy(timedLyrics = v) } }
                }
                Setting("Cómo se dibujan las letras", "Constelaciones pone cada palabra como una estrella en un cielo nocturno. Línea escribe la canción a mano con un solo trazo blanco, que dibuja también los pasajes sin letra. Verso presenta la canción como una página que se canta, con cada palabra iluminándose al cantarse; pulsa una línea para ir a ella.") {
                    Pill("Constelaciones", { app.settings.change { it.copy(lyricsStyle = 0) } }, lit = prefs.lyricsStyle == 0)
                    Pill("Línea", { app.settings.change { it.copy(lyricsStyle = 1) } }, lit = prefs.lyricsStyle == 1)
                    Pill("Verso", { app.settings.change { it.copy(lyricsStyle = 2) } }, lit = prefs.lyricsStyle == 2)
                }
                Setting("Imágenes de artistas y álbumes", "Retratos, la tipografía propia de cada artista y videos cortos de artistas y portadas, de Apple Music. La consulta envía el nombre del artista o del álbum, nada más. Con ahorro de datos no se cargan videos.") {
                    OnOff(prefs.artistArt) { v -> app.settings.change { it.copy(artistArt = v) } }
                }
                Setting("Video de la canción", if (prefs.artistArt) "La portada en movimiento en Reproduciendo, cuando la canción la tiene y la portada se muestra tal cual." else "Necesita \"Imágenes de artistas y álbumes\".") {
                    OnOff(prefs.songVideo) { v -> app.settings.change { it.copy(songVideo = v) } }
                }
                Column(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 18.dp)) {
                        Txt("La portada", Type.TitleSmall)
                        Spacer(Modifier.height(5.dp))
                        Txt("Cómo se imprime la portada en Reproduciendo: tal cual, en blanco y negro con grano, en trama de puntos, rehecha con caracteres o tramada.", Type.Body, color = Ink.Grey)
                        Spacer(Modifier.height(16.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CoverTreatments.forEachIndexed { i, name -> Pill(name, { app.settings.change { it.copy(cover = i) } }, lit = prefs.cover == i) }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Hairline))
                }
            }
        }
        item { LyraSettings(prefs) }
        item {
            Group("IV", "Tus datos") {
                Setting("Historial de escucha", if (shelf.history.isEmpty()) "Aún no has escuchado nada." else "${songCount(shelf.history.size)} escuchadas. Tu Perfil se calcula con ellas; al borrarlas empieza de cero.") {
                    Pill("Borrar", { nav.confirm = Confirm("¿Borrar el historial?", "Se borra todo lo que has escuchado en este equipo, y con ello tus estadísticas.", "Borrar") { app.library.clearHistory(); nav.say("Historial borrado") } })
                }
                val kept by app.downloads.entries.collectAsState()
                val keptSongs = kept.values.count { it.status == Downloads.Status.Kept }
                val keptMb = remember(kept) { app.downloads.size() / 1_048_576.0 }
                Setting("Descargas", if (keptSongs == 0) "Ninguna canción descargada. Las descargadas suenan sin conexión y quedan como archivos de música normales en ${keptFolder().path}." else "${songCount(keptSongs)}, %.0f MB, en ${keptFolder().path}. Suenan sin conexión, y cualquier reproductor las abre.".format(keptMb)) {
                    Pill("Abrir carpeta", { runCatching { keptFolder().mkdirs(); java.awt.Desktop.getDesktop().open(keptFolder()) } })
                    if (keptSongs > 0) Pill("Borrar todas", {
                        nav.confirm = Confirm("¿Borrar todas las descargas?", "Se borran sus ${songCount(keptSongs)} de la carpeta Música\\Shiny. Tus playlists no cambian.", "Borrar") {
                            kept.values.forEach { app.downloads.forget(it.track.id) }
                            nav.say("Descargas borradas")
                        }
                    })
                }
                Setting("Dónde se guarda", "Tu biblioteca, tus ajustes y las letras ya consultadas están en una carpeta de tu usuario, en este equipo. Nada se envía a ningún servidor.") {}
            }
        }
        item { PhoneSettings() }
        item {
            Group("VI", "Acerca de") {
                Column(Modifier.padding(vertical = 18.dp)) {
                    Txt("Shiny 2.3 para PC", Type.TitleSmall)
                    Spacer(Modifier.height(8.dp))
                    Txt("Software libre bajo la GNU GPL v3. Construido sobre el trabajo de AETHER, PODIUM, LastWave, BitChord y NewPipe, Compose Multiplatform, Coil y FFmpeg; compuesto en Pinyon Script, EB Garamond, Montserrat y JetBrains Mono (SIL Open Font License).", Type.Body, color = Ink.Grey)
                }
            }
        }
    }
}

// --- Perfil ---

/** One figure of the listener's year: the number large, what it counts above, a line about it below. */
@Composable
private fun Figure(label: String, value: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Strapline(label)
        Spacer(Modifier.height(10.dp))
        Txt(value, Type.Display.copy(fontSize = 54.sp, lineHeight = 58.sp, fontFeatureSettings = "lnum"), maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Txt(detail, Type.Body, color = Ink.Grey, maxLines = 2)
    }
}

@Composable
fun ProfilePage() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val shelf by app.library.shelf.collectAsState()
    val playing = app.player.playback.collectAsState().value.current?.id?.value
    val stats = remember(shelf.history) { profileStats(shelf.history) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        item {
            Column(Modifier.padding(start = PageEdge, end = PageEdge, top = 30.dp)) {
                Txt("Perfil", Type.Monument)
                if (!stats.isEmpty) {
                    Spacer(Modifier.height(6.dp))
                    Txt(listOfNotNull(stats.persona, stats.secondPersona).joinToString("  ·  ") + (stats.sinceLabel?.let { ". Escuchando aquí desde $it" } ?: ""), Type.Aside, color = Ink.Grey)
                }
            }
        }
        if (stats.isEmpty) {
            item { Notice("Todo empieza con una canción", "Todo lo que escuchas aparece aquí: a quién vuelves, cuándo escuchas y cuánto suma. Se queda en este equipo.") }
            return@LazyColumn
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(top = 44.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                val hours = stats.minutes / 60f
                if (stats.minutes < 120) Figure("Minutos", stats.minutes.toString(), "de música escuchada", Modifier.weight(1f))
                else Figure("Horas", if (hours < 10) "%.1f".format(hours) else hours.toInt().toString(), "de música escuchada", Modifier.weight(1f))
                Figure("Reproducciones", stats.plays.toString(), "${stats.songCount} ${if (stats.songCount == 1) "canción distinta" else "canciones distintas"}", Modifier.weight(1f))
                Figure("Artistas", stats.artistCount.toString(), stats.artists.firstOrNull()?.let { "Lidera ${it.name}" } ?: "Aún sin nombre", Modifier.weight(1f))
                Figure("Racha", "${stats.streak} ${if (stats.streak == 1) "día" else "días"}", "récord: ${stats.bestStreak}", Modifier.weight(1f))
            }
        }
        if (stats.artists.isNotEmpty()) item {
            Column(Modifier.padding(top = 50.dp)) {
                SectionHead("Lo más escuchado", "Según los artistas que más escuchas", Modifier.padding(horizontal = PageEdge))
                FlowRow(Modifier.padding(horizontal = PageEdge), horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    stats.artists.take(7).forEach { a ->
                        Column(Modifier.width(150.dp).then(if (a.id != null) Modifier.pressable({ nav.open(Route.Artist(a.id)) }) else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
                            Picture(a.art, 320, Modifier.fillMaxWidth().aspectRatio(1f), CircleShape, mono = true)
                            Spacer(Modifier.height(12.dp))
                            Txt(a.name, Type.TitleSmall, maxLines = 1, align = TextAlign.Center)
                            Spacer(Modifier.height(3.dp))
                            Txt("${a.plays} ${if (a.plays == 1) "reproducción" else "reproducciones"}", Type.Body, color = Ink.Grey, maxLines = 1, align = TextAlign.Center)
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(top = 50.dp)) {
                SectionHead("Top canciones", "Las más escuchadas", Modifier.padding(horizontal = PageEdge))
                val tracks = stats.songs.take(10).map { it.track }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PageEdge - 8.dp)) {
                    TrackGrid(tracks, playing, if (maxWidth > 760.dp) 2 else 1) { i -> app.player.play(tracks, i) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(top = 50.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(Modifier.weight(1f)) {
                    SectionHead("Tus horas", "Cuando suena la música")
                    // One bar to each hour of the day, midnight at the left; the tallest is the listener's hour.
                    val most = (stats.hours.maxOrNull() ?: 0).coerceAtLeast(1)
                    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
                        val step = size.width / 24f
                        stats.hours.forEachIndexed { h, n ->
                            val tall = (n.toFloat() / most) * (size.height - 4f) + 2f
                            drawRoundRect(if (h == stats.peakHour) Color.White else Color.White.copy(alpha = 0.24f), Offset(h * step + step * 0.22f, size.height - tall), Size(step * 0.56f, tall), CornerRadius(step * 0.28f))
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("Medianoche", "6 am", "Mediodía", "6 pm", "").forEach { Strapline(it, color = Ink.Dim) }
                    }
                }
                Column(Modifier.weight(1f)) {
                    SectionHead("Qué tipo de canciones", "Según sus títulos")
                    stats.types.take(6).forEach { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Txt(t.label, Type.TitleSmall, Modifier.width(210.dp), maxLines = 1)
                            Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) {
                                Box(Modifier.fillMaxWidth(t.share.coerceIn(0.02f, 1f)).height(3.dp).background(Ink.White))
                            }
                            Txt("${(t.share * 100).toInt()}%", Type.Meta, Modifier.width(54.dp), color = Ink.Grey, align = TextAlign.End)
                        }
                    }
                }
            }
        }
    }
}


/**
 * The phone, paired over the home network: a QR code to scan from the phone's Shiny once, and from then on the
 * playlists and liked songs are the same on both whenever they're on the same Wi-Fi with Shiny open.
 */
@Composable
private fun PhoneSettings() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val link = app.phoneLink ?: return
    val status by link.status.collectAsState()
    var code by remember { mutableStateOf<app.aether.sync.LinkCode?>(null) }
    Group("V", "Tu teléfono") {
        val detail = when {
            !status.paired -> "Tus playlists, sus transiciones y tus me gusta, iguales en el PC y en el teléfono. Va por tu Wi-Fi, cifrado: nada pasa por internet. En el teléfono abre Ajustes → Tu computadora → Vincular y escanea el código."
            status.lastSync != null -> "Vinculado. Última sincronización: ${java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.forLanguageTag("es")).format(java.util.Date(status.lastSync!!))}. Se sincroniza solo cuando los dos están en el mismo Wi-Fi con Shiny abierto."
            else -> "Vinculado. Esperando al teléfono: abre Shiny en él, en el mismo Wi-Fi."
        } + (status.trouble?.let { " $it" } ?: "")
        Setting(if (status.paired) "Teléfono vinculado" else "Vincular el teléfono", detail) {
            if (!status.paired) Pill("Vincular", { code = link.pair() }, lit = true)
            else {
                Pill(if (code == null) "Mostrar código" else "Ocultar código", { code = if (code == null) link.code() else null })
                Pill("Desvincular", {
                    nav.confirm = Confirm("¿Desvincular el teléfono?", "Dejan de sincronizarse. Las playlists se quedan como están en los dos.", "Desvincular") { link.unpair(); code = null }
                })
            }
        }
        code?.let { c ->
            Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                LinkQr(c.text(), Modifier.width(220.dp).height(220.dp))
                Spacer(Modifier.width(28.dp))
                Column(Modifier.widthIn(max = 380.dp)) {
                    Txt("Escanéalo con el teléfono", Type.Title)
                    Spacer(Modifier.height(8.dp))
                    Txt("En Shiny del teléfono: Ajustes → Tu computadora → Vincular. Los dos en el mismo Wi-Fi. Si Windows pregunta por el acceso a la red de Shiny, permítelo en redes privadas.", Type.Body, color = Ink.Grey)
                }
            }
        }
    }
}

/** A QR code: black squares on a white plate with its quiet margin, as every camera reads it. */
@Composable
private fun LinkQr(text: String, modifier: Modifier) {
    val matrix = remember(text) {
        com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
    }
    androidx.compose.foundation.Canvas(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(androidx.compose.ui.graphics.Color.White)) {
        val quiet = 4
        val cells = matrix.width + quiet * 2
        val cell = size.minDimension / cells
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix.get(x, y)) drawRect(androidx.compose.ui.graphics.Color.Black, androidx.compose.ui.geometry.Offset((x + quiet) * cell, (y + quiet) * cell), androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f))
        }
    }
}
