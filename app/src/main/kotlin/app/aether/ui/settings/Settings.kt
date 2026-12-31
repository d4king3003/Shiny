package app.aether.ui.settings

import app.aether.player.CrossfadeRules
import app.aether.ui.common.rememberPageListState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.theme.separate
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.LightCross
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.songCount
import app.aether.core.model.songsIncluded
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.common.LocalContainer
import app.aether.ui.detail.BackLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.aether.ui.common.Colophon
import androidx.compose.ui.platform.LocalContext
import app.aether.ui.account.SignInActivity
import app.aether.core.model.Outcome
import app.aether.core.model.SourceError
import app.aether.sources.addon.AddonSource
import app.aether.ui.common.NameDialog

/**
 * Settings, set like the back pages of a magazine rather than a form: numbered heads in spaced
 * capitals over a hairline; each setting named as everything in AETHER is named (the grotesk's
 * capitals) with its reason beneath in the serif; and every control a key of the tab bar's glass,
 * a choice marked by the bar's lit drop sliding to it.
 */
@Composable
fun SettingsScreen() {
    val container = LocalContainer.current
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val haptics by settings.haptics.collectAsStateWithLifecycle()
    val bootAnimation by settings.bootAnimation.collectAsStateWithLifecycle()
    val reduce by settings.reduceMotion.collectAsStateWithLifecycle()
    val efficient by settings.efficient.collectAsStateWithLifecycle()
    val artwork by settings.artwork.collectAsStateWithLifecycle()
    val playerDesign by settings.playerDesign.collectAsStateWithLifecycle()
    val simpleGlass by settings.simpleGlass.collectAsStateWithLifecycle()
    val inColour by settings.inColour.collectAsStateWithLifecycle()
    val timedLyrics by settings.timedLyrics.collectAsStateWithLifecycle()
    val artistArt by settings.artistArt.collectAsStateWithLifecycle()
    val lyricsStyle by settings.lyricsStyle.collectAsStateWithLifecycle()
    val crossfade by settings.crossfade.collectAsStateWithLifecycle()
    val fullScreen by settings.fullScreen.collectAsStateWithLifecycle()
    val songVideo by settings.songVideo.collectAsStateWithLifecycle()
    val romanise by settings.romanise.collectAsStateWithLifecycle()
    val sourcesOff by settings.lyricsSourcesOff.collectAsStateWithLifecycle()
    val eqShaping by container.equaliser.shaping.collectAsStateWithLifecycle()
    val updatesAutomatic by container.updates.automatic.collectAsStateWithLifecycle()
    val phoneFolders by container.local.folders.collectAsStateWithLifecycle()
    val phoneChoice by container.local.selection.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    LaunchedEffect(Unit) { if (container.local.hasPermission() && phoneFolders == null) container.local.refresh() }
    val session by container.account.cookies.collectAsStateWithLifecycle()
    val sources by container.sources.added.collectAsStateWithLifecycle()
    val addresses by container.settings.addons.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    val choices by settings.addonChoices.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lyricsFolders by settings.lyricsFolders.collectAsStateWithLifecycle()
    // Android's own folder picker: the folder chosen is read, nothing else, until it's removed here.
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            settings.addLyricsFolder(tree.toString())
            scope.launch { container.localLyrics.forget() }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        item { BackLine() }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge + 12.dp).padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("Ajustes", Type.Monument, align = TextAlign.Center)
            }
        }
        // First of all: how the whole app looks.
        item {
            Section("I", "Personalización") {
                // The same two little covers as the welcome, side by side and the same size: the one chosen is outlined.
                Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
                    Txt("Cómo se ve", Type.TitleSmall)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        app.aether.ui.onboarding.LookTile("Blanco y negro", !inColour, Modifier.weight(1f), app.aether.R.drawable.setup_look_mono, ratio = 1.15f) { settings.setInColour(false) }
                        app.aether.ui.onboarding.LookTile("A color", inColour, Modifier.weight(1f), app.aether.R.drawable.setup_look_colour, ratio = 1.15f) { settings.setInColour(true) }
                    }
                }
                Rule()
                Toggle("Animación de inicio", "La de Shiny al abrir la app.", bootAnimation) { settings.setBootAnimation(!bootAnimation) }
                Toggle("Vibración", null, haptics) { settings.setHaptics(!haptics) }
                Toggle("Reducir movimiento", "Sin ondas ni deslizamientos.", reduce) { settings.setReduceMotion(!reduce) }
                Toggle("Pantalla completa", "Oculta las barras de Android.", fullScreen) { settings.setFullScreen(!fullScreen) }
                Choice(
                    title = "Cristal",
                    detail = "Líquido le exige más al teléfono.",
                    options = listOf("Simple", "Líquido"),
                    selected = if (simpleGlass) 0 else 1,
                    onSelect = { settings.setSimpleGlass(it == 0) },
                )
            }
        }
        item {
            Section("II", "Reproductor") {
                // As in the welcome: swipe through the players, then one key keeps the one in the middle.
                var picking by remember(playerDesign) { mutableStateOf(playerDesign.coerceIn(0, 5)) }
                Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
                    Txt("Diseño del reproductor", Type.TitleSmall)
                    Spacer(Modifier.height(16.dp))
                    app.aether.ui.onboarding.PlayerPicker(picking) { picking = it }
                    Spacer(Modifier.height(16.dp))
                    app.aether.core.designsystem.component.GlassButton(
                        if (picking == playerDesign) "Seleccionado" else "Seleccionar",
                        onClick = { settings.setPlayerDesign(picking) },
                        modifier = Modifier.fillMaxWidth(),
                        lit = picking != playerDesign,
                    )
                }
                Rule()
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Mods del reproductor",
                        "Pantallas de la comunidad, en el formato de Mochy Music.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Abrir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.PlayerMods) })
                }
                // The cover's print only shows on the Dial, so it's offered only while the Dial is the player.
                if (playerDesign == 0) {
                    val playing by container.playback.state.collectAsStateWithLifecycle()
                    val cover = playing.current?.artwork
                    val names = listOf("Original", "Mono", "Semitono", "ASCII", "Tramado")
                    if (cover == null || cover.isEmpty) Choice(
                        title = "La portada",
                        detail = null,
                        options = names,
                        selected = artwork.mod(ArtTreatment.Cycle.size),
                        onSelect = { settings.setArtwork(it) },
                    ) else Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
                        // Each print shown on the song that's on now.
                        Txt("La portada", Type.TitleSmall)
                        Spacer(Modifier.height(14.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            names.forEachIndexed { i, name ->
                                PreviewTile(name, artwork.mod(ArtTreatment.Cycle.size) == i, Modifier.width(104.dp), 1f, { settings.setArtwork(i) }) {
                                    app.aether.core.designsystem.art.TreatedArtwork(cover, ArtTreatment.Cycle[i], Modifier.fillMaxSize(), sizeHintPx = 300, animateGrain = true)
                                }
                            }
                        }
                    }
                    Rule()
                }
                Toggle(
                    "Letras sincronizadas",
                    "Al compás de la canción, palabra por palabra.",
                    timedLyrics,
                ) { settings.setTimedLyrics(!timedLyrics) }
                if (timedLyrics) {
                    // One line that opens into the list: touch a library to use it or not.
                    var open by remember { mutableStateOf(false) }
                    val libraries = container.lyricsLibraries
                    val using = libraries.count { it.id !in sourcesOff }
                    Row(Modifier.fillMaxWidth().quietClick { open = !open }.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Words("Bibliotecas de letras", "$using de ${libraries.size} en uso", Modifier.weight(1f))
                        app.aether.core.designsystem.component.Icon(Glyph.Down, size = 18.dp, modifier = Modifier.graphicsLayer { rotationZ = if (open) 180f else 0f })
                    }
                    if (open) Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                        libraries.forEach { library ->
                            val on = library.id !in sourcesOff
                            Row(
                                Modifier.fillMaxWidth().quietClick { settings.setLyricsSource(library.id, !on) }.padding(vertical = 12.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(library.attribution.name, Type.Body, color = if (on) Ink.White else Ink.Grey, modifier = Modifier.weight(1f))
                                if (on) app.aether.core.designsystem.component.Icon(Glyph.Check, size = 16.dp)
                            }
                        }
                    }
                    Rule()
                }
                // Cartel keeps its lyrics in the player itself, in its own way: the drawing isn't used there.
                if (playerDesign != 1) Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
                    // A little drawing of each, so the names mean something before choosing.
                    Txt("Cómo se dibujan las letras", Type.TitleSmall)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PreviewTile("Verso", lyricsStyle == 2, Modifier.weight(1f), 0.8f, { settings.setLyricsStyle(2) }) { VerseSample() }
                        PreviewTile("Constelaciones", lyricsStyle == 0, Modifier.weight(1f), 0.8f, { settings.setLyricsStyle(0) }) { StarsSample() }
                        PreviewTile("Línea", lyricsStyle == 1, Modifier.weight(1f), 0.8f, { settings.setLyricsStyle(1) }) { LineSample() }
                    }
                }
                if (playerDesign != 1) Rule()
                Toggle(
                    "Letras en alfabeto latino",
                    "Coreano, chino, japonés y más, en letras latinas.",
                    romanise,
                ) { settings.setRomanise(!romanise) }
                Toggle(
                    "Video de la canción",
                    "Un video corto en lugar de la portada, cuando lo hay.",
                    songVideo,
                ) { settings.setSongVideo(!songVideo) }
            }
        }
        item {
            Section("III", "Sonido") {
                Toggle("Ahorro de datos", "Gasta menos datos, con menos calidad.", efficient) { settings.setEfficient(!efficient) }
                // The most each network may carry: lossless copies from the listener's sources only within it.
                // Files on the phone cost nothing and always play as they are.
                val capWifi by settings.capWifi.collectAsStateWithLifecycle()
                val capMobile by settings.capMobile.collectAsStateWithLifecycle()
                val caps = app.aether.core.model.QualityCap.entries
                Choice(
                    title = "Calidad máxima con Wi-Fi",
                    detail = "Lossless y Hi-Res vienen de tus fuentes. Los archivos del teléfono suenan siempre a su calidad.",
                    options = caps.map { it.label },
                    selected = caps.indexOf(capWifi),
                    onSelect = { settings.setCapWifi(caps[it]) },
                )
                Choice(
                    title = "Calidad máxima con datos móviles",
                    detail = null,
                    options = caps.map { it.label },
                    selected = caps.indexOf(capMobile),
                    onSelect = { settings.setCapMobile(caps[it]) },
                )
                val djAutomix by settings.djAutomix.collectAsStateWithLifecycle()
                Toggle(
                    "Automix DJ",
                    "Mezcla cada cambio de canción como un DJ.",
                    djAutomix,
                ) { settings.setDjAutomix(!djAutomix) }
                if (!djAutomix) Choice(
                    title = "Fundido cruzado",
                    detail = "Segundos en que suenan juntas dos canciones.",
                    options = CrossfadeRules.Choices.map { if (it == 0) "No" else "$it" },
                    selected = CrossfadeRules.Choices.indexOf(crossfade).coerceAtLeast(0),
                    onSelect = { settings.setCrossfade(CrossfadeRules.Choices[it]) },
                )
                // Who decodes: Shiny's own (FFmpeg) or the phone's.
                val shinyDecoder by settings.shinyDecoder.collectAsStateWithLifecycle()
                Toggle(
                    "Decodificador de Shiny",
                    if (shinyDecoder) "Shiny decodifica con su propio FFmpeg la música sin pérdida (FLAC, ALAC): igual en cualquier teléfono, con sus 24 bit completos. MP3, AAC y Opus los sigue decodificando el teléfono, que lo hace mejor. Desde la siguiente canción."
                    else "Hoy decodifica todo el teléfono. Actívalo para que Shiny decodifique con su propio FFmpeg la música sin pérdida (FLAC, ALAC). Desde la siguiente canción.",
                    shinyDecoder,
                ) { settings.setShinyDecoder(!shinyDecoder) }
                // Replay Gain: every song at the same loudness, from the gain its file carries.
                val rg by settings.replayGain.collectAsStateWithLifecycle()
                Choice(
                    title = "Replay Gain",
                    detail = when (rg.mode) {
                        app.aether.core.model.ReplayGainMode.Off -> "Iguala el volumen entre canciones con la información que traen los archivos."
                        app.aether.core.model.ReplayGainMode.Track -> "Cada canción a su propio volumen medido."
                        app.aether.core.model.ReplayGainMode.Album -> "Cada álbum a su volumen; dentro del álbum, las diferencias se mantienen."
                    },
                    options = listOf("No", "Pista", "Álbum"),
                    selected = rg.mode.ordinal,
                    onSelect = { settings.setReplayGain(rg.copy(mode = app.aether.core.model.ReplayGainMode.entries[it])) },
                )
                if (rg.mode != app.aether.core.model.ReplayGainMode.Off) {
                    val pre = app.aether.core.model.ReplayGain.PreampChoices
                    fun label(v: Float) = when { v == 0f -> "0"; v > 0 -> "+${v.toInt()}"; else -> "${v.toInt()}" }
                    Toggle("Evitar recortes", "Una canción subida no pasa de su pico: nunca distorsiona.", rg.avoidClipping) {
                        settings.setReplayGain(rg.copy(avoidClipping = !rg.avoidClipping))
                    }
                    Choice(
                        title = "Preamplificación",
                        detail = "dB que se suman a la ganancia de cada archivo.",
                        options = pre.map(::label),
                        selected = pre.indexOf(rg.preampDb).coerceAtLeast(0),
                        onSelect = { settings.setReplayGain(rg.copy(preampDb = pre[it])) },
                    )
                    Choice(
                        title = "Sin información",
                        detail = "dB para las canciones cuyo archivo no trae Replay Gain.",
                        options = pre.map(::label),
                        selected = pre.indexOf(rg.untaggedDb).coerceAtLeast(0),
                        onSelect = { settings.setReplayGain(rg.copy(untaggedDb = pre[it])) },
                    )
                }
                // For a phone that sounds too soft: more loudness (limited, so it doesn't distort) and more bass.
                val boost by settings.soundBoost.collectAsStateWithLifecycle()
                val steps = listOf(0, 3, 6, 9)
                Choice(
                    title = "Volumen extra",
                    detail = "Más fuerte que el máximo, sin distorsión.",
                    options = steps.map { if (it == 0) "No" else "+$it dB" },
                    selected = steps.indexOf(boost.volumeDb).coerceAtLeast(0),
                    onSelect = { settings.setSoundBoost(boost.copy(volumeDb = steps[it])) },
                )
                Choice(
                    title = "Graves",
                    detail = null,
                    options = steps.map { if (it == 0) "No" else "+$it dB" },
                    selected = steps.indexOf(boost.bassDb).coerceAtLeast(0),
                    onSelect = { settings.setSoundBoost(boost.copy(bassDb = steps[it])) },
                )
                if (boost.bassDb > 0) ToneShape(
                    "Graves",
                    app.aether.core.model.SoundBoost.BassHzChoices, boost.bassHz, { settings.setSoundBoost(boost.copy(bassHz = it)) },
                    boost.bassQ, { settings.setSoundBoost(boost.copy(bassQ = it)) },
                )
                Choice(
                    title = "Agudos",
                    detail = "Más brillo y detalle en voces y platillos.",
                    options = steps.map { if (it == 0) "No" else "+$it dB" },
                    selected = steps.indexOf(boost.trebleDb).coerceAtLeast(0),
                    onSelect = { settings.setSoundBoost(boost.copy(trebleDb = steps[it])) },
                )
                if (boost.trebleDb > 0) ToneShape(
                    "Agudos",
                    app.aether.core.model.SoundBoost.TrebleHzChoices, boost.trebleHz, { settings.setSoundBoost(boost.copy(trebleHz = it)) },
                    boost.trebleQ, { settings.setSoundBoost(boost.copy(trebleQ = it)) },
                )
                Toggle(
                    "Ecualizador suave",
                    "Con el volumen cerca del máximo, el ecualizador, los graves y los agudos se suavizan para que el teléfono no fuerce el sonido.",
                    boost.soft,
                ) { settings.setSoundBoost(boost.copy(soft = !boost.soft)) }
                val volumePanel by settings.volumePanel.collectAsStateWithLifecycle()
                Toggle(
                    "Panel de volumen",
                    "Con Shiny abierto, los botones de volumen muestran la barra de Shiny en vez de la de Android. También puedes deslizarla.",
                    volumePanel,
                ) { settings.setVolumePanel(!volumePanel) }
                val pauseAtZero by settings.pauseAtZero.collectAsStateWithLifecycle()
                Toggle(
                    "Pausar con el volumen en 0",
                    "Al bajar el volumen hasta 0 la música se pausa, y al subirlo sigue sonando.",
                    pauseAtZero,
                ) { settings.setPauseAtZero(!pauseAtZero) }
                // Sharing the sound with calls, notifications and other apps.
                val focus by settings.focus.collectAsStateWithLifecycle()
                Choice(
                    title = "Notificaciones y avisos",
                    detail = when (focus.short) {
                        app.aether.core.model.ShortInterruption.Lower -> "Bajan la música un momento."
                        app.aether.core.model.ShortInterruption.Pause -> "Pausan la música mientras suenan."
                        app.aether.core.model.ShortInterruption.Ignore -> "La música sigue igual."
                    },
                    options = listOf("Bajar", "Pausar", "Nada"),
                    selected = focus.short.ordinal,
                    onSelect = { settings.setFocus(focus.copy(short = app.aether.core.model.ShortInterruption.entries[it])) },
                )
                Toggle(
                    "Reanudar después de una llamada",
                    "Cuando termina una llamada o un aviso que la pausó, la música vuelve sola.",
                    focus.resume,
                ) { settings.setFocus(focus.copy(resume = !focus.resume)) }
                Toggle(
                    "Pausar si otra app pone música",
                    "Apagado, las dos siguen sonando juntas.",
                    focus.pauseOnTakeover,
                ) { settings.setFocus(focus.copy(pauseOnTakeover = !focus.pauseOnTakeover)) }
                val stereoBadge by settings.stereoBadge.collectAsStateWithLifecycle()
                Toggle(
                    "Insignia STEREO",
                    "En el reproductor, cuando no suena en Dolby Atmos ni en audio espacial.",
                    stereoBadge,
                ) { settings.setStereoBadge(!stereoBadge) }
                // Off, every sample passes as it came (and bit-perfect stays bit-perfect).
                val width by settings.stereoWidth.collectAsStateWithLifecycle()
                Choice(
                    title = "Estéreo amplio",
                    detail = "Abre el sonido hacia los lados. Apagado, suena tal cual.",
                    options = listOf("No", "Poco", "Medio", "Mucho"),
                    selected = width,
                    onSelect = { settings.setStereoWidth(it) },
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Ecualizador",
                        eqShaping?.let { listOfNotNull(it.group, it.name).joinToString(" ") } ?: "Desactivado.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Abrir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.Equaliser) })
                }
                Rule()
                val output by app.aether.player.output.OutputStatus.now.collectAsStateWithLifecycle().let { st -> androidx.compose.runtime.derivedStateOf { st.value.applied } }
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Salida de audio",
                        when (output.driver) {
                            app.aether.core.model.OutputDriver.Normal -> "Normal."
                            app.aether.core.model.OutputDriver.HiRes -> "Resolución alta."
                            app.aether.core.model.OutputDriver.UsbExclusive -> "USB exclusiva."
                        },
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Abrir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.Output) })
                }
                Rule()
            }
        }
        item {
            Section("IV", "Música en este teléfono") {
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Carpetas de música",
                        phoneFolders?.let { f -> songsIncluded(f, phoneChoice).let { n -> "${songCount(n)} de las carpetas que elegiste." } }
                            ?: "Qué carpetas del teléfono lee Shiny.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Elegir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.MusicFolders()) })
                }
                Rule()
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Archivos de letras",
                        if (lyricsFolders.isEmpty()) "Archivos .lrc junto a tus canciones."
                        else "Archivos .lrc de ${lyricsFolders.joinToString { folderName(it) }}.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill(if (lyricsFolders.isEmpty()) "Elegir" else "Añadir", small = true, onClick = { pickFolder.launch(null) })
                }
                lyricsFolders.forEach { tree ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Txt(folderName(tree), Type.Meta, color = Ink.Grey, modifier = Modifier.weight(1f))
                        GlassPill("Quitar", small = true, onClick = {
                            runCatching { context.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(tree), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                            settings.removeLyricsFolder(tree)
                            scope.launch { container.localLyrics.forget() }
                        })
                    }
                }
                Rule()
            }
        }
        item {
            Section("V", "Artistas y álbumes") {
                Toggle(
                    "Imágenes de artistas y álbumes",
                    "Retratos y videos de Apple Music en sus páginas.",
                    artistArt,
                ) { settings.setArtistArt(!artistArt) }
            }
        }
        item {
            Section("VI", "Fuentes") {
                Words(
                    "Tus propias fuentes",
                    "Tu servidor o una biblioteca de addons (BitChord, LastWave). Si tiene la canción exacta, suena desde ahí.",
                    Modifier.padding(vertical = 18.dp),
                )
                val output by container.losslessOutput.state.collectAsStateWithLifecycle()
                addresses.forEach { address ->
                    val connected = sources.firstOrNull { (it as? AddonSource)?.address == address } as? AddonSource
                    AddedSource(
                        address, connected, choices[address].orEmpty(), output,
                        onChoose = { key, value -> settings.setAddonChoice(address, key, value) },
                        onRetry = { container.reconnectAddons() },
                        onOutputChanged = { container.losslessOutput.refresh() },
                    ) {
                        settings.removeAddon(address)
                        container.sources.unregister(AddonSource.idFor(address))
                    }
                }
                addError?.let { Txt(it, Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 12.dp)) }
                GlassPill(if (connecting) "Consultando…" else "Añadir una fuente", icon = Glyph.Plus, onClick = { if (!connecting) adding = true }, modifier = Modifier.padding(vertical = 18.dp))
                Rule()
            }
        }
        item { ComputerSection() }
        item {
            Section("VIII", "Actualización de software") {
                if (container.updates.looksByItself) {
                    Toggle(
                        "Buscar actualizaciones",
                        "Te avisa cuando hay una versión nueva.",
                        updatesAutomatic,
                    ) { container.updates.setAutomatic(!updatesAutomatic) }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Shiny ${container.updates.version}",
                        if (container.updates.looksByItself) null else "Versión de prueba.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Comprobar ahora", small = true, onClick = { container.updates.checkNow() })
                }
                Rule()
            }
        }
        item {
            Section("IX", "Privacidad") {
                Paragraph("Sin analíticas ni rastreo. Shiny solo se conecta para cargar música, letras, imágenes y actualizaciones.")
            }
        }
        item {
            Section("X", "Acerca de") {
                Spacer(Modifier.height(16.dp))
                Txt("Shiny ${container.updates.version}", Type.TitleSmall)
                // What went wrong last time AETHER closed by itself: kept on the phone, sent only if you send it.
                var crash by remember { mutableStateOf(app.aether.CrashNote.read(context)) }
                crash?.let { note ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Words("Shiny se cerró solo", "No se envía nada si no lo compartes.", Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassPill("Compartir", small = true, onClick = {
                                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, note)
                                context.startActivity(android.content.Intent.createChooser(send, "Compartir lo que falló"))
                            })
                            GlassPill("Borrar", small = true, onClick = { app.aether.CrashNote.clear(context); crash = null })
                        }
                    }
                }
                Paragraph(
                    "Software libre bajo la GNU GPL v3. Construido sobre el trabajo de PODIUM, LastWave, BitChord y NewPipe, Media3, Coil y Backdrop de Kyant; decodifica con FFmpeg (GPL; www.ffmpeg.org), en la versión para Media3 de Jellyfin (github.com/jellyfin/jellyfin-androidx-media); compuesto en Pinyon Script, EB Garamond, Montserrat, Nunito Sans y JetBrains Mono (SIL Open Font License). El robot de Android se reproduce o modifica a partir de trabajo creado y compartido por Google, y se usa según los términos de la licencia Creative Commons 3.0 Atribución.",
                    top = 6.dp,
                )
            }
        }
        item {
            // Shiny has no accounts: nothing to sign in to, and what's the listener's stays on this phone.
            Section("XI", "Tu cuenta y tus datos") {
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    app.aether.core.designsystem.component.Icon(Glyph.Check, size = 18.dp)
                    Spacer(Modifier.width(14.dp))
                    Words("Shiny no tiene cuentas", "Sin correo ni contraseña. Todo se guarda en este teléfono.", Modifier.weight(1f))
                }
                Rule()
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words("Borrar mis datos", "Historial, listas, descargas y ajustes.", Modifier.weight(1f))
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Borrar", small = true, onClick = { erasing = true })
                }
                Rule()
                Erase("Historial de escucha", null) { scope.launch { container.library.clearHistory() } }
                Erase("Búsquedas recientes", null) { scope.launch { container.library.clearSearches() } }
            }
        }
        item(key = "colophon") { Colophon() }
    }
    if (erasing) app.aether.ui.common.ConfirmDialog(
        "¿Borrar tus datos?",
        "Se borran de este teléfono tu historial, tus listas, tus me gusta, tus descargas y tus ajustes. No se puede deshacer. Shiny se cierra y vuelve a empezar.",
        "Borrar todo",
        onConfirm = {
            erasing = false
            // Android's own wipe of this app: everything it keeps, then it closes.
            (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).clearApplicationUserData()
        },
        onDismiss = { erasing = false },
    )
    if (adding) NameDialog("Dirección de la fuente", "https://", onDone = { typed ->
        adding = false
        val address = typed.trim()
        if (address in addresses) {
            addError = "Esa fuente ya está en tu lista."
            return@NameDialog
        }
        connecting = true
        scope.launch {
            when (val r = container.connectAddon(address)) {
                is Outcome.Ok -> {
                    container.sources.register(r.value)
                    settings.addAddon(address)
                    addError = null
                }
                is Outcome.Err -> addError = when (val e = r.error) {
                    is SourceError.NotPlayable -> e.reason ?: "Esa dirección no respondió como una fuente."
                    SourceError.Network, SourceError.Offline -> "Esa dirección no respondió. Revísala, revisa tu conexión y vuelve a intentarlo."
                    is SourceError.Server -> "Esa dirección respondió, pero no como una fuente${e.code?.let { " (respondió $it)" }.orEmpty()}."
                    else -> "Esa dirección no respondió como una fuente."
                }
            }
            connecting = false
        }
    }, onDismiss = { adding = false })
}

