package app.shiny.desktop.discord

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscordPresenceTest {
    private val song = Listening("a", "Blinding Lights", "The Weeknd", "After Hours", "https://x.test/c.jpg", 1_000L, 201_000L)

    @Test fun listeningWithItsTimesAndCover() {
        val activity = presenceCall(song, 42).getValue("args").jsonObject.getValue("activity").jsonObject
        assertEquals("2", activity.getValue("type").jsonPrimitive.content)
        assertEquals("Blinding Lights", activity.getValue("details").jsonPrimitive.content)
        assertEquals("The Weeknd", activity.getValue("state").jsonPrimitive.content)
        assertEquals("201000", activity.getValue("timestamps").jsonObject.getValue("end").jsonPrimitive.content)
        assertEquals("https://x.test/c.jpg", activity.getValue("assets").jsonObject.getValue("large_image").jsonPrimitive.content)
    }

    @Test fun withoutTheCoverWhenRefused() {
        val activity = presenceCall(song, 42, withArt = false).getValue("args").jsonObject.getValue("activity").jsonObject
        assertNull(activity["assets"])
    }

    @Test fun clearedWithNothing() {
        assertNull(presenceCall(null, 42).getValue("args").jsonObject["activity"])
    }

    @Test fun shortTextsAreLengthened() {
        val activity = presenceCall(song.copy(title = "7", artist = "X"), 1).getValue("args").jsonObject.getValue("activity").jsonObject
        assertTrue(activity.getValue("details").jsonPrimitive.content.length >= 2)
        assertTrue(activity.getValue("state").jsonPrimitive.content.length >= 2)
    }

}
