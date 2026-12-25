@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.SearchField
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Artist
import app.aether.core.model.Artwork
import app.aether.core.model.Outcome
import app.aether.ui.account.SignInActivity
import app.aether.ui.common.LocalContainer
import kotlinx.coroutines.delay
import kotlin.math.absoluteValue

/** The steps after the welcome, each its own page: who you listen to, your player, the look, the basics, and YouTube Music. */
private const val Steps = 5

/** The first visit's set-up, over the welcome's water: one step at a time, each one optional. */
@Composable
internal fun Setup(onDone: () -> Unit, onBack: () -> Unit, preview: Boolean = false) {
    val container = LocalContainer.current
    val settings = container.settings
    // Previewing (debug builds), whatever is tried here is put back as it was on the way out.
    if (preview) androidx.compose.runtime.DisposableEffect(Unit) {
        val artists = settings.startingArtists.value
        val design = settings.playerDesign.value
        val colour = settings.inColour.value
        val lyrics = settings.lyricsStyle.value
        val reduce = settings.reduceMotion.value
        val name = settings.profileName.value
        val efficient = settings.efficient.value
        val artistArt = settings.artistArt.value
        val songVideo = settings.songVideo.value
        val automix = settings.djAutomix.value
        onDispose {
            settings.setStartingArtists(artists)
            settings.setPlayerDesign(design)
            settings.setInColour(colour)
            settings.setLyricsStyle(lyrics)
            settings.setReduceMotion(reduce)
            settings.setProfileName(name.orEmpty())
            settings.setEfficient(efficient)
            settings.setArtistArt(artistArt)
            settings.setSongVideo(songVideo)
            settings.setDjAutomix(automix)
        }
    }
    var step by remember { mutableIntStateOf(1) }
    val picked = remember { mutableStateListOf<Artist>().apply {
        settings.startingArtists.value.forEach { (n, i, u) -> add(Artist(app.aether.core.model.MediaId(i), n, if (u.isBlank()) Artwork.None else Artwork.single(u))) }
    } }
    val design by settings.playerDesign.collectAsStateWithLifecycle()
    var player by remember { mutableIntStateOf(design.coerceIn(0, PlayerNames.lastIndex)) }
    val focus = LocalFocusManager.current

    fun next() {
        focus.clearFocus()
        when (step) {
            1 -> settings.setStartingArtists(picked.map { Triple(it.name, it.id.value, it.artwork.url(720).orEmpty()) })
            2 -> settings.setPlayerDesign(player)
        }
        if (step < Steps) step++ else onDone()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
            .padding(horizontal = Space.edge),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(
                "Atrás",
                Type.Label,
                color = Ink.Grey,
                upper = true,
                modifier = Modifier.quietClick { focus.clearFocus(); if (step > 1) step-- else onBack() }.padding(vertical = 8.dp, horizontal = 2.dp),
            )
            Spacer(Modifier.weight(1f))
            // One dash a step; the ones done and the one you're on are lit.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(Steps) { i ->
                    val lit by animateFloatAsState(if (i < step) 1f else 0.22f, label = "dash")
                    Box(Modifier.width(18.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(Ink.White.copy(alpha = lit)))
                }
            }
        }
        AnimatedContent(
            targetState = step,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "step",
        ) { s ->
            Column(Modifier.fillMaxSize().padding(top = 26.dp)) {
                when (s) {
                    1 -> ArtistsStep(picked)
                    2 -> PlayerStep(player) { player = it }
                    3 -> LookStep()
                    4 -> BasicsStep()
                    else -> AccountStep()
                }
            }
        }
        val label = when {
            step == 1 && picked.isEmpty() -> "Omitir"
            step == 2 -> "Usar ${PlayerNames[player]}"
            step == Steps -> "Entrar"
            else -> "Siguiente"
        }
        GlassButton(label, onClick = ::next, modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp), lit = true)
    }
}

@Composable
private fun Heading(title: String, line: String) {
    Txt(title, Type.Display, color = Ink.White)
    Spacer(Modifier.height(6.dp))
    Txt(line, Type.Meta, color = Ink.Grey)
    Spacer(Modifier.height(20.dp))
}

