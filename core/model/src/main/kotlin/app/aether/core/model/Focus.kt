package app.aether.core.model

/** What a short interruption (a notification, a map's voice) does to the music. */
enum class ShortInterruption { Lower, Pause, Ignore }

/** How Shiny shares the sound with calls and other apps (Ajustes → Sonido). */
data class FocusRules(
    val short: ShortInterruption = ShortInterruption.Lower,
    /** After a call or a short interruption that paused it, the music comes back by itself. */
    val resume: Boolean = true,
    /** Another app that starts its own music pauses Shiny's. Off: both keep sounding. */
    val pauseOnTakeover: Boolean = true,
)
