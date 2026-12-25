package app.shiny.desktop

import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import kotlin.system.exitProcess

/**
 * Finds Apple's art for a real artist, album and song through the shared provider, and plays each film
 * for a few seconds to measure it (`./gradlew :desktop:filmProbe`, needs the network): which copy was
 * taken, how many pictures a second came, and what the process used of memory and the processor.
 */
fun main(): Unit = runBlocking {
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-film-probe").apply { deleteRecursively(); mkdirs() }
    val app = services(CoroutineScope(SupervisorJob() + Dispatchers.Default), folder, language = "es", volume = 0f)
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String = "") { println("FILM ${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) "  ($detail)" else ""}"); if (!ok) failed++ }

    // Artists, albums and songs are tried until one of each has a film: many have none.
    var artistFilm: String? = null
    var albumFilm: String? = null
    var songFilm: String? = null
    for (name in listOf("bad bunny", "taylor swift", "billie eilish", "olivia rodrigo", "sabrina carpenter", "karol g", "the weeknd")) {
        if (artistFilm != null && albumFilm != null && songFilm != null) break
        val found = (app.source.search(name) as? Outcome.Ok)?.value?.items.orEmpty()
        val artist = found.filterIsInstance<Artist>().firstOrNull() ?: continue
        val page = (app.source.artist(artist.id) as? Outcome.Ok)?.value ?: continue
        val titles = page.topTracks.map { it.title } + page.sections.flatMap { it.items }.filter { it is Album || it is Track }.map { it.title }
        val art = app.art.find(page.artist.id.value, page.artist.name, titles)
        println("FILM artist ${page.artist.name}: portrait=${art?.picture?.sizes?.isNotEmpty() == true}, logo=${art?.logo != null}, film=${art?.film != null}")
        if (artistFilm == null) artistFilm = art?.film
        for (album in page.sections.flatMap { it.items }.filterIsInstance<Album>().take(3)) {
            if (albumFilm != null) break
            albumFilm = app.art.findAlbum(album.id.value, album.title, page.artist.name, page.artist.id.value)?.film
            println("FILM   album ${album.title}: film=${albumFilm != null}")
        }
        for (song in page.topTracks.take(3)) {
            if (songFilm != null) break
            songFilm = app.art.findSongFilm(song.id.value, song.title, page.artist.name, song.album?.title)
            println("FILM   song ${song.title}: film=${songFilm != null}")
        }
    }
    check("films found for an artist, an album and a song", artistFilm != null && albumFilm != null && songFilm != null, "artist=${artistFilm != null} album=${albumFilm != null} song=${songFilm != null}")

    val runtime = Runtime.getRuntime()
    val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
    for ((what, url) in listOfNotNull(artistFilm?.let { "artist" to it }, albumFilm?.let { "album" to it }, songFilm?.let { "song" to it })) {
        val player = FilmPlayer(url, 1280, OkHttpClient())
        var frames = 0
        var last: Any? = null
        val cpuBefore = os.processCpuTime
        val started = System.nanoTime()
        repeat(160) {
            delay(50)
            val now = player.frame.value
            if (now != null && now !== last) { frames++; last = now }
        }
        val seconds = (System.nanoTime() - started) / 1e9
        val cpu = (os.processCpuTime - cpuBefore) / 1e9 / seconds / Runtime.getRuntime().availableProcessors() * 100
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576
        player.release()
        // The last picture, kept to be looked at: what the film really shows.
        (last as? org.jetbrains.skia.Image)?.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes?.let { java.io.File(System.getProperty("java.io.tmpdir"), "shiny-film-$what.png").writeBytes(it) }
        check("the $what film plays", !player.failed && frames > 0, "copy ${player.chosen}, %.1f pictures a second seen, processor %.0f%% of the machine, heap %d MB".format(frames / seconds, cpu, usedMb))
    }
    folder.deleteRecursively()
    println(if (failed == 0) "FILM ALL PASSED" else "FILM $failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
