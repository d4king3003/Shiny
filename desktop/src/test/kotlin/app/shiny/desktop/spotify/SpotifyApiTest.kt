package app.shiny.desktop.spotify

import kotlin.test.Test
import kotlin.test.assertEquals

class SpotifyApiTest {
    /** The example from RFC 7636, appendix B. */
    @Test
    fun challengeIsTheStandardOne() =
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", SpotifyApi.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
}
