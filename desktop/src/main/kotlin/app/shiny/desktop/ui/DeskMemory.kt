package app.shiny.desktop.ui

/*
 * Desktop mode's choices, kept from one opening of Shiny to the next.
 */

private val kept by lazy { java.util.prefs.Preferences.userRoot().node("shiny/desk") }

/** All the choices as one line, in the order [recallDesk] reads them. */
fun Nav.deskChoices(): String = listOf(deskLight, deskVideo, deskLyrics, deskWords.name, deskCovers, deskStyle, deskGlow.name, deskGlowPlace.name, deskScreen, deskSpotify, deskClearBar).joinToString("|")

fun Nav.keepDesk(choices: String) = kept.put("choices", choices)

/** Puts back what was chosen last time; anything unreadable stays as it was. */
fun Nav.recallDesk() {
    val c = kept.get("choices", null)?.split('|') ?: return
    fun at(i: Int) = c.getOrNull(i)
    at(0)?.toBooleanStrictOrNull()?.let { deskLight = it }
    at(1)?.toBooleanStrictOrNull()?.let { deskVideo = it }
    at(2)?.toBooleanStrictOrNull()?.let { deskLyrics = it }
    DeskWords.entries.firstOrNull { it.name == at(3) }?.let { deskWords = it }
    at(4)?.toIntOrNull()?.let { deskCovers = it.coerceIn(0, 2) }
    at(5)?.toIntOrNull()?.let { deskStyle = it }
    DeskGlow.entries.firstOrNull { it.name == at(6) }?.let { deskGlow = it }
    DeskGlowPlace.entries.firstOrNull { it.name == at(7) }?.let { deskGlowPlace = it }
    at(8)?.toIntOrNull()?.let { deskScreen = it }
    at(9)?.toBooleanStrictOrNull()?.let { deskSpotify = it }
    at(10)?.toBooleanStrictOrNull()?.let { deskClearBar = it }
}
