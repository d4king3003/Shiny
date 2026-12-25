package app.shiny.desktop.audio

import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.sources.youtube.YouTubeSource
import app.aether.sources.youtube.YouTubeStreamResolver
import app.aether.ytmusic.YouTubeMusic
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import kotlin.system.exitProcess

/**
 * Proves the sound path end to end: finds a song, resolves its stream as the app will, and plays a
 * few seconds of it through the engine (silently unless `play=true`), saying how far it got.
 */
fun main(args: Array<String>): Unit = runBlocking {
    val options = args.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val source = YouTubeSource(YouTubeMusic(language = { "es" }, region = { "US" }), YouTubeStreamResolver(OkHttpClient(), region = { "US" }))
    val query = options["query"]?.ifBlank { null } ?: "creep radiohead"
    if (options["play"] == "list") {
        (source.search(query) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.forEach { println("PROBE ${it.kind} | ${it.title} | artists=${it.artists} | album=${it.album} | subtitle=${it.subtitle}") }
        exitProcess(0)
    }
    if (options["play"] == "dj") {
        val failed = djChecks(source, options["query"]?.ifBlank { null } ?: "bad bunny")
        println(if (failed == 0) "DJ ALL PASSED" else "DJ $failed FAILED")
        exitProcess(if (failed == 0) 0 else 1)
    }
    if (options["play"] == "mix") {
        val failed = mixChecks(source)
        println(if (failed == 0) "MIX ALL PASSED" else "MIX $failed FAILED")
        exitProcess(if (failed == 0) 0 else 1)
    }
    val track = (source.search(query) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull() ?: run { println("PROBE no song for \"$query\""); exitProcess(1) }
    val started = System.currentTimeMillis()
    val stream = (source.stream(track.id) as? Outcome.Ok)?.value ?: run { println("PROBE no stream for ${track.title}"); exitProcess(1) }
    println("PROBE ${track.title} / ${track.artistLine}: ${stream.mimeType} ${stream.codec} ${stream.bitrateKbps} kbps, resolved in ${System.currentTimeMillis() - started} ms")

    val engine = AudioEngine()
    engine.volume = if (options["play"] == "true") 1f else 0f
    engine.load(stream)
    val seconds = options["seconds"]?.toIntOrNull() ?: 6
    repeat(seconds * 2) {
        delay(500)
        if (it == seconds) engine.seekTo(60_000)
        println("PROBE ${engine.sound.value}")
    }
    val end = engine.sound.value
    engine.stop()
    val ok = end.error == null && end.durationMs > 0 && end.positionMs > 60_000
    println(if (ok) "PROBE OK" else "PROBE FAILED")
    exitProcess(if (ok) 0 else 1)
}
