package app.aether.update

import org.junit.Test
import kotlin.test.assertEquals

class ReleaseNotesTest {
    @Test
    fun parts_under_the_phone_heading_are_the_phones() {
        val notes = """
            ## Teléfono (Android)

            ### Lossless y Hi-Res
            - **Logo propio.** Las ondas de Shiny.
            - **Tus álbumes.** En Tus listas.

            ### Más
            - **Dolby Atmos.** Con su nombre.

            ## PC (Windows)

            ### Lossless y Hi-Res
            - **El mismo logo.** En la barra.

            ### Modo escritorio
            - **Se actualiza solo.** Al momento.
        """.trimIndent()
        assertEquals(listOf("Logo propio", "Tus álbumes", "Dolby Atmos"), ReleaseNotes.short(notes))
    }

    @Test
    fun notes_without_parts_still_leave_the_pc_out() {
        val notes = "## Teléfono\n- **Uno.** a\n\n## PC\n- **Dos.** b"
        assertEquals(listOf("Uno"), ReleaseNotes.short(notes))
    }
}
