package app.shiny.desktop.lyra

import kotlin.system.exitProcess

/** Plays one sentence of Lyra's on the speakers, and says what went wrong if it can't (`./gradlew :desktop:speakerCheck`). */
fun main() {
    val voice = PiperVoice()
    println("SPEAKER voice ready: ${voice.ready} ${voice.whyNot.orEmpty()}")
    val t0 = System.nanoTime()
    val audio = voice.speakToSamples("Hola, soy Lyra. ¿Me escuchas?")
    println("SPEAKER audio: ${audio?.samples?.size ?: "none"} samples at ${audio?.rate} Hz in ${(System.nanoTime() - t0) / 1_000_000} ms")
    if (audio == null) exitProcess(1)
    for (m in javax.sound.sampled.AudioSystem.getMixerInfo()) println("SPEAKER mixer: ${m.name}")
    try {
        Speaker.play(audio)
        println("SPEAKER played without error")
    } catch (e: Throwable) {
        println("SPEAKER FAILED: ${e::class.simpleName}: ${e.message}")
        e.printStackTrace(System.out)
    }
    try {
        val mic = Microphone()
        val ok = mic.start()
        Thread.sleep(300)
        val heard = mic.stop()
        println("SPEAKER microphone opened: $ok, ${heard.size} samples in 0.3 s ${mic.trouble.orEmpty()}")
    } catch (e: Throwable) {
        println("SPEAKER microphone FAILED: ${e::class.simpleName}: ${e.message}")
    }
    voice.close()
    exitProcess(0)
}