/**
 * A source the listener added: its name, where it is (the host alone: the rest of an address can
 * carry their token), how it's doing in its own words, and each setting it declares as a choice on the
 * bar of glass. One that asks for a lossless output says whether one is connected, and offers the
 * Nearby devices permission when that's all that stands between Bluetooth headphones and an answer.
 */
@Composable
private fun AddedSource(
    address: String,
    source: AddonSource?,
    chosen: Map<String, String>,
    output: app.aether.output.LosslessOutput.State,
    onChoose: (String, String) -> Unit,
    onRetry: () -> Unit,
    onOutputChanged: () -> Unit,
    onRemove: () -> Unit,
) {
    val host = remember(address) { AddonSource.base(address)?.host ?: address }
    // Read so the row follows the source as it's asked: an error, a rest, an answer.
    val changes = (source?.changes ?: remember { kotlinx.coroutines.flow.MutableStateFlow(0L) }).collectAsStateWithLifecycle()
    changes.value
    val wantsLossless = source?.manifest?.requiresLosslessOutput == true
    val context = androidx.compose.ui.platform.LocalContext.current
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { onOutputChanged() }
    val associate = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { onOutputChanged() }
    var companionTrouble by remember { mutableStateOf<String?>(null) }
    val nearbyGranted = android.os.Build.VERSION.SDK_INT < 31 ||
        androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val state = when {
            source == null -> "No disponible por ahora, en $host. Se volverá a consultar cuando vuelva la conexión."
            wantsLossless && !output.capable -> "$host. Pide usarse solo con una salida que transmita audio sin pérdida: audífonos con cable o USB, HDMI, o Bluetooth con LDAC, LHDC o aptX Lossless. " +
                when {
                    output.bluetoothCodec != null -> "Tus audífonos usan ${output.bluetoothCodec}, así que espera."
                    output.bluetoothCodecUnknown && !nearbyGranted -> "Android solo le indica a Shiny el códec de tus audífonos con Dispositivos cercanos."
                    output.needsCompanion -> "Android solo indica el códec de tus audífonos a una app que los conozca: permite a Shiny una vez, y podrá saber cuándo suenan por LDAC."
                    output.bluetoothCodecUnknown -> "Android aún no ha indicado el códec de tus audífonos: lo hace cuando se conectan."
                    else -> "No hay ninguna conectada, así que espera."
                } + (companionTrouble?.let { " ($it)" }.orEmpty())
            source.trouble != null -> "$host. En pausa: ${source.trouble}"
            source.lastError != null -> "$host. Su última respuesta: \u201c${source.lastError}\u201d"
            wantsLossless -> "$host. Salida sin pérdida conectada${output.bluetoothCodec?.let { " ($it)" }.orEmpty()}: se consulta primero para copias exactas de canciones de YouTube Music."
            else -> "$host. Se consulta primero para copias exactas de canciones de YouTube Music."
        }
        Words(source?.name ?: "Una fuente", state, Modifier.weight(1f))
        Spacer(Modifier.width(18.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (source == null) {
                GlassPill("Reintentar", small = true, onClick = onRetry)
                Spacer(Modifier.height(10.dp))
            }
            if (wantsLossless && output.bluetoothCodecUnknown && !nearbyGranted) {
                GlassPill("Dispositivos cercanos", small = true, lit = true, onClick = { ask.launch(android.Manifest.permission.BLUETOOTH_CONNECT) })
                Spacer(Modifier.height(10.dp))
            } else if (wantsLossless && output.needsCompanion) {
                GlassPill("Permitir audífonos", small = true, lit = true, onClick = {
                    val address = app.aether.output.LosslessOutput.headphonesAddress
                    if (address == null) {
                        companionTrouble = "Android no indicó qué audífonos están conectados."
                    } else {
                        app.aether.output.CodecCompanion.ask(
                            context, address,
                            onPending = { sender -> associate.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build()) },
                            onDone = { companionTrouble = null; onOutputChanged() },
                            onFailed = { why -> companionTrouble = why },
                        )
                    }
                })
                Spacer(Modifier.height(10.dp))
            }
            GlassPill("Quitar", small = true, onClick = onRemove)
        }
    }
    source?.manifest?.settings?.filter { it.type != app.aether.sources.addon.AddonSetting.Type.TEXT }?.forEach { setting ->
        val options = when (setting.type) {
            app.aether.sources.addon.AddonSetting.Type.SELECT -> setting.options
            else -> listOf(app.aether.sources.addon.AddonSetting.Option("No", "false"), app.aether.sources.addon.AddonSetting.Option("Sí", "true"))
        }.take(4)
        if (options.size < 2) return@forEach
        // The quality a source is asked for is its best unless the listener chose another.
        val value = chosen[setting.key]?.takeIf { v -> options.any { it.value == v } }
            ?: (if (setting.key == app.aether.sources.addon.AddonManifest.QUALITY) options.first().value else setting.accept(null))
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Txt(setting.label, Type.Label, color = Ink.Grey, upper = true)
            Spacer(Modifier.height(10.dp))
            GlassSegments(options.map { it.label }, options.indexOfFirst { it.value == value }.coerceAtLeast(0), { i -> onChoose(setting.key, options[i].value) })
        }
    }
    Rule()
}

