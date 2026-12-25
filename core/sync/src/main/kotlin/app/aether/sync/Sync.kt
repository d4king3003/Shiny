package app.aether.sync

import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.Artwork
import app.aether.core.model.ArtworkSize
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * The listener's playlists and liked songs, the same on the phone and the computer. The phone asks the computer for
 * what it has, works out with what both had at the last sync what changed on each side since, and sends the computer
 * what it should now have. A playlist changed on one side only takes that side's; changed on both, its songs are put
 * together (what either added stays, what either took away goes). New playlists go across; one deleted goes on the
 * other side too, unless that side changed it meanwhile. The two match on the first sync by their names.
 */

/** A playlist as both sides know it: its name, note, songs in order, transitions (as written, by "fromId>toId") and Mixear. */
data class SyncPlaylist(
    val id: Long,
    val title: String,
    val note: String?,
    val tracks: List<Track>,
    val transitions: Map<String, JsonObject>,
    val mixing: Boolean,
) {
    /** What's compared from one sync to the next. */
    fun snap() = Snap(title, note, tracks.map { it.id.value }, transitions.mapValues { it.value.toString() }, mixing)
}

/** A playlist as it was at the last sync, to tell what changed since. */
data class Snap(val title: String, val note: String?, val trackIds: List<String>, val transitions: Map<String, String>, val mixing: Boolean)

/** A phone playlist and the computer's that are the same one, and how it was when they last agreed. */
data class SyncLink(val phoneId: Long, val pcId: Long, val base: Snap)

/** What each side should do, and how things stand afterwards. */
data class SyncPlan(
    /** Playlists to write on the phone: an existing phone id, or null to make it (then [linkKey] links it). */
    val phoneWrites: List<Write>,
    val phoneDeletes: List<Long>,
    val pcWrites: List<Write>,
    val pcDeletes: List<Long>,
    val liked: List<Track>,
    /** Links as they'll be once both sides have written (the new ids filled in by [Write.key]). */
    val links: List<PendingLink>,
)

/** A playlist to write: [id] on that side (null to make it), its content, and a key to find it again once made. */
data class Write(val id: Long?, val key: String, val playlist: SyncPlaylist)

/** A link once the writes are done: either side's id given, or the key of the write that makes it. */
data class PendingLink(val phoneId: Long?, val phoneKey: String?, val pcId: Long?, val pcKey: String?, val base: Snap)

object SyncMerge {
    /** A list both sides may have changed since [base]: what either added stays, what either took away goes. */
    fun list(base: List<String>, a: List<String>, b: List<String>): List<String> {
        if (a == base) return b
        if (b == base || a == b) return a
        val goneInB = base.toSet() - b.toSet()
        val keep = a.filter { it !in goneInB }
        val have = keep.toSet()
        return keep + b.filter { it !in base.toSet() && it !in have }
    }

    /** One value: whichever side changed it (the phone's, when both did). */
    fun <T> value(base: T, a: T, b: T): T = if (a == base) b else a

    /** Transitions by pair: each one as whichever side changed it. */
    fun map(base: Map<String, String>, a: Map<String, String>, b: Map<String, String>): Map<String, String> =
        (base.keys + a.keys + b.keys).mapNotNull { k -> value(base[k], a[k], b[k])?.let { k to it } }.toMap()

    /** Liked songs: what either liked stays, what either unliked goes; the phone's order first. */
    fun liked(base: Set<String>, a: List<Track>, b: List<Track>): List<Track> {
        val goneA = base - a.map { it.id.value }.toSet()
        val goneB = base - b.map { it.id.value }.toSet()
        val out = LinkedHashMap<String, Track>()
        (a + b).forEach { t -> if (t.id.value !in goneA && t.id.value !in goneB) out.putIfAbsent(t.id.value, t) }
        return out.values.toList()
    }

    private fun same(a: String, b: String) = a.trim().lowercase() == b.trim().lowercase()

