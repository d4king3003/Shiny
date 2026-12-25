package app.aether

import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImportMatchTest {
    private fun track(id: String, title: String, artist: String, seconds: Int? = null, kind: MediaKind = MediaKind.SONG) =
        Track(MediaId.of("yt", id), title, listOf(ArtistRef(artist)), durationMs = seconds?.let { it * 1000L }, kind = kind)

    @Test
    fun `links are read wherever they stand in what was pasted`() {
        assertEquals(ImportLink.Spotify("playlist", "37i9dQZF1DXcBWIGoYBM5M"), ImportMatch.link("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"))
        assertEquals(ImportLink.Spotify("playlist", "37i9dQZF1DXcBWIGoYBM5M"), ImportMatch.link("Mira esta lista https://open.spotify.com/intl-es/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(ImportLink.Spotify("album", "4aawyAB9vmqN3uQ7FjRGTy"), ImportMatch.link("spotify:album:4aawyAB9vmqN3uQ7FjRGTy"))
        assertEquals(ImportLink.SpotifyShort("https://spotify.link/AbCdEf"), ImportMatch.link("https://spotify.link/AbCdEf"))
        assertEquals(ImportLink.YouTube("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"), ImportMatch.link("https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"))
        assertEquals(ImportLink.YouTube("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"), ImportMatch.link("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf&si=x"))
        assertEquals(ImportLink.YouTube("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"), ImportMatch.link("https://music.youtube.com/browse/VLPLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"))
        assertNull(ImportMatch.link("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(ImportMatch.link("hola"))
    }

    @Test
    fun `the same song is found through accents, brackets and editions`() {
        val wanted = WantedSong("Creep - Remastered 2008", "Radiohead", 238_000)
        val right = track("a", "Creep", "Radiohead", 239)
        val cover = track("b", "Creep (Cover)", "Somebody Else", 200)
        val other = track("c", "Karma Police", "Radiohead", 262)
        assertEquals(right, ImportMatch.best(wanted, listOf(other, cover, right)))
        assertEquals("Creep Radiohead", ImportMatch.query(wanted))

        val accents = WantedSong("Corazón Sin Cara", "Prince Royce", 212_000)
        assertEquals("a", ImportMatch.best(accents, listOf(track("a", "Corazon Sin Cara", "Prince Royce", 213)))?.id?.key)

        val feat = WantedSong("EL EFECTO", "Rauw Alejandro, Chencho Corleone", 208_000)
        assertEquals("a", ImportMatch.best(feat, listOf(track("a", "El Efecto (feat. Chencho Corleone)", "Rauw Alejandro", 208)))?.id?.key)
    }

    @Test
    fun `a playlist names an artist only by their whole name`() {
        assertEquals(true, ImportMatch.names("Hades66 mix", "Hades66"))
        assertEquals(true, ImportMatch.names("Lo mejor de Rauw Alejandro", "Rauw Alejandro"))
        assertEquals(true, ImportMatch.names("ROSALÍA para entrenar", "Rosalia"))
        assertEquals(false, ImportMatch.names("Love songs", "Lo"))
        assertEquals(false, ImportMatch.names("Lovely day", "Love"))
        assertEquals(false, ImportMatch.names("Para el gym", "Hades66"))
    }

    @Test
    fun `a name alone is not the song`() {
        val wanted = WantedSong("Home", "Edward Sharpe & The Magnetic Zeros", 303_000)
        assertNull(ImportMatch.best(wanted, listOf(track("a", "Home", "Michael Bublé", 225), track("b", "Something Else", "Edward Sharpe", 303))))
    }

    @Test
    fun `a song is chosen before its video, and nothing unavailable`() {
        val wanted = WantedSong("Yellow", "Coldplay", 266_000)
        val video = track("v", "Yellow", "Coldplay", 272, MediaKind.MUSIC_VIDEO)
        val song = track("s", "Yellow", "Coldplay", 267)
        assertEquals(song, ImportMatch.best(wanted, listOf(video, song)))
        assertNull(ImportMatch.best(wanted, listOf(song.copy(available = false))))
    }
}