/** A folder the listener chose, by its path below the storage's root ("Music/Lyrics"). */
private fun folderName(tree: String): String = runCatching {
    val id = android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(tree))
    id.substringAfter(':').ifBlank { "el almacenamiento del teléfono" }
}.getOrDefault("una carpeta")

/** What each lyrics library is, in a line. */
private val LibraryNotes = mapOf(
    "lrcred" to "Los tiempos de Apple Music, sílaba por sílaba, encontrados por la grabación.",
    "bini" to "Los mismos tiempos, emparejados con la propia grabación.",
    "betterlyrics" to "Los tiempos de Apple Music, palabra por palabra, de la biblioteca de la extensión de YouTube Music.",
    "lyricsplus" to "Sílaba por sílaba de varios catálogos, en servidores de la comunidad.",
    "unison" to "Letras escritas y votadas por los oyentes.",
    "lrclib" to "Una biblioteca abierta de letras, sincronizadas por línea.",
    "kugou" to "Sincronizadas por línea, y muy completa fuera del catálogo en inglés.",
)

/** A numbered head: the numeral in italic, the name in spaced capitals, a hairline beneath. */
@Composable
internal fun Section(number: String, title: String, top: androidx.compose.ui.unit.Dp = 48.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.separate().fillMaxWidth().padding(horizontal = Space.edge).padding(top = top)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(number, Type.Aside.copy(fontSize = 15.sp, lineHeight = 18.sp), color = Ink.Dim)
            Spacer(Modifier.width(12.dp))
            Txt(title, Type.Label, color = Ink.Grey, upper = true)
        }
        Spacer(Modifier.height(12.dp))
        Rule()
        content()
    }
}

