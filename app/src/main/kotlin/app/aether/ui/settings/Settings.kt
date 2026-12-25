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
                Spacer(Modifier.height(14.dp))
                Txt("Cómo suena Shiny, cómo se mueve y qué guarda.", Type.Aside, color = Ink.Grey, align = TextAlign.Center)
            }
        }
        // First of all: how the whole app looks.
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge).padding(top = 28.dp)) {
                Toggle("Color", "Portadas, fotos y videos a color, y cada playlist, álbum y artista teñidos con su color. Apagado, todo en blanco y negro.", inColour) { settings.setInColour(!inColour) }
            }
        }
        item {
            // Shiny has no accounts: nothing to sign in to, and what's the listener's stays on this phone.
            Section("I", "Tu cuenta") {
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    app.aether.core.designsystem.component.Icon(Glyph.Check, size = 18.dp)
                    Spacer(Modifier.width(14.dp))
                    Words("Shiny no tiene cuentas", "Usas Shiny sin registrarte: no te pide correo, nombre ni contraseña. Tu historial, tus listas y tus ajustes se guardan aquí, en este teléfono.", Modifier.weight(1f))
                }
                Rule()
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words("Borrar mis datos", "Tu historial, tus listas, tus descargas y tus ajustes de este teléfono. Shiny vuelve a empezar desde la bienvenida.", Modifier.weight(1f))
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Borrar", small = true, onClick = { erasing = true })
                }
                Rule()
            }
        }
        item {
            Section("II", "Fuentes") {
                Words(
                    "Tus propias fuentes",
                    "Añade una fuente por su dirección: tu propio servidor, o una biblioteca que use el protocolo de addons de BitChord y LastWave. Para una canción de YouTube Music, primero se pide a tus fuentes una copia exacta (la misma grabación, la misma duración); la primera que la tenga la reproduce, sin pérdida si lo es, y YouTube Music reproduce lo que no tengan. Shiny solo reproduce medios abiertos y no incluye ninguna fuente.",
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
        item {
            Section("III", "Música en este teléfono") {
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Carpetas de música",
                        phoneFolders?.let { f -> songsIncluded(f, phoneChoice).let { n -> "${songCount(n)} de las carpetas que elegiste. Las notas de voz y el audio de otras apps quedan fuera salvo que los añadas." } }
                            ?: "Elige qué carpetas del teléfono lee Shiny. Aparecen en Inicio, bajo En este teléfono.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Elegir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.MusicFolders()) })
                }
                Rule()
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Archivos de letras",
                        if (lyricsFolders.isEmpty()) "La letra de una canción se lee de su propio archivo. Para leer archivos .lrc junto a tus canciones (Song.lrc para Song.flac), deja que Shiny lea la carpeta donde están."
                        else "Los archivos .lrc de ${lyricsFolders.joinToString { folderName(it) }}, para las canciones que están junto a ellos, y la letra dentro del archivo de cada canción.",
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
            Section("IV", "Sonido") {
                Toggle("Ahorro de datos", "Audio de menor bitrate para redes con datos limitados. Desactivado, suena lo mejor que tenga la fuente.", efficient) { settings.setEfficient(!efficient) }
                val djAutomix by settings.djAutomix.collectAsStateWithLifecycle()
                Toggle(
                    "Automix DJ",
                    "Cada cambio de canción se mezcla como un DJ: mide el tempo y el volumen de las dos, sale donde empieza el final de una y entra en el compás justo de la otra, con un fundido de potencia constante y quitando los graves de la que se va. Desactivado, vuelve el fundido cruzado de siempre.",
                    djAutomix,
                ) { settings.setDjAutomix(!djAutomix) }
                if (!djAutomix) Choice(
                    title = "Fundido cruzado",
                    detail = "El final de una canción y el inicio de la siguiente suenan juntos durante estos segundos, una bajando mientras la otra sube. Nunca entre canciones de un álbum que van enlazadas, ni mientras un DAC reproduce en bit-perfect.",
                    options = CrossfadeRules.Choices.map { if (it == 0) "No" else "$it" },
                    selected = CrossfadeRules.Choices.indexOf(crossfade).coerceAtLeast(0),
                    onSelect = { settings.setCrossfade(CrossfadeRules.Choices[it]) },
                )
                // For a phone that sounds too soft: more loudness (limited, so it doesn't distort) and more bass.
                val boost by settings.soundBoost.collectAsStateWithLifecycle()
                val steps = listOf(0, 3, 6, 9)
                Choice(
                    title = "Volumen extra",
                    detail = "Más fuerte que el máximo del teléfono, sin que se distorsione: un limitador cuida los picos.",
                    options = steps.map { if (it == 0) "No" else "+$it dB" },
                    selected = steps.indexOf(boost.volumeDb).coerceAtLeast(0),
                    onSelect = { settings.setSoundBoost(boost.copy(volumeDb = steps[it])) },
                )
                Choice(
                    title = "Graves",
                    detail = "Más bajo en toda la música.",
                    options = steps.map { if (it == 0) "No" else "+$it dB" },
                    selected = steps.indexOf(boost.bassDb).coerceAtLeast(0),
                    onSelect = { settings.setSoundBoost(boost.copy(bassDb = steps[it])) },
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Ecualizador",
                        eqShaping?.let { listOfNotNull(it.group, it.name).joinToString(" ") } ?: "Desactivado. Preajustes, correcciones medidas para tus audífonos o un perfil propio.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Abrir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.Equaliser) })
                }
                Rule()
            }
        }
        item {
            Section("V", "Sensación") {
                Toggle("Vibración", "Un toque ligero que se siente en las acciones importantes.", haptics) { settings.setHaptics(!haptics) }
                Toggle("Reducir movimiento", "Sin estiramientos, ondas ni deslizamientos. También sigue el ajuste de tu teléfono.", reduce) { settings.setReduceMotion(!reduce) }
                Toggle("Pantalla completa", "Se ocultan las barras de Android, el reloj de arriba y los botones de abajo, para que la página ocupe toda la pantalla. Deslizar desde el borde las muestra un momento.", fullScreen) { settings.setFullScreen(!fullScreen) }
                Choice(
                    title = "Cristal",
                    detail = "Simple es el cristal de PODIUM: esmerilado, iluminado en el borde, con las orillas de la pantalla fundiéndose a negro. Líquido curva la luz en cada borde y esmerila las orillas en vivo; le exige mucho más al teléfono.",
                    options = listOf("Simple", "Líquido"),
                    selected = if (simpleGlass) 0 else 1,
                    onSelect = { settings.setSimpleGlass(it == 0) },
                )
            }
        }
        item {
            Section("VI", "Reproduciendo") {
                Toggle(
                    "Letras sincronizadas",
                    "Letras al compás de la canción, palabra por palabra donde una biblioteca las tenga, de las bibliotecas de letras de abajo. Se consultan a la vez y se conserva la mejor respuesta; la consulta envía el título, artista, álbum y duración de la canción, nada más. Desactivado, se muestra la letra del propio servicio de música.",
                    timedLyrics,
                ) { settings.setTimedLyrics(!timedLyrics) }
                if (timedLyrics) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                        Txt("Bibliotecas", Type.Label, color = Ink.Grey, upper = true)
                        Spacer(Modifier.height(4.dp))
                        container.lyricsLibraries.forEach { library ->
                            val on = library.id !in sourcesOff
                            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Words(library.attribution.name, LibraryNotes[library.id], Modifier.weight(1f))
                                Spacer(Modifier.width(16.dp))
                                GlassSegments(listOf("No", "Sí"), if (on) 1 else 0, { if ((it == 1) != on) settings.setLyricsSource(library.id, !on) })
                            }
                        }
                    }
                    Rule()
                }
                Choice(
                    title = "Cómo se dibujan las letras",
                    detail = "Verso presenta la canción como una página que se canta, con cada palabra iluminándose al cantarse; toca una línea para ir a ella. Constelaciones pone cada palabra como una estrella en un cielo nocturno. Línea escribe la canción a mano, en un solo trazo continuo.",
                    options = listOf("Verso", "Constelaciones", "Línea"),
                    selected = when (lyricsStyle) { 2 -> 0; 1 -> 2; else -> 1 },
                    onSelect = { settings.setLyricsStyle(when (it) { 0 -> 2; 2 -> 1; else -> 0 }) },
                )
                Toggle(
                    "Letras en alfabeto latino",
                    "Las letras en otra escritura se muestran también en alfabeto latino: coreano como se pronuncia, chino en pinyin, japonés donde está en kana, y las demás. Se calcula en el teléfono; no se envía nada. El botón Latino en las letras lo activa y desactiva.",
                    romanise,
                ) { settings.setRomanise(!romanise) }
                Toggle(
                    "Video de la canción",
                    "La portada de una canción da paso a su cortometraje, en color, en los álbumes para los que Apple Music tiene uno, cuando ha cargado en su mejor calidad; un video musical se reproduce tal cual, al compás de la música. El botón de video en Reproduciendo también lo cambia. No se carga con conexión lenta ni con el ahorro de datos. La consulta a Apple envía el título y el artista de la canción; nada más. El cortometraje de una canción necesita Imágenes de artistas y álbumes.",
                    songVideo,
                ) { settings.setSongVideo(!songVideo) }
                Choice(
                    title = "Diseño del reproductor",
                    detail = "Cómo se ve Reproduciendo. El dial es el de siempre; el cartel pone la portada difuminada de fondo, el nombre de la canción grande y los controles pequeños abajo; el vinilo hace girar un disco con la portada de etiqueta y un brazo que avanza con la canción; el clásico es una portada cuadrada grande con el nombre debajo; el carrusel muestra la cola como una fila de portadas que se desliza para cambiar de canción; a tu medida lo armas tú: en Reproduciendo, el lápiz abre su editor para elegir el fondo, la portada, los botones, la barra y el texto, y subir o bajar los controles.",
                    options = listOf("Dial", "Cartel", "Vinilo", "Clásico", "Carrusel", "A tu medida"),
                    selected = playerDesign.coerceIn(0, 5),
                    onSelect = { settings.setPlayerDesign(it) },
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Mods del reproductor",
                        "Pantallas de Reproduciendo hechas por la comunidad, en el formato de Mochy Music. Añádelas desde un archivo o un enlace y elige cuál usar.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Abrir", small = true, trailingIcon = Glyph.Forward, onClick = { actions.nav.open(Route.PlayerMods) })
                }
                Choice(
                    title = "La portada",
                    detail = "Cómo se muestra la portada en Reproduciendo. Una canción con video musical lo reproduce en lugar de la portada cuando pulsas allí el botón de video.",
                    options = listOf("Original", "Mono", "Semitono", "ASCII", "Tramado"),
                    selected = artwork.mod(ArtTreatment.Cycle.size),
                    onSelect = { settings.setArtwork(it) },
                )
            }
        }
        item {
            Section("VII", "Artistas y álbumes") {
                Toggle(
                    "Imágenes de artistas y álbumes",
                    "Un retrato, la tipografía propia del artista y un cortometraje en la cabecera de su página, y la portada animada de un álbum en la suya, tomados de las páginas públicas de Apple Music, para quienes los tengan. También consulta qué tipo de música hacen tus artistas más escuchados, para tu Perfil. La consulta envía el nombre del artista y el título del álbum; nada más. Desactivado, o con el ahorro de datos para los cortometrajes, la página usa lo que da la fuente.",
                    artistArt,
                ) { settings.setArtistArt(!artistArt) }
            }
        }
        item {
            Section("VIII", "Tus datos") {
                Erase("Historial de escucha", "Todo lo que has escuchado, borrado de este teléfono.") { scope.launch { container.library.clearHistory() } }
                Erase("Búsquedas recientes", "Lo que has buscado en Descubrir.") { scope.launch { container.library.clearSearches() } }
            }
        }
        item { ComputerSection() }
        item {
            Section("X", "Actualización de software") {
                if (container.updates.looksByItself) {
                    Toggle(
                        "Buscar actualizaciones",
                        "Cuando Shiny se abre, pregunta a GitHub, como mucho cada pocas horas, si hay una versión más nueva, y te la ofrece. No se envía nada sobre ti con la consulta. La actualización se comprueba contra la versión publicada y debe estar firmada como tu Shiny antes de pedirle a Android que la instale.",
                        updatesAutomatic,
                    ) { container.updates.setAutomatic(!updatesAutomatic) }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "Shiny ${container.updates.version}",
                        if (container.updates.looksByItself) "La versión en este teléfono." else "Una versión de prueba: solo busca actualizaciones cuando se le pide, y las versiones se instalan desde GitHub.",
                        Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(18.dp))
                    GlassPill("Comprobar ahora", small = true, onClick = { container.updates.checkNow() })
                }
                Rule()
            }
        }
        item {
            Section("XI", "Privacidad") {
                Paragraph("Shiny no tiene analíticas ni cuentas. Tus me gusta, playlists e historial se quedan en este teléfono (y en tu PC, si los vinculas: van por tu Wi-Fi, cifrados, nunca por internet). Las únicas consultas que hace son las que cargan páginas y reproducen música y, si las dejas activadas, las de letras sincronizadas, video de la canción, imágenes de artistas y álbumes, y una versión más nueva de Shiny. La música del teléfono se lee en el teléfono.")
            }
        }
        item {
            Section("XII", "Acerca de") {
                Spacer(Modifier.height(16.dp))
                Txt("Shiny ${container.updates.version}", Type.TitleSmall)
                // What went wrong last time AETHER closed by itself: kept on the phone, sent only if you send it.
                var crash by remember { mutableStateOf(app.aether.CrashNote.read(context)) }
                crash?.let { note ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Words("Shiny se cerró solo", "Lo que falló queda guardado en este teléfono. Compártelo con quien hace Shiny, si quieres; si no, no se envía nada.", Modifier.weight(1f))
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
                    "Software libre bajo la GNU GPL v3. Construido sobre el trabajo de PODIUM, LastWave, BitChord y NewPipe, Media3, Coil y Backdrop de Kyant; compuesto en Pinyon Script, EB Garamond, Montserrat y JetBrains Mono (SIL Open Font License).",
                    top = 6.dp,
                )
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
private fun Section(number: String, title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.separate().fillMaxWidth().padding(horizontal = Space.edge).padding(top = 48.dp)) {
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

@Composable
private fun Rule() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
}

@Composable
private fun Words(title: String, detail: String?, modifier: Modifier = Modifier) {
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
private fun Toggle(title: String, detail: String, on: Boolean, onToggle: () -> Unit) {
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
private fun Choice(title: String, detail: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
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
private fun Erase(title: String, detail: String, onErase: () -> Unit) {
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
private fun Paragraph(text: String, top: androidx.compose.ui.unit.Dp = 16.dp) {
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
    Section("IX", "Tu computadora") {
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            val detail = when {
                !status.paired -> "Tus playlists, sus transiciones y tus me gusta, iguales aquí y en Shiny del PC. Va por tu Wi-Fi, cifrado: nada pasa por internet. En el PC: Ajustes → Tu teléfono → Vincular, y escanea el código."
                status.syncing -> "Sincronizando…"
                status.trouble != null -> status.trouble!!
                status.lastSync != null -> "Última sincronización: ${java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.forLanguageTag("es")).format(java.util.Date(status.lastSync!!))}${status.last?.let { " · $it" }.orEmpty()}. Se sincroniza solo mientras Shiny está abierto en los dos, en el mismo Wi-Fi."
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
