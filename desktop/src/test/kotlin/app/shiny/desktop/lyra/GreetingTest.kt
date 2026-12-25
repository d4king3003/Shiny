package app.shiny.desktop.lyra

import org.junit.Test
import kotlin.test.assertEquals

/** A greeting said again within the hours is taken out, and only the greeting. */
class GreetingTest {
    private fun strip(s: String) = s.replace(Greeting, "").replaceFirstChar { it.uppercase() }

    @Test fun greetingAndPetNameGoTheRestStays() =
        assertEquals("Qué chimba verte por acá; arrancamos con todo.", strip("Buenas noches, mor, qué chimba verte por acá; arrancamos con todo."))

    @Test fun greetingAsItsOwnSentence() =
        assertEquals("¿Qué más pues?", strip("Buenos días, papacito. ¿Qué más pues?"))

    @Test fun noGreetingNothingChanges() =
        assertEquals("Mirá, mor, te pongo esta.", strip("Mirá, mor, te pongo esta."))
}