/** A small picture with its name under it, outlined when it's the one chosen: as the welcome's covers. */
@Composable
private fun PreviewTile(name: String, on: Boolean, modifier: Modifier, ratio: Float, onClick: () -> Unit, picture: @Composable () -> Unit) {
    Column(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .border(if (on) 1.5.dp else 0.5.dp, Ink.White.copy(alpha = if (on) 0.9f else 0.25f), androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .quietClick(onClick)
            .semantics { selected = on }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(androidx.compose.foundation.shape.RoundedCornerShape(9.dp)).background(Ink.Black)) { picture() }
        Spacer(Modifier.height(8.dp))
        Txt(name, Type.Label, upper = true, color = if (on) Ink.White else Ink.Grey, maxLines = 1)
    }
}

/** Verse: a page of the song, the line being sung bright and bold. */
@Composable
private fun VerseSample() {
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
        val page = Type.Title.copy(fontSize = 12.sp, lineHeight = 15.sp)
        Txt("Bajo la luna", page, color = Ink.Grey)
        Txt("te canto", page.copy(fontSize = 16.sp, lineHeight = 19.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.W800), color = Ink.White)
        Txt("despacio", page, color = Ink.Grey)
        Txt("hasta el mar", page, color = Ink.Grey.copy(alpha = 0.5f))
    }
}

