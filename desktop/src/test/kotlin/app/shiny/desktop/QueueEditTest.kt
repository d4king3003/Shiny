package app.shiny.desktop

import app.aether.core.model.MediaId
import app.aether.core.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals

class QueueEditTest {
    private fun queue(index: Int) = Playback(listOf("a", "b", "c", "d").map { Track(MediaId("t:$it"), it, emptyList()) }, index)
    private fun Playback.said() = queue.joinToString("") { it.title } + " " + current?.title

    @Test
    fun takingOutKeepsTheSongThatsOn() {
        assertEquals("bcd b", queue(1).without(0).said())
        assertEquals("abd b", queue(1).without(2).said())
        assertEquals("abcd b", queue(1).without(1).said())
    }

    @Test
    fun movingKeepsTheSongThatsOn() {
        assertEquals("abdc b", queue(1).moved(3, 2).said())
        assertEquals("bcad b", queue(1).moved(0, 2).said())
        assertEquals("dabc b", queue(1).moved(3, 0).said())
        assertEquals("abcd b", queue(1).moved(1, 3).said())
    }
}
