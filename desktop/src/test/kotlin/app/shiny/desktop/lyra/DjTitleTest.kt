package app.shiny.desktop.lyra

import org.junit.Test
import kotlin.test.assertEquals

/** What the DJ says names the song that plays, whatever title Claude wrote before "de <artist>". */
class DjTitleTest {
    private fun fix(text: String, playing: String) =
        DjMode.TitleBeforeArtist.replace(text) { m -> m.groupValues[1] + playing }

    @Test fun aTitleClaudeMadeUpBecomesTheOnePlaying() =
        assertEquals("Arrancamos con POKITO de Daddy Yankee, mantenete ahí.", fix("Arrancamos con Gasolina de Daddy Yankee, mantenete ahí.", "POKITO"))

    @Test fun titlesOfSeveralWordsToo() =
        assertEquals("Ahora te pongo Sobrio de Maluma.", fix("Ahora te pongo Hawái Remix de Maluma.", "Sobrio"))

    @Test fun ordinaryWordsAreLeftAlone() {
        val line = "Pediste urbano y acá te llegó bien duro, parce."
        assertEquals(line, fix(line, "POKITO"))
    }

    @Test fun anArtistWithoutASongIsLeftAlone() {
        val line = "Ahora le toca a Mon Laferte, con esa voz tan bonita."
        assertEquals(line, fix(line, "Tu Falta De Querer"))
    }
}