/** Constellations: each word a star, joined by a hairline, its word small beside it. */
@Composable
private fun StarsSample() {
    val stars = listOf(Offset(0.2f, 0.3f) to "te", Offset(0.55f, 0.2f) to "canto", Offset(0.75f, 0.55f) to "bajo", Offset(0.35f, 0.72f) to "la luna")
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val at = stars.map { Offset(it.first.x * size.width, it.first.y * size.height) }
            at.zipWithNext().forEach { (a, b) -> drawLine(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f), a, b, strokeWidth = 1f) }
            at.forEachIndexed { i, p ->
                val lit = i == 1
                drawCircle(androidx.compose.ui.graphics.Color.White.copy(alpha = if (lit) 0.22f else 0.1f), radius = if (lit) 9.dp.toPx() else 5.dp.toPx(), center = p)
                drawCircle(androidx.compose.ui.graphics.Color.White, radius = if (lit) 2.6.dp.toPx() else 1.6.dp.toPx(), center = p)
            }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            stars.forEachIndexed { i, (p, word) ->
                Txt(
                    word,
                    Type.Title.copy(fontSize = if (i == 1) 12.sp else 9.sp, lineHeight = 12.sp),
                    color = if (i == 1) Ink.White else Ink.Grey,
                    modifier = Modifier.offset(maxWidth * p.x + 6.dp, maxHeight * p.y + 4.dp),
                )
            }
        }
    }
}

