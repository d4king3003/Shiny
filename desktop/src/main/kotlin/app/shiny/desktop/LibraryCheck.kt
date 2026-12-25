package app.shiny.desktop

import app.aether.WantedSong
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

/**
 * Checks the listener's library end to end, in a folder of its own that's thrown away afterwards
 * (`./gradlew :desktop:libraryCheck`, needs the network): liked songs, playlists and history are
 * written and read back from the file; a Spotify playlist and a YouTube playlist are imported live.
 * Says what passed and what didn't; nothing here touches the listener's real library.
 */
fun main(): Unit = runBlocking {
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-library-check").apply { deleteRecursively(); mkdirs() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String = "") { println("CHECK ${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) "  ($detail)" else ""}"); if (!ok) failed++ }

    val first = services(scope, folder, language = "es", volume = 0f)
    val songs = (first.source.search("bad bunny") as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>().orEmpty()
    check("the catalogue answers a search", songs.size >= 4, "${songs.size} songs")
    if (songs.size < 4) exitProcess(1)

    // Liked songs, a playlist with its changes, history.
    first.library.setLiked(songs[0], true); first.library.setLiked(songs[1], true); first.library.setLiked(songs[1], false)
    val id = first.library.createPlaylist("Prueba", tracks = songs.take(3), missing = listOf(WantedSong("No existe", "Nadie", 1_000)))
    first.library.add(id, listOf(songs[3])); first.library.removeAt(id, 0); first.library.rename(id, "Prueba dos")
    first.library.replaceAt(id, 0, songs[0]); first.library.resolve(id, WantedSong("No existe", "Nadie", 1_000), songs[2])
    val gone = first.library.createPlaylist("Para borrar"); first.library.delete(gone)
    first.library.played(songs[0]); first.library.played(songs[1])
    first.settings.change { it.copy(dataSaver = true, cover = 2, volume = 0.4f) }
    delay(1_200) // the file is written a moment after the last change

    // Read back by a library made anew, as the app does when it's opened again.
    val again = services(scope, folder, language = "es", volume = 0f)
    val shelf = again.library.shelf.value
    val list = shelf.playlist(id)
    check("liked songs are kept between runs", shelf.liked.map { it.id } == listOf(songs[0].id))
    check("a playlist keeps its name, its songs and their order", list?.title == "Prueba dos" && list.tracks.map { it.id } == listOf(songs[0].id, songs[2].id, songs[3].id, songs[2].id), list?.tracks?.joinToString { it.title }.orEmpty())
    check("a song that was found leaves the missing list", list?.missing?.isEmpty() == true)
    check("a deleted playlist stays deleted", shelf.playlist(gone) == null && shelf.playlists.size == 1)
    check("history is kept, newest first", shelf.history.map { it.track.id } == listOf(songs[1].id, songs[0].id))
    check("a song comes back whole (artists, cover, length)", shelf.liked.firstOrNull()?.let { it.artwork.sizes == songs[0].artwork.sizes && it.artists == songs[0].artists && it.durationMs == songs[0].durationMs } == true)
    check("settings are kept between runs", again.settings.prefs.value.let { it.dataSaver && it.cover == 2 && it.volume == 0.4f })

    // A playlist's own photo: kept as a copy of Shiny's own, through a restart, and let go of when it's taken off.
    val picture = java.io.File(folder, "picked.png").apply {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(2400, 1600)
        surface.canvas.clear(0xFF3366CC.toInt())
        writeBytes(surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
    }
    val notAPicture = java.io.File(folder, "notes.txt").apply { writeText("no soy una foto") }
    val art = java.io.File(folder, "playlist_art")
    check("a picture is taken as a playlist's photo", again.library.setPhoto(id, picture))
    val photo = again.library.shelf.value.playlist(id)?.photo
    val kept = photo?.let { java.io.File(it) }
    check("the photo is a copy in Shiny's own folder, made smaller", kept != null && kept.isFile && kept.parentFile == art && org.jetbrains.skia.Image.makeFromEncoded(kept.readBytes()).width == 1600, photo.orEmpty())
    check("a file that isn't a picture is refused and changes nothing", !again.library.setPhoto(id, notAPicture) && again.library.shelf.value.playlist(id)?.photo == photo)
    check("changing the photo leaves only the new one", again.library.setPhoto(id, picture) && (art.listFiles()?.count { it.name.startsWith("$id-") } == 1))
    delay(1_200)
    val third = services(scope, folder, language = "es", volume = 0f)
    val reopened = third.library.shelf.value.playlist(id)?.photo
    check("the photo is still there after a restart", reopened != null && java.io.File(reopened).isFile)
    third.library.setPhoto(id, null)
    check("taking the photo off deletes its file", third.library.shelf.value.playlist(id)?.photo == null && art.listFiles()?.none { it.name.startsWith("$id-") } != false)
    val doomed = third.library.createPlaylist("Con foto")
    third.library.setPhoto(doomed, picture)
    third.library.delete(doomed)
    check("deleting a playlist deletes its photo", art.listFiles()?.none { it.name.startsWith("$doomed-") } != false)
    delay(1_200)

    // Moving songs, a playlist's own search and its order.
    val order = third.library.createPlaylist("Para ordenar", tracks = songs.take(5))
    third.library.move(order, 0, 3)
    third.library.move(order, 4, 0)
    val moved = third.library.shelf.value.playlist(order)!!.tracks.map { it.id }
    check("a song moved to another place is there, the rest in their order", moved == listOf(songs[4], songs[1], songs[2], songs[3], songs[0]).map { it.id }, moved.joinToString { id -> songs.indexOfFirst { it.id == id }.toString() })
    third.library.setSort(order, PlaylistSort.Title)
    val tracks5 = third.library.shelf.value.playlist(order)!!.tracks
    val byTitle = playlistView(tracks5, PlaylistSort.Title, "").map { tracks5[it].title }
    check("sorted by title, A to Z, without changing the playlist's own order", byTitle == tracks5.map { it.title }.sortedBy { plain(it) } && third.library.shelf.value.playlist(order)!!.tracks.map { it.id } == moved, byTitle.joinToString())
    val target = tracks5[2]
    val word = target.title.split(' ').first { it.length >= 3 }
    val askedPlainly = plain(word).uppercase()
    val foundIt = playlistView(tracks5, PlaylistSort.Own, askedPlainly).map { tracks5[it].id }
    check("the search finds a song without accents or case", target.id in foundIt, "\"$askedPlainly\" → ${foundIt.size}")
    check("a search that matches nothing shows nothing", playlistView(tracks5, PlaylistSort.Own, "zzqqxx").isEmpty())
    check("the search looks in the artist's name too", playlistView(tracks5, PlaylistSort.Own, plain(tracks5[0].artists.first().name)).contains(0))
    delay(1_200)
    val fourth = services(scope, folder, language = "es", volume = 0f).library.shelf.value.playlist(order)
    check("the order chosen and the moves are kept between runs", fourth?.sort == PlaylistSort.Title && fourth.tracks.map { it.id } == moved)

    // A library written before photos existed still opens as it was.
    val old = java.io.File(folder, "old").apply { mkdirs() }
    java.io.File(old, "library.json").writeText("""{"liked":[],"playlists":[{"id":7,"title":"Antigua","tracks":[],"missing":[]}],"history":[]}""")
    val oldShelf = services(scope, old, language = "es", volume = 0f).library.shelf.value
    check("a library without photos still opens", oldShelf.playlist(7)?.let { it.title == "Antigua" && it.photo == null && it.sort == PlaylistSort.Own } == true)

    // Listen's own shelves: made from the history, kept on disk, and there at once when the app opens again.
    val made = forYou(again.source, tasteOf(again.library.shelf.value))
    check("recommendations are made from the history", made.mixes.isNotEmpty() && made.songs.isNotEmpty(), "${made.mixes.size} mixes (${made.mixes.joinToString { it.title }}), ${made.songs.size} songs, ${made.yours.size} artists, ${made.similar.size} similar, ${made.releases.size} releases")
    val keptFile = java.io.File(folder, "for_you.json")
    keptFile.writeText(forYouJson(made).toString())
    val read = readForYou(keptFile)
    check("recommendations come back whole from disk",
        read != null && read.mixes.map { m -> m.id to m.tracks.map { it.id } } == made.mixes.map { m -> m.id to m.tracks.map { it.id } } &&
            read.songs.map { it.id } == made.songs.map { it.id } && read.yours.map { it.id to it.subtitle } == made.yours.map { it.id to it.subtitle } &&
            read.similar.map { it.id } == made.similar.map { it.id } && read.releases.map { it.id to it.year } == made.releases.map { it.id to it.year } && read.day == made.day,
        "${keptFile.length() / 1024} KB")
    val opened = services(scope, folder, language = "es", volume = 0f)
    check("a reopened app shows them at once, before asking anything", opened.forYou.state.value is ForYouState.Ready)
    keptFile.writeText("{ medio archivo")
    check("a damaged file is ignored, not trusted", readForYou(keptFile) == null && services(scope, folder, language = "es", volume = 0f).forYou.state.value is ForYouState.Making)

    // Who a playlist is named for.
    val named = app.shiny.desktop.ui.artistNamed(again.source, "Lo mejor de Bad Bunny", emptyList())
    check("a playlist named for an artist finds them", named?.page?.artist?.name.equals("Bad Bunny", ignoreCase = true), named?.page?.artist?.name.orEmpty())
    val nobody = app.shiny.desktop.ui.artistNamed(again.source, "Para la noche", emptyList())
    check("a playlist with no artist's name finds nobody", nobody != null && nobody.page == null, nobody?.page?.artist?.name.orEmpty())

    // Imports, live.
    suspend fun import(link: String): ImportState? {
        again.importer.start(link)
        repeat(240) { delay(500); val s = again.importer.state.value; if (s != null && s !is ImportState.Working) { again.importer.seen(); return s } }
        return again.importer.state.value
    }
    val spotify = import("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")
    check("a Spotify playlist is imported", spotify is ImportState.Done && spotify.found >= 30, spotify.toString())
    (spotify as? ImportState.Done)?.let { d ->
        val made = again.library.shelf.value.playlist(d.playlistId)
        check("its songs and what's missing are in the library", made != null && made.tracks.size == d.found && made.missing.size == d.missing, "${made?.tracks?.size} songs, ${made?.missing?.size} missing")
    }
    val listed = (again.source.search("top hits playlist") as? Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Playlist>()?.firstOrNull()
    val youtube = listed?.let { import("https://music.youtube.com/playlist?list=${it.id.key}") }
    check("a YouTube playlist is imported", youtube is ImportState.Done && youtube.found > 0, youtube.toString())
    val bad = import("https://example.com/nada")
    check("a link that's neither says so", bad is ImportState.Failed, bad.toString())
    val versions = again.importer.versions(WantedSong("Creep", "Radiohead", 238_000))
    check("versions of a song are offered, the likeliest first", versions.firstOrNull()?.let { it.title.contains("Creep", true) && it.artistLine.contains("Radiohead", true) } == true, versions.take(2).joinToString { it.title + " / " + it.artistLine })

    folder.deleteRecursively()
    println(if (failed == 0) "CHECK ALL PASSED" else "CHECK $failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
