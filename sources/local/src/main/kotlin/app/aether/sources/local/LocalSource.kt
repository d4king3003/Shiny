package app.aether.sources.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.Artwork
import app.aether.core.model.Capability
import app.aether.core.model.CopySource
import app.aether.core.model.FileFormat
import app.aether.core.model.FolderSelection
import app.aether.core.model.MediaId
import app.aether.core.model.MusicFolder
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.PhoneLibrary
import app.aether.core.model.PhoneSong
import app.aether.core.model.SearchFilter
import app.aether.core.model.SearchResults
import app.aether.core.model.SourceError
import app.aether.core.model.Stream
import app.aether.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.aether.core.lyrics.matching.MatchSide
import app.aether.core.lyrics.matching.TrackMatcher

/**
 * The music on the phone itself (PODIUM's offline library, read from Android's media store): every
 * song the store lists as music in the folders the listener chose, played straight from its file at
 * whatever quality the file is. Nothing leaves the phone. Needs the listener's permission to read
 * their audio; without it, it simply has nothing. Once asked, it watches the store, so a song added
 * to or taken off the phone shows up by itself.
 *
 * It is also the first place a lossless copy of a YouTube Music song is looked for ([CopySource]): a
 * FLAC, WAV or ALAC file in the chosen folders that [TrackMatcher] finds to be the very recording plays
 * in the song's place, from the phone, costing no data.
 */