/** Line: the song written by hand, in one stroke. */
@Composable
private fun LineSample() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            // The pen's trail running on from the words.
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.08f, size.height * 0.68f)
                cubicTo(size.width * 0.35f, size.height * 0.6f, size.width * 0.6f, size.height * 0.78f, size.width * 0.92f, size.height * 0.64f)
            }
            drawPath(path, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.4f), style = Stroke(width = 1.2f))
        }
        Txt("te canto", Type.Headline.copy(fontSize = 26.sp, lineHeight = 30.sp), color = Ink.White, maxLines = 1)
    }
}

@Composable
internal fun Rule() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
}

@Composable
internal fun Words(title: String, detail: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Txt(title, Type.TitleSmall)
        if (detail != null) {
            Spacer(Modifier.height(4.dp))
            Txt(detail, Type.Meta, color = Ink.Grey)
        }
    }
}

/** On or off: the words, and at the right a switch of the tab bar's glass whose lit drop slides to the choice. */
@Composable
internal fun Toggle(title: String, detail: String?, on: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = false) { role = Role.Switch; stateDescription = if (on) "Sí" else "No" }
            .padding(vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(title, detail, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        GlassSegments(listOf("No", "Sí"), if (on) 1 else 0, { if ((it == 1) != on) onToggle() })
    }
    Rule()
}