// ---- 1. Your artists ----

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.ArtistsStep(picked: MutableList<Artist>) {
    val container = LocalContainer.current
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<Artist>()) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { found = emptyList(); loading = false; return@LaunchedEffect }
        loading = true
        delay(350)
        found = runCatching {
            val source = container.sources.primary
            val first = (source.search(q, null) as? Outcome.Ok)?.value
            val artists = first?.filters?.firstOrNull { it.label.contains("rtist", ignoreCase = true) }
            val list = if (artists != null) (source.search(q, artists) as? Outcome.Ok)?.value?.items else first?.items
            list.orEmpty().filterIsInstance<Artist>().distinctBy { it.name.lowercase() }.take(12)
        }.getOrDefault(emptyList())
        loading = false
    }
    Heading("Tus artistas", "Elige hasta 5. Saldrán en Inicio, y poco a poco darán paso a los que más escuches.")
    SearchField(query, { query = it }, { query = it }, loading = loading)
    Spacer(Modifier.height(18.dp))
    // The chosen ones first, then what the search found (without repeating them).
    val shown = picked + found.filter { f -> picked.none { it.name.equals(f.name, ignoreCase = true) } }
    if (shown.isEmpty()) {
        Txt(
            "Busca a los artistas que escuchas.",
            Type.Meta,
            color = Ink.Grey,
            align = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 30.dp),
        )
    } else {
        LazyVerticalGrid(
            GridCells.Fixed(3),
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shown, key = { it.name.lowercase() }) { a ->
                val on = picked.any { it.name.equals(a.name, ignoreCase = true) }
                Column(
                    Modifier.quietClick {
                        if (on) picked.removeAll { it.name.equals(a.name, ignoreCase = true) } else if (picked.size < 5) picked.add(a)
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        TreatedArtwork(
                            a.artwork,
                            ArtTreatment.Print,
                            Modifier.size(84.dp).clip(CircleShape)
                                .then(if (on) Modifier.border(2.dp, Ink.White, CircleShape) else Modifier)
                                .graphicsLayer { alpha = if (on || picked.size < 5) 1f else 0.45f },
                            sizeHintPx = 260,
                        )
                        if (on) Box(Modifier.size(24.dp).clip(CircleShape).background(Ink.White), contentAlignment = Alignment.Center) {
                            Icon(Glyph.Check, size = 12.dp, color = Ink.Black)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Txt(a.name, Type.TitleSmall, color = if (on) Ink.White else Ink.Grey, maxLines = 1, align = TextAlign.Center)
                }
            }
        }
    }
}

// ---- 2. Your player ----

private val PlayerPictures = listOf(
    app.aether.R.drawable.setup_player_0, app.aether.R.drawable.setup_player_1, app.aether.R.drawable.setup_player_2,
    app.aether.R.drawable.setup_player_3, app.aether.R.drawable.setup_player_4, app.aether.R.drawable.setup_player_5,
)

internal val PlayerNames = listOf("Dial", "Cartel", "Vinilo", "Clásico", "Carrusel", "A tu medida")
private val PlayerLines = listOf(
    "La portada en un dial que gira con la canción.",
    "La portada difuminada de fondo y el nombre grande.",
    "Un disco que gira con la portada de etiqueta.",
    "Una portada cuadrada grande con el nombre debajo.",
    "La cola como una fila de portadas que se desliza.",
    "Lo armas tú: fondo, portada, botones y texto.",
)

@Composable
private fun PlayerStep(selected: Int, onSelect: (Int) -> Unit) {
    val pager = rememberPagerState(initialPage = selected) { PlayerNames.size }
    LaunchedEffect(pager.currentPage) { onSelect(pager.currentPage) }
    Heading("Tu reproductor", "Desliza para verlos y quédate con el que más te guste.")
    // Real pictures of each player (with a made-up song of the app's own), a phone's shape each.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    val pageWidth = 210.dp
    HorizontalPager(
        pager,
        Modifier.fillMaxWidth().height(pageWidth / 480f * 984f),
        contentPadding = PaddingValues(horizontal = (maxWidth - pageWidth) / 2),
        pageSize = androidx.compose.foundation.pager.PageSize.Fixed(pageWidth),
        pageSpacing = 14.dp,
    ) { page ->
        val off = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { val s = 1f - off * 0.12f; scaleX = s; scaleY = s; alpha = 1f - off * 0.5f }
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xFF0E0E0E))
                .border(if (page == pager.currentPage) 1.5.dp else 0.5.dp, Ink.White.copy(alpha = if (page == pager.currentPage) 0.9f else 0.25f), RoundedCornerShape(26.dp)),
        ) {
            androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(PlayerPictures[page]),
                contentDescription = PlayerNames[page],
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    }
    Spacer(Modifier.height(16.dp))
    Txt(PlayerNames[pager.currentPage], Type.Title, color = Ink.White, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Txt(PlayerLines[pager.currentPage], Type.Meta, color = Ink.Grey, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Txt("Puedes cambiarlo cuando quieras en Ajustes.", Type.Meta.copy(fontSize = 12.sp), color = Ink.Dim, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

// ---- 3. How it looks ----

@Composable
private fun LookStep() {
    val settings = LocalContainer.current.settings
    val colour by settings.inColour.collectAsStateWithLifecycle()
    val lyrics by settings.lyricsStyle.collectAsStateWithLifecycle()
    val reduce by settings.reduceMotion.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Heading("Cómo se ve", "Todo se puede cambiar después en Ajustes.")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LookTile("Blanco y negro", !colour, Modifier.weight(1f), app.aether.R.drawable.setup_look_mono) { settings.setInColour(false) }
            LookTile("A color", colour, Modifier.weight(1f), app.aether.R.drawable.setup_look_colour) { settings.setInColour(true) }
        }
        Spacer(Modifier.height(26.dp))
        Option("Las letras", "Verso, una página que se canta; Constelaciones, cada palabra como una estrella; Línea, escrita a mano en un solo trazo.") {
            GlassSegments(listOf("Verso", "Constelaciones", "Línea"), when (lyrics) { 2 -> 0; 1 -> 2; else -> 1 }, { settings.setLyricsStyle(when (it) { 0 -> 2; 2 -> 1; else -> 0 }) })
        }
        Option("Menos movimiento", "Sin estiramientos, ondas ni deslizamientos.") {
            GlassSegments(listOf("No", "Sí"), if (reduce) 1 else 0, { settings.setReduceMotion(it == 1) })
        }
    }
}

@Composable
private fun LookTile(name: String, on: Boolean, modifier: Modifier, picture: Int, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .border(if (on) 1.5.dp else 0.5.dp, Ink.White.copy(alpha = if (on) 0.9f else 0.25f), RoundedCornerShape(18.dp))
            .quietClick(onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(picture),
            contentDescription = name,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(10.dp)),
        )
        Spacer(Modifier.height(8.dp))
        Txt(name, Type.TitleSmall, color = if (on) Ink.White else Ink.Grey, maxLines = 1)
    }
}

