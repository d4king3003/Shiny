package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.aether.core.model.Track
import app.shiny.desktop.Downloads

/*
 * Keeping songs, on the pages: a key for a whole list (a playlist, an album, a mix), a mark on each kept song, and
 * the line in a song's menu. All of it reads the one list of what's kept (app.downloads).
 */

/** Where [tracks] stand: how many are kept, how many on their way, how many couldn't be. */
data class KeptCount(val kept: Int, val going: Int, val failed: Int, val total: Int) {
    val all get() = total > 0 && kept == total
}

@Composable
fun keptCount(tracks: List<Track>): KeptCount {
    val entries by LocalApp.current.downloads.entries.collectAsState()
    val songs = tracks.filter { it.available }.distinctBy { it.id }
    var kept = 0
    var going = 0
    var failed = 0
    for (t in songs) when (entries[t.id.value]?.status) {
        Downloads.Status.Kept -> kept++
        Downloads.Status.Queued, Downloads.Status.Keeping -> going++
        Downloads.Status.Failed -> failed++
        null -> Unit
    }
    return KeptCount(kept, going, failed, songs.size)
}

/**
 * The key that keeps a whole list: "Descargar", then how far it's got, then "Descargada" (which offers to let the
 * songs go again). Songs that couldn't be kept are tried again by pressing it once more.
 */
@Composable
fun KeepAllPill(tracks: List<Track>, what: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = keptCount(tracks)
    if (c.total == 0) return
    when {
        c.all -> Pill("Descargada", {
            nav.confirm = Confirm("¿Quitar las descargas de $what?", "Se borran sus archivos de la carpeta Música\\Shiny. Podrás volver a descargarlas.", "Quitar") {
                tracks.forEach { app.downloads.forget(it.id) }
            }
        }, icon = Glyph.Check, lit = true)
        c.going > 0 -> Pill("Descargando ${c.kept} de ${c.total}", { }, icon = Glyph.Download)
        else -> Pill(if (c.failed > 0) "Reintentar descarga (${c.failed})" else if (c.kept > 0) "Descargar el resto (${c.total - c.kept})" else "Descargar", { app.downloads.keep(tracks) }, icon = Glyph.Download)
    }
}

/** A song's mark beside its length: kept (a small filled circle with its arrow), or a ring filling as it's kept. */
@Composable
fun KeptMark(track: Track) {
    val entries by LocalApp.current.downloads.entries.collectAsState()
    val e = entries[track.id.value] ?: return
    when (e.status) {
        Downloads.Status.Kept -> Icon(Glyph.Download, size = 14.dp, color = Ink.White)
        Downloads.Status.Queued, Downloads.Status.Keeping -> Canvas(Modifier.size(14.dp)) {
            val w = 1.6.dp.toPx()
            drawCircle(Ink.Hairline, radius = size.minDimension / 2 - w, style = Stroke(w))
            drawArc(Ink.White, -90f, 360f * e.progress, false, Offset(w, w), Size(size.width - 2 * w, size.height - 2 * w), style = Stroke(w))
        }
        Downloads.Status.Failed -> Icon(Glyph.Close, size = 12.dp, color = Ink.Dim)
    }
}

/** The line of a song's menu that keeps it or lets it go. */
@Composable
fun KeepMenuLine(track: Track, then: (() -> Unit) -> () -> Unit) {
    val app = LocalApp.current
    val entries by app.downloads.entries.collectAsState()
    val e = entries[track.id.value]
    when (e?.status) {
        Downloads.Status.Kept -> MenuLine(Glyph.Trash, "Quitar descarga", then { app.downloads.forget(track.id) })
        Downloads.Status.Queued, Downloads.Status.Keeping -> MenuLine(Glyph.Close, "Cancelar descarga (${(e.progress * 100).toInt()} %)", then { app.downloads.forget(track.id) })
        Downloads.Status.Failed -> MenuLine(Glyph.Download, "Reintentar descarga", then { app.downloads.keep(listOf(track)) })
        null -> if (track.available) MenuLine(Glyph.Download, "Descargar", then { app.downloads.keep(listOf(track)) })
    }
}