/** One of a few: the words, then the choices on one bar of glass, the chosen one under the lit drop. */
@Composable
internal fun Choice(title: String, detail: String?, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
        Words(title, detail)
        Spacer(Modifier.height(16.dp))
        GlassSegments(options, selected, onSelect)
    }
    Rule()
}

/**
 * Something you can wipe. Nothing goes on the first touch: the line asks you to touch again, for a
 * few seconds, and only that second touch clears it.
 */
@Composable
private fun Erase(title: String, detail: String?, onErase: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { delay(3500); armed = false } }
    LaunchedEffect(done) { if (done) { delay(2200); done = false } }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(title, detail, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        GlassPill(
            when { done -> "Borrado"; armed -> "Toca otra vez"; else -> "Borrar" },
            small = true,
            lit = armed,
            icon = if (done) Glyph.Check else null,
            onClick = { if (armed) { onErase(); armed = false; done = true } else if (!done) armed = true },
        )
    }
    Rule()
}

@Composable
internal fun Paragraph(text: String, top: androidx.compose.ui.unit.Dp = 16.dp) {
    Txt(text, Type.Body.copy(lineHeight = 21.sp), color = Ink.Grey, modifier = Modifier.padding(top = top, bottom = 4.dp))
}


/**
 * The computer, paired over the home network: the QR code it shows read once with the camera, and from then on the
 * playlists and liked songs are the same on both while they're on the same Wi-Fi with Shiny open.
 */