class LocalSource(
    context: Context,
    /** Files that belong elsewhere in AETHER (kept songs, under Kept), by their media store address: not listed here. */
    private val hidden: (String) -> Boolean = { false },
) : MusicSource, PhoneLibrary, CopySource {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = this.context.getSharedPreferences("local_source", Context.MODE_PRIVATE)

    override val id = "local"
    override val name = "En este teléfono"
    override val capabilities = setOf(Capability.SEARCH, Capability.STREAM)
    override val priority = CopySource.PRIORITY_PHONE
    override val onPhone = true

    override val permission: String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val _folders = MutableStateFlow<List<MusicFolder>?>(null)
    private val _songs = MutableStateFlow<List<PhoneSong>?>(null)
    private val _selection = MutableStateFlow(loadSelection())
    override val folders: StateFlow<List<MusicFolder>?> = _folders.asStateFlow()
    override val songs: StateFlow<List<PhoneSong>?> = _songs.asStateFlow()
    override val selection: StateFlow<FolderSelection> = _selection.asStateFlow()

    /** Every song found, chosen or not: changing the choice doesn't need the phone read again. */
    @Volatile private var everything: List<PhoneSong> = emptyList()

    /** Each song's file type as the store gives it (`audio/flac`), by the song's id. */
    @Volatile private var mimes: Map<String, String> = emptyMap()
    private var scanning: Job? = null
    private var watching = false
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scan(afterMs = 1_000)
    }

    override fun hasPermission(): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The songs as last read, kept on the phone, so they show the moment the app opens; the phone is read again after. */
    private val saved = java.io.File(this.context.filesDir, "phone_songs.tsv")

    init {
        scope.launch { if (_songs.value == null && hasPermission()) loadSaved() }
    }

    private fun loadSaved() {
        val lines = runCatching { saved.readLines() }.getOrNull() ?: return
        val songs = ArrayList<PhoneSong>(lines.size)
        val types = HashMap<String, String>()
        for (line in lines) {
            val f = line.split('\t')
            if (f.size < 12) continue
            val key = f[0].toLongOrNull() ?: continue
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, key)
            val track = Track(
                id = MediaId("$id:$key"),
                title = f[1],
                artists = listOfNotNull(f[2].ifBlank { null }?.let { ArtistRef(it) }),
                album = f[3].ifBlank { null }?.let { AlbumRef(it) },
                durationMs = f[5].toLongOrNull()?.takeIf { it > 0 },
                artwork = Artwork.single(uri.toString()),
                trackNumber = f[6].toIntOrNull()?.let { it % 1000 }?.takeIf { it > 0 },
                year = f[7].toIntOrNull()?.takeIf { it > 0 },
            )
            f[10].ifBlank { null }?.let { types[track.id.value] = it }
            songs += PhoneSong(track, f[9], f[4].ifBlank { null }, f[11].ifBlank { null }, (f[6].toIntOrNull() ?: 0) / 1000, f[8].toLongOrNull() ?: 0)
        }
        // A reading of the phone that came in first wins.
        if (songs.isEmpty() || !_songs.compareAndSet(null, songs.filter { _selection.value.includes(it.folder) })) return
        everything = songs
        mimes = types
        if (_folders.value == null) _folders.value = songs.groupingBy { it.folder }.eachCount().map { (path, count) -> MusicFolder(path, count) }.sortedBy { it.path.lowercase() }
    }

    private fun save(songs: List<PhoneSong>, types: Map<String, String>) {
        fun clean(s: String?) = s.orEmpty().replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
        runCatching {
            val tmp = java.io.File(saved.path + ".tmp")
            tmp.bufferedWriter().use { w ->
                for (s in songs) {
                    val t = s.track
                    w.append(t.id.value.substringAfter(':')).append('\t')
                        .append(clean(t.title)).append('\t')
                        .append(clean(t.artists.firstOrNull()?.name)).append('\t')
                        .append(clean(t.album?.title)).append('\t')
                        .append(clean(s.albumKey)).append('\t')
                        .append((t.durationMs ?: 0).toString()).append('\t')
                        .append((s.disc * 1000 + (t.trackNumber ?: 0)).toString()).append('\t')
                        .append((t.year ?: 0).toString()).append('\t')
                        .append(s.addedAt.toString()).append('\t')
                        .append(clean(s.folder)).append('\t')
                        .append(clean(types[t.id.value])).append('\t')
                        .append(clean(s.albumArtist)).append('\n')
                }
            }
            tmp.renameTo(saved)
        }
    }

    override fun refresh() {
        if (!watching) {
            watching = true
            context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        }
        scan()
    }

    override fun select(selection: FolderSelection) {
        if (selection == _selection.value) return
        _selection.value = selection
        prefs.edit().putStringSet(INCLUDED, selection.included).putStringSet(EXCLUDED, selection.excluded).apply()
        _songs.value = everything.filter { selection.includes(it.folder) }
    }

    private fun loadSelection(): FolderSelection {
        if (!prefs.contains(INCLUDED) && !prefs.contains(EXCLUDED)) return FolderSelection.Default
        return FolderSelection(prefs.getStringSet(INCLUDED, emptySet()).orEmpty().toSet(), prefs.getStringSet(EXCLUDED, emptySet()).orEmpty().toSet())
    }

    private fun scan(afterMs: Long = 0) {
        scanning?.cancel()
        scanning = scope.launch {
            if (afterMs > 0) delay(afterMs)
            publish()
        }
    }

    private fun publish() {
        if (!hasPermission()) {
            everything = emptyList()
            _folders.value = null
            _songs.value = emptyList()
            saved.delete()
            return
        }
        val (found, types) = read()
        save(found, types)
        everything = found
        mimes = types
        _folders.value = found.groupingBy { it.folder }.eachCount().map { (path, count) -> MusicFolder(path, count) }.sortedBy { it.path.lowercase() }
        val selection = _selection.value
        _songs.value = found.filter { selection.includes(it.folder) }
    }

    private fun read(): Pair<List<PhoneSong>, Map<String, String>> {
        // The album's artist is a column of its own from Android 11; before, the song's artist stands in.
        val albumArtist = Build.VERSION.SDK_INT >= 30
        val columns = listOfNotNull(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.MIME_TYPE,
            if (albumArtist) MediaStore.Audio.Media.ALBUM_ARTIST else null,
        ).toTypedArray()
        val songs = ArrayList<PhoneSong>()
        val types = HashMap<String, String>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                columns,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iDuration = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iTrack = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                val iYear = c.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
                val iPath = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val iMime = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val iAlbumArtist = if (albumArtist) c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST) else -1
                while (c.moveToNext()) {
                    val key = c.getLong(iId)
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, key)
                    if (runCatching { hidden(uri.toString()) }.getOrDefault(false)) continue
                    val artist = c.getString(iArtist)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING }
                    val track = Track(
                        id = MediaId("$id:$key"),
                        title = c.getString(iTitle) ?: "",
                        artists = listOfNotNull(artist?.let { ArtistRef(it) }),
                        album = c.getString(iAlbum)?.takeIf { it.isNotBlank() }?.let { AlbumRef(it) },
                        durationMs = c.getLong(iDuration).takeIf { it > 0 },
                        // The store's own thumbnail of the file's embedded picture.
                        artwork = Artwork.single(uri.toString()),
                        trackNumber = (c.getInt(iTrack) % 1000).takeIf { it > 0 },
                        year = c.getInt(iYear).takeIf { it > 0 },
                    )
                    if (iMime >= 0) c.getString(iMime)?.lowercase()?.let { types[track.id.value] = it }
                    songs += PhoneSong(
                        track = track,
                        folder = FolderSelection.normalize(c.getString(iPath).orEmpty()),
                        albumKey = c.getLong(iAlbumId).takeIf { it != 0L }?.toString(),
                        albumArtist = if (iAlbumArtist >= 0) c.getString(iAlbumArtist)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING } else null,
                        // The store writes a song's place as its disc's thousands and its own number.
                        disc = c.getInt(iTrack) / 1000,
                        addedAt = c.getLong(iAdded),
                    )
                }
            }
        }
        return songs to types
    }

    override suspend fun search(query: String, filter: SearchFilter?): Outcome<SearchResults> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return Outcome.Ok(SearchResults(emptyList(), emptyList(), null))
        if (_songs.value == null) withContext(Dispatchers.IO) { publish() }
        val found = _songs.value.orEmpty().map { it.track }.filter { t -> t.title.lowercase().contains(q) || t.artistLine.lowercase().contains(q) || t.album?.title?.lowercase()?.contains(q) == true }
        return Outcome.Ok(SearchResults(found, emptyList(), null))
    }

    /** Where a song of this source is: its file in the media store, its folder and its name. */
    data class PhoneFile(val uri: android.net.Uri, val folder: String, val name: String)

    /** The file behind [id], when it's this source's and the store still has it. */
    suspend fun file(id: MediaId): PhoneFile? = withContext(Dispatchers.IO) {
        if (id.source != this@LocalSource.id) return@withContext null
        val key = id.key.toLongOrNull() ?: return@withContext null
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, key)
        runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null else PhoneFile(uri, c.getString(0).orEmpty(), c.getString(1).orEmpty())
            }
        }.getOrNull()
    }

    override suspend fun stream(id: MediaId, efficient: Boolean): Outcome<Stream> {
        val key = id.value.substringAfter(':').toLongOrNull() ?: return Outcome.Err(SourceError.NotFound("song"))
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, key)
        return Outcome.Ok(Stream(url = uri.toString(), cacheKey = id.value))
    }

    /**
     * A lossless file on the phone that is [track]'s very recording, to play in its place: FLAC, WAV or
     * ALAC (an `.m4a` is looked inside, as AAC shares its box), in the folders the listener chose.
     * A lossy file is no better than the song's own stream and is never taken.
     */
    override suspend fun exactCopy(track: Track): Stream? = withContext(Dispatchers.IO) {
        if (track.id.source == id || !hasPermission()) return@withContext null
        if (_songs.value == null) publish()
        val want = MatchSide(
            title = track.title,
            artists = track.artists.map { it.name },
            artistLine = track.artistLine,
            album = track.album?.title,
            durationMs = track.durationMs,
            explicit = track.explicit,
        )
        val types = mimes
        val lossy = _songs.value.orEmpty().asSequence().filter { types[it.track.id.value]?.let(::mayBeLossless) == true }
        // The album's artist counts too: a file may credit only its guest ("JHAYCO") and the album to the star ("Bad Bunny").
        fun side(s: PhoneSong): MatchSide {
            val t = s.track
            val names = t.artists.map { it.name } + listOfNotNull(s.albumArtist?.takeIf { it.isNotBlank() })
            return MatchSide(t.title, names.distinct(), t.artistLine, t.album?.title, t.durationMs)
        }
        val found = if (track.durationMs != null) {
            lossy
                // Length first: it rules out nearly every file before any title is read.
                .filter { song ->
                    val b = song.track.durationMs
                    b != null && kotlin.math.abs(track.durationMs!! - b) <= TrackMatcher.DURATION_TOLERANCE_MS
                }
                // A file says nothing of explicit or clean: that side is left unsaid.
                .filter { TrackMatcher.matches(want, side(it)) }
                .toList()
        } else {
            // Some of YouTube Music's rows (an artist's top songs, a search card) give no length. Then the
            // same title, version and artists, and either the same album or the only such file on the phone.
            val named = lossy.filter { TrackMatcher.matches(want.copy(durationMs = it.track.durationMs), side(it)) }.toList()
            named.filter { TrackMatcher.sameAlbum(want, side(it)) }.ifEmpty { named.takeIf { it.size == 1 }.orEmpty() }
        }
        found
            .sortedWith(compareBy<PhoneSong> { if (TrackMatcher.sameAlbum(want, MatchSide(it.track.title, emptyList(), album = it.track.album?.title))) 0 else 1 })
            .firstOrNull { lossless(it.track.id, types[it.track.id.value].orEmpty()) }
            ?.let { song ->
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.track.id.key.toLong())
                // Keyed by the file's own id, never the song's: its bytes are not the stream's.
                Stream(url = uri.toString(), mimeType = types[song.track.id.value], cacheKey = song.track.id.value, servedBy = name)
            }
    }

    /** Each file's format once read, by its song's id: a header is read once per run. */
    private val formats = java.util.concurrent.ConcurrentHashMap<String, FileFormat>()

    override suspend fun fileFormat(track: Track): FileFormat? = withContext(Dispatchers.IO) {
        if (track.id.source != id) return@withContext null
        formats[track.id.value]?.let { return@withContext it }
        val key = track.id.key.toLongOrNull() ?: return@withContext null
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, key)
        val extractor = android.media.MediaExtractor()
        val read = try {
            extractor.setDataSource(context, uri, null)
            val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            format?.let { formatOf(it, uri) }
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
        read?.also { formats[track.id.value] = it }
    }

    private fun formatOf(format: android.media.MediaFormat, uri: android.net.Uri): FileFormat {
        val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
        fun int(key: String) = if (format.containsKey(key)) runCatching { format.getInteger(key) }.getOrNull()?.takeIf { it > 0 } else null
        val lossless = mime in setOf("audio/flac", "audio/alac", "audio/raw", "audio/wav", "audio/x-wav")
        val pcm = when (int(android.media.MediaFormat.KEY_PCM_ENCODING)) {
            android.media.AudioFormat.ENCODING_PCM_8BIT -> 8
            android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            android.media.AudioFormat.ENCODING_PCM_32BIT, android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
            else -> null
        }
        // The extractor's own word for the depth; else the media store's, which read the file too (Android 14 and up).
        val depth = if (!lossless) null else int("bits-per-sample") ?: pcm ?: storedDepth(uri)
        return FileFormat(
            codec = when (mime) {
                "audio/flac" -> "FLAC"
                "audio/alac" -> "ALAC"
                "audio/raw", "audio/wav", "audio/x-wav" -> "WAV"
                "audio/eac3-joc" -> "EAC3-JOC"
                "audio/ac4" -> "AC4"
                "audio/eac3" -> "EAC3"
                "audio/mp4a-latm" -> "AAC"
                "audio/opus" -> "OPUS"
                "audio/mpeg" -> "MP3"
                else -> mime.substringAfter('/').uppercase()
            },
            sampleRateHz = int(android.media.MediaFormat.KEY_SAMPLE_RATE),
            bitDepth = depth,
            channels = int(android.media.MediaFormat.KEY_CHANNEL_COUNT),
            lossless = lossless,
            atmos = mime == "audio/eac3-joc" || mime == "audio/ac4",
        )
    }

    private fun storedDepth(uri: android.net.Uri): Int? {
        if (Build.VERSION.SDK_INT < 34) return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.Audio.AudioColumns.BITS_PER_SAMPLE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getInt(0).takeIf { it > 0 } else null
            }
        }.getOrNull()
    }

    private fun mayBeLossless(mime: String): Boolean = mime in LosslessTypes || mime in Mp4Types

    /** FLAC and WAV are lossless by their type; an MP4 file is lossless only if its audio is ALAC. */
    private fun lossless(id: MediaId, mime: String): Boolean {
        if (mime in LosslessTypes) return true
        if (mime !in Mp4Types) return false
        val key = id.key.toLongOrNull() ?: return false
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, key)
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME) == "audio/alac" }
        } catch (_: Exception) {
            false
        } finally {
            extractor.release()
        }
    }

    private companion object {
        val LosslessTypes = setOf("audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave")
        val Mp4Types = setOf("audio/mp4", "audio/x-m4a", "audio/m4a", "audio/alac")
        const val INCLUDED = "folders_included"
        const val EXCLUDED = "folders_excluded"
    }
}
