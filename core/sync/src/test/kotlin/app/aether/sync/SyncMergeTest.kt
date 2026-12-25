package app.aether.sync

import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncMergeTest {
    private fun t(id: String) = Track(MediaId(id), id, listOf(ArtistRef("A")))
    private fun p(id: Long, title: String, vararg songs: String) = SyncPlaylist(id, title, null, songs.map(::t), emptyMap(), true)

    @Test fun listTakesEachSidesChanges() {
        assertEquals(listOf("a", "b", "c"), SyncMerge.list(listOf("a", "b"), listOf("a", "b"), listOf("a", "b", "c")))
        assertEquals(listOf("b", "d", "c"), SyncMerge.list(listOf("a", "b"), listOf("b", "d"), listOf("a", "b", "c")))
    }

    @Test fun firstSyncSendsThePhonesAcrossAndMatchesByName() {
        val plan = SyncMerge.plan(
            phone = listOf(p(1, "Inglés mix", "x", "y"), p(2, "Solo en el teléfono", "z")),
            pc = listOf(p(10, "inglés mix", "y", "w"), p(11, "Solo en el PC", "q")),
            links = emptyList(), phoneLiked = listOf(t("x")), pcLiked = listOf(t("q")), likedBase = emptySet(),
        )
        // The phone-only one made on the computer, and the computer-only one made on the phone.
        assertTrue(plan.pcWrites.any { it.id == null && it.playlist.title == "Solo en el teléfono" })
        assertTrue(plan.phoneWrites.any { it.id == null && it.playlist.title == "Solo en el PC" })
        // The same one on both: its songs put together on both sides.
        val merged = plan.pcWrites.first { it.id == 10L }.playlist
        assertEquals(listOf("x", "y", "w"), merged.tracks.map { it.id.value })
        assertEquals(listOf("x", "y", "w"), plan.phoneWrites.first { it.id == 1L }.playlist.tracks.map { it.id.value })
        assertEquals(setOf("x", "q"), plan.liked.map { it.id.value }.toSet())
        assertEquals(3, plan.links.size)
    }

    @Test fun deletedOnOneSideGoesOnTheOther() {
        val base = p(1, "Vieja", "a").snap()
        val plan = SyncMerge.plan(emptyList(), listOf(p(10, "Vieja", "a")), listOf(SyncLink(1, 10, base)), emptyList(), emptyList(), emptySet())
        assertEquals(listOf(10L), plan.pcDeletes)
        assertTrue(plan.links.isEmpty())
    }

    @Test fun unchangedWritesNothing() {
        val base = p(1, "Igual", "a", "b").snap()
        val plan = SyncMerge.plan(listOf(p(1, "Igual", "a", "b")), listOf(p(10, "Igual", "a", "b")), listOf(SyncLink(1, 10, base)), emptyList(), emptyList(), emptySet())
        assertTrue(plan.phoneWrites.isEmpty() && plan.pcWrites.isEmpty())
    }

    @Test fun theCodeReadsBack() {
        val code = LinkCode(listOf("192.168.1.5", "10.0.0.2"), LinkCode.Port, LinkCode.newKey())
        val back = LinkCode.parse(code.text())!!
        assertEquals(code.hosts, back.hosts); assertTrue(code.key.contentEquals(back.key))
    }
}

class SyncChannelTest {
    @Test fun aRequestSealedWithTheKeyIsAnsweredAndAnotherKeyIsNot() {
        val key = LinkCode.newKey()
        val server = java.net.ServerSocket(0)
        Thread { SyncChannel.serve(server, { key }) { r -> kotlinx.serialization.json.buildJsonObject { put("echo", r["op"]!!) } } }.apply { isDaemon = true }.start()
        val answer = SyncChannel.call("127.0.0.1", server.localPort, key, kotlinx.serialization.json.buildJsonObject { put("op", kotlinx.serialization.json.JsonPrimitive("hola")) })
        assertEquals("hola", (answer["echo"] as kotlinx.serialization.json.JsonPrimitive).content)
        val wrong = runCatching { SyncChannel.call("127.0.0.1", server.localPort, LinkCode.newKey(), kotlinx.serialization.json.buildJsonObject { put("op", kotlinx.serialization.json.JsonPrimitive("x")) }, readMs = 2_000) }
        assertTrue(wrong.isFailure)
        server.close()
    }
}