    /** The whole sync: the phone's playlists, the computer's, the links from last time; and the liked songs. */
    fun plan(phone: List<SyncPlaylist>, pc: List<SyncPlaylist>, links: List<SyncLink>, phoneLiked: List<Track>, pcLiked: List<Track>, likedBase: Set<String>): SyncPlan {
        val phoneById = phone.associateBy { it.id }
        val pcById = pc.associateBy { it.id }
        val phoneWrites = ArrayList<Write>(); val pcWrites = ArrayList<Write>()
        val phoneDeletes = ArrayList<Long>(); val pcDeletes = ArrayList<Long>()
        val out = ArrayList<PendingLink>()
        val linkedPhone = HashSet<Long>(); val linkedPc = HashSet<Long>()
        var n = 0
        fun key() = "k${n++}"

        // Two that agree, merged; each side written only where it differs.
        fun join(p: SyncPlaylist?, c: SyncPlaylist?, base: Snap) {
            val a = p?.snap(); val b = c?.snap()
            val tracksById = ((p?.tracks.orEmpty()) + (c?.tracks.orEmpty())).associateBy { it.id.value }
            val ids = list(base.trackIds, a?.trackIds ?: base.trackIds, b?.trackIds ?: base.trackIds)
            val trans = map(base.transitions, a?.transitions ?: base.transitions, b?.transitions ?: base.transitions)
            val merged = SyncPlaylist(
                0L,
                value(base.title, a?.title ?: base.title, b?.title ?: base.title),
                value(base.note, a?.note ?: base.note, b?.note ?: base.note),
                ids.mapNotNull { tracksById[it] },
                trans.mapValues { Json.parseToJsonElement(it.value) as JsonObject },
                value(base.mixing, a?.mixing ?: base.mixing, b?.mixing ?: base.mixing),
            )
            val snap = merged.snap()
            val pk = if (p == null || a != snap) key().also { phoneWrites += Write(p?.id, it, merged) } else null
            val ck = if (c == null || b != snap) key().also { pcWrites += Write(c?.id, it, merged) } else null
            // A side that had it keeps its id; a side it's made on is found by its write's key.
            out += PendingLink(p?.id, if (p == null) pk else null, c?.id, if (c == null) ck else null, snap)
        }

        for (l in links) {
            val p = phoneById[l.phoneId]; val c = pcById[l.pcId]
            when {
                p == null && c == null -> {}
                // Gone from one side: gone from the other too, unless it was changed there meanwhile.
                p == null -> { linkedPc += c!!.id; if (c.snap() == l.base) pcDeletes += c.id else join(null, c, l.base) }
                c == null -> { linkedPhone += p.id; if (p.snap() == l.base) phoneDeletes += p.id else join(p, null, l.base) }
                else -> { linkedPhone += p.id; linkedPc += c.id; join(p, c, l.base) }
            }
        }
        // New on either side: matched by name (the first sync), or made on the other.
        val freePc = pc.filter { it.id !in linkedPc }.toMutableList()
        for (p in phone.filter { it.id !in linkedPhone }) {
            val c = freePc.firstOrNull { same(it.title, p.title) }
            if (c != null) { freePc -= c; join(p, c, Snap(p.title, p.note, emptyList(), emptyMap(), p.mixing)) }
            else join(p, null, Snap(p.title, p.note, emptyList(), emptyMap(), p.mixing).let { it.copy(trackIds = p.snap().trackIds, transitions = p.snap().transitions) })
        }
        for (c in freePc) join(null, c, c.snap())
        return SyncPlan(phoneWrites, phoneDeletes, pcWrites, pcDeletes, liked(likedBase, phoneLiked, pcLiked), out)
    }
}

/** Songs and playlists as they cross between the two: the computer's own way of writing them. */
object SyncWire {
    fun track(t: Track): JsonObject = buildJsonObject {
        put("id", t.id.value); put("title", t.title)
        putJsonArray("artists") { t.artists.forEach { a -> add(buildJsonObject { put("name", a.name); a.id?.let { put("id", it.value) } }) } }
        t.album?.let { a -> putJsonObject("album") { put("title", a.title); a.id?.let { put("id", it.value) } } }
        t.durationMs?.let { put("duration", it) }
        putJsonArray("art") { t.artwork.sizes.forEach { s -> add(buildJsonObject { put("url", s.url); put("w", s.width); put("h", s.height) }) } }
        put("kind", t.kind.name); put("explicit", t.explicit)
    }

    private fun JsonElement?.at(k: String) = (this as? JsonObject)?.get(k)
    private fun JsonElement?.text(k: String) = (at(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonElement?.long(k: String) = (at(k) as? JsonPrimitive)?.content?.toLongOrNull()
    private fun JsonElement?.list(k: String) = (at(k) as? JsonArray).orEmpty()

    fun trackOf(e: JsonElement?): Track? {
        val id = e.text("id") ?: return null
        return Track(
            id = MediaId(id),
            title = e.text("title") ?: return null,
            artists = e.list("artists").mapNotNull { a -> a.text("name")?.let { ArtistRef(it, a.text("id")?.let(::MediaId)) } },
            album = e.at("album")?.let { a -> a.text("title")?.let { AlbumRef(it, a.text("id")?.let(::MediaId)) } },
            durationMs = e.long("duration"),
            artwork = Artwork(e.list("art").mapNotNull { s -> s.text("url")?.let { ArtworkSize(it, s.long("w")?.toInt() ?: 0, s.long("h")?.toInt() ?: 0) } }),
            kind = runCatching { MediaKind.valueOf(e.text("kind") ?: "SONG") }.getOrDefault(MediaKind.SONG),
            explicit = (e.at("explicit") as? JsonPrimitive)?.content == "true",
        )
    }

    fun playlist(p: SyncPlaylist): JsonObject = buildJsonObject {
        put("id", p.id); put("title", p.title); p.note?.let { put("note", it) }; put("mixing", p.mixing)
        put("tracks", buildJsonArray { p.tracks.forEach { add(track(it)) } })
        putJsonObject("transitions") { p.transitions.forEach { (k, v) -> put(k, v) } }
    }

    fun playlistOf(e: JsonElement?): SyncPlaylist? {
        val o = e as? JsonObject ?: return null
        return SyncPlaylist(
            o.long("id") ?: 0L, o.text("title") ?: return null, o.text("note"),
            o.list("tracks").mapNotNull(::trackOf),
            (o["transitions"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }.toMap(),
            (o["mixing"] as? JsonPrimitive)?.content != "false",
        )
    }

    fun snap(s: Snap): JsonObject = buildJsonObject {
        put("title", s.title); s.note?.let { put("note", it) }; put("mixing", s.mixing)
        putJsonArray("tracks") { s.trackIds.forEach { add(JsonPrimitive(it)) } }
        putJsonObject("transitions") { s.transitions.forEach { (k, v) -> put(k, v) } }
    }

    fun snapOf(e: JsonElement?): Snap? {
        val o = e as? JsonObject ?: return null
        return Snap(
            o.text("title") ?: return null, o.text("note"),
            o.list("tracks").mapNotNull { (it as? JsonPrimitive)?.content },
            (o["transitions"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap(),
            (o["mixing"] as? JsonPrimitive)?.content != "false",
        )
    }
}