@Composable
private fun Option(title: String, line: String, control: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 22.dp)) {
        Txt(title, Type.TitleSmall, color = Ink.White)
        Spacer(Modifier.height(3.dp))
        Txt(line, Type.Meta, color = Ink.Grey)
        Spacer(Modifier.height(12.dp))
        control()
    }
}

// ---- 4. The basics ----

@Composable
private fun BasicsStep() {
    val settings = LocalContainer.current.settings
    val name by settings.profileName.collectAsStateWithLifecycle()
    var typed by remember { mutableStateOf(name.orEmpty()) }
    val efficient by settings.efficient.collectAsStateWithLifecycle()
    val artistArt by settings.artistArt.collectAsStateWithLifecycle()
    val songVideo by settings.songVideo.collectAsStateWithLifecycle()
    val automix by settings.djAutomix.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Heading("Lo básico", "Cómo quieres que suene y qué quieres que cargue.")
        Option("Tu nombre", "Para tu perfil. Se queda en el teléfono.") {
            BasicTextField(
                value = typed,
                onValueChange = { typed = it.take(30); settings.setProfileName(typed) },
                singleLine = true,
                textStyle = Type.Title.copy(color = Ink.White),
                cursorBrush = SolidColor(Ink.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().border(0.5.dp, Ink.White.copy(alpha = 0.3f), RoundedCornerShape(50)).padding(horizontal = 20.dp, vertical = 14.dp)) {
                        if (typed.isEmpty()) Txt("Escribe tu nombre", Type.Title, color = Ink.Dim)
                        field()
                    }
                },
            )
        }
        Option("Automix DJ", "Cada cambio de canción se mezcla como un DJ, en el compás justo.") {
            GlassSegments(listOf("No", "Sí"), if (automix) 1 else 0, { settings.setDjAutomix(it == 1) })
        }
        Option("Ahorro de datos", "Audio de menor calidad para gastar menos datos.") {
            GlassSegments(listOf("No", "Sí"), if (efficient) 1 else 0, { settings.setEfficient(it == 1) })
        }
        Option("Fotos de artistas y álbumes", "Fotos grandes de los artistas y portadas en mejor calidad.") {
            GlassSegments(listOf("No", "Sí"), if (artistArt) 1 else 0, { settings.setArtistArt(it == 1) })
        }
        Option("Video de la canción", "La portada da paso a su video corto cuando lo tiene.") {
            GlassSegments(listOf("No", "Sí"), if (songVideo) 1 else 0, { settings.setSongVideo(it == 1) })
        }
    }
}

// ---- 5. YouTube Music ----

@Composable
private fun AccountStep() {
    val container = LocalContainer.current
    val context = LocalContext.current
    val session by container.account.cookies.collectAsStateWithLifecycle()
    Heading("YouTube Music", "Opcional. Si tienes cuenta, puedes traer tus me gusta, tus playlists y un Inicio hecho para ti.")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(
            "Shiny solo lee tu cuenta: no da me gusta, no cambia tus playlists ni publica nada.",
            "Lo que es de Shiny (tu reproductor, tus transiciones, tus estadísticas) se queda en el teléfono.",
            "Puedes iniciar o cerrar sesión cuando quieras en Ajustes.",
        ).forEach { Txt("·  $it", Type.Meta, color = Ink.Grey) }
    }
    Spacer(Modifier.height(28.dp))
    if (session != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.Check, size = 14.dp)
            Spacer(Modifier.width(8.dp))
            Txt("Sesión iniciada", Type.Label, color = Ink.White, upper = true)
        }
    } else {
        GlassButton("Iniciar sesión", onClick = { context.startActivity(SignInActivity.intent(context)) }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Txt("O toca Entrar para usar Shiny sin cuenta.", Type.Meta, color = Ink.Dim, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