@Composable
private fun ComputerSection() {
    val container = LocalContainer.current
    val sync = container.sync
    val status by sync.status.collectAsStateWithLifecycle()
    var scanning by remember { mutableStateOf(false) }
    Section("VII", "Tu computadora") {
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            val detail = when {
                !status.paired -> "Tus listas y me gusta, iguales en el PC. Va por tu Wi-Fi."
                status.syncing -> "Sincronizando…"
                status.trouble != null -> status.trouble!!
                status.lastSync != null -> "Última sincronización: ${java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.forLanguageTag("es")).format(java.util.Date(status.lastSync!!))}"
                else -> "Vinculado. Esperando al PC."
            }
            Words(if (status.paired) "Vinculado${status.computer?.let { " con $it" }.orEmpty()}" else "Vincular con el PC", detail, Modifier.weight(1f))
            Spacer(Modifier.width(18.dp))
            if (!status.paired) GlassPill("Vincular", small = true, lit = true, onClick = { scanning = true })
            else GlassPill("Sincronizar", small = true, onClick = { sync.syncNow() })
        }
        if (status.paired) {
            Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassPill("Volver a escanear", small = true, onClick = { scanning = true })
                GlassPill("Desvincular", small = true, onClick = { sync.unpair() })
            }
        }
        Rule()
    }
    if (scanning) LinkScanner(onFound = { code -> scanning = false; sync.pair(code) }, onClose = { scanning = false })
}


/** A tone shelf's frequency and sharpness, under its own choice, once it's on. */
@Composable
private fun ToneShape(name: String, hzChoices: List<Float>, hz: Float, onHz: (Float) -> Unit, q: Float, onQ: (Float) -> Unit) {
    fun label(f: Float) = if (f >= 1000f) "${(f / 1000f).let { if (it == it.toInt().toFloat()) it.toInt().toString() else it.toString() }}k" else f.toInt().toString()
    Choice(
        title = "Frecuencia de $name".lowercase().replaceFirstChar { it.uppercase() },
        detail = "Hz desde donde ${if (name == "Graves") "suben los graves (hacia abajo)" else "suben los agudos (hacia arriba)"}.",
        options = hzChoices.map(::label),
        selected = hzChoices.indexOf(hz).coerceAtLeast(0),
        onSelect = { onHz(hzChoices[it]) },
    )
    val qs = app.aether.core.model.SoundBoost.QChoices
    Choice(
        title = "Forma de $name".lowercase().replaceFirstChar { it.uppercase() },
        detail = "Suave: la subida se reparte en más frecuencias. Marcada: más justa, con un pequeño realce en el punto de giro.",
        options = listOf("Suave", "Media", "Marcada"),
        selected = qs.indexOf(q).coerceAtLeast(0),
        onSelect = { onQ(qs[it]) },
    )
}
