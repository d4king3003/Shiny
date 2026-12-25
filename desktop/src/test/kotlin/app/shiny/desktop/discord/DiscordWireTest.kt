package app.shiny.desktop.discord

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscordWireTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test fun aFrameIsKindLengthAndBytes() = assertContentEquals(byteArrayOf(1, 0, 0, 0, 2, 0, 0, 0, '{'.code.toByte(), '}'.code.toByte()), discordFrame(1, "{}"))

    @Test fun aMemberIsReadWithNickAndState() {
        val m = discordMember(json("""{"nick":"Dani","user":{"id":"80351110224678912","username":"d","avatar":"abc"},"voice_state":{"self_deaf":true}}"""))!!
        assertEquals("Dani", m.name)
        assertTrue(m.muted && m.deafened)
        assertEquals("https://cdn.discordapp.com/avatars/80351110224678912/abc.png?size=64", m.avatar)
    }

    @Test fun withoutAPictureADefaultOne() = assertTrue(discordMember(json("""{"user":{"id":"80351110224678912","username":"d","avatar":null}}"""))!!.avatar.startsWith("https://cdn.discordapp.com/embed/avatars/"))

    @Test fun withoutAUserNothing() = assertNull(discordMember(json("{}")))
}
