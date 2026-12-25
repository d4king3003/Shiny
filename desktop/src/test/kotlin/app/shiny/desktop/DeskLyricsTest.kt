package app.shiny.desktop

import app.aether.core.lyrics.LrcParser
import app.shiny.desktop.ui.LyricsChoices
import app.shiny.desktop.ui.instrumental
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DeskLyricsTest {
    private val lines = LrcParser.synced("[00:20.00] first line\n[00:23.00] second line\n[00:26.00]\n[00:50.00] after the solo")!!.lines

    @Test fun openingIsCounted() = assertEquals(0L..20_000L, instrumental(lines, -1))

    @Test fun wordsThatGoOnAreNot() = assertNull(instrumental(lines, 0))

    @Test fun aSoloIsCountedUpToTheNextWords() = assertEquals(50_000L, instrumental(lines, 1)?.last)

    @Test fun nothingAfterTheLastLine() = assertNull(instrumental(lines, lines.lastIndex))

    @Test fun aChoiceIsKeptAndForgotten() {
        val folder = Files.createTempDirectory("lyrics").toFile()
        LyricsChoices(folder).write("youtube:abc", "[00:01.00] hola")
        assertEquals("[00:01.00] hola", LyricsChoices(folder).read("youtube:abc"))
        LyricsChoices(folder).write("youtube:abc", null)
        assertNull(LyricsChoices(folder).read("youtube:abc"))
        folder.deleteRecursively()
    }
}
