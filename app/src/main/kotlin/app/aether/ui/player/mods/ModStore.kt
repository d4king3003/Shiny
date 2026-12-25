package app.aether.ui.player.mods

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/*
 * Player mods: a whole Now Playing screen described in a manifest.json, made by anyone and added from a file or a
 * link. The format is Mochy Music's player modules (github.com/realidkroo/Mochy-Music, GPL-3.0), so a player made
 * for Mochy opens here too: the same fields, blocks, colours, placeholders and conditions, and the same zip rules.
 * Nothing in a mod runs as code: it is only read, and drawn with Shiny's own parts.
 */

/** A mod that is on this phone. */
class PlayerMod(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    /** Where its pictures and fonts are: its own folder, or (for one added as a link) the address beside its manifest. */
    val dir: File,
    val base: String?,
    val icon: String?,
    val banner: String?,
    /** The "player" object: background, blocks and the rest. */
    val player: JsonObject,
    /** Its own letters: { "regular": "fonts/X.ttf", "bold": "fonts/X-Bold.ttf" }. */
    val font: JsonObject? = null,
    /** The mod's own settings: [{ "key", "default", "options", … }]. Their defaults feed "$key", "{$key}" and "key=value". */
    val settings: JsonArray? = null,
    /** Bundled with Shiny rather than added by the listener. */
    val bundled: Boolean = false,
) {
    /** Each setting at its default (a toggle's "true"/"false", a select's chosen value). */
    val defaults: Map<String, String> by lazy {
        settings.orEmpty().filterIsInstance<JsonObject>().mapNotNull { o ->
            val key = o.str("key") ?: return@mapNotNull null
            val value = o["default"].prim()
                ?: (o["options"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonObject)?.get("value").prim() ?: it.prim() }
                ?: ""
            key to value
        }.toMap()
    }

    /** A path in the manifest as something a picture can be loaded from. */
    fun asset(path: String?): String? {
        if (path.isNullOrBlank()) return null
        if (path.startsWith("https://") || path.startsWith("http://")) return path
        val clean = safePath(path) ?: return null
        val file = File(dir, clean)
        if (file.isFile) return file.toURI().toString()
        return base?.let { it + clean }
    }

    fun file(path: String?): File? = path?.let(::safePath)?.let { File(dir, it) }?.takeIf { it.isFile }
}

/** What a file or a link holds, read and checked, before it's added. */
class PendingMod(val mod: PlayerMod, internal val zip: ByteArray?, internal val manifest: String, internal val prefix: String)

class ModStore private constructor(context: Context) {
    private val root = File(context.filesDir, "mods").apply { mkdirs() }
    private val scratch = File(context.cacheDir, "mods-pending")
    private val prefs = context.getSharedPreferences("player_mods", Context.MODE_PRIVATE)

    private val _mods = MutableStateFlow(readAll())
    val mods: StateFlow<List<PlayerMod>> = _mods.asStateFlow()

    private val _active = MutableStateFlow(prefs.getString(ACTIVE, null))
    val active: StateFlow<String?> = _active.asStateFlow()

    private val _current = MutableStateFlow(_mods.value.find { it.id == _active.value })
    /** The mod drawn as Now Playing, or none for Shiny's own designs. */
    val current: StateFlow<PlayerMod?> = _current.asStateFlow()

    fun use(id: String?) {
        prefs.edit().putString(ACTIVE, id).apply()
        _active.value = id
        _current.value = _mods.value.find { it.id == id }
    }

    fun remove(id: String) {
        File(root, id).deleteRecursively()
        if (_active.value == id) use(null)
        refresh()
    }

    /** Reads a .zip or a manifest.json, as bytes, and checks it. Nothing is kept yet. */
    suspend fun inspect(bytes: ByteArray, base: String? = null): Result<PendingMod> = withContext(Dispatchers.IO) {
        runCatching {
            if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                val (prefix, text) = findManifest(bytes)
                PendingMod(parse(text, scratch, null), bytes, text, prefix)
            } else {
                if (bytes.size > MaxManifest) error("El manifest.json pasa de 256 KB.")
                val text = bytes.decodeToString()
                PendingMod(parse(text, scratch, base), null, text, "")
            }
        }
    }

    /** Fetches a manifest.json or a .zip from a link and reads it. A GitHub repository's page works too. */
    suspend fun inspect(link: String): Result<PendingMod> = withContext(Dispatchers.IO) {
        runCatching {
            val url = rawLink(link.trim())
            if (!url.startsWith("https://")) error("El enlace tiene que empezar por https://")
            val response = http.newCall(Request.Builder().url(url).build()).execute()
            response.use { r ->
                if (!r.isSuccessful) error("El enlace respondió ${r.code}.")
                val body = r.body ?: error("El enlace no trajo nada.")
                if (body.contentLength() > MaxTotal) error("Es demasiado grande (más de 48 MB).")
                val bytes = body.source().let { src ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    val input = src.inputStream()
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MaxTotal) error("Es demasiado grande (más de 48 MB).")
                    }
                    out.toByteArray()
                }
                val base = url.substringBeforeLast('/') + "/"
                inspect(bytes, base).getOrThrow()
            }
        }
    }

    /** Keeps a mod read with [inspect]. One with the same id is replaced, and stays on if it was. */
    suspend fun install(pending: PendingMod): PlayerMod = withContext(Dispatchers.IO) {
        val id = pending.mod.id
        val fresh = File(root, "$id.new").apply { deleteRecursively(); mkdirs() }
        try {
            File(fresh, "manifest.json").writeText(pending.manifest)
            pending.mod.base?.let { File(fresh, BASE).writeText(it) }
            pending.zip?.let { unpack(it, pending.prefix, fresh) }
            val old = File(root, id)
            old.deleteRecursively()
            if (!fresh.renameTo(old)) error("No se pudo guardar el mod.")
        } finally {
            fresh.deleteRecursively()
        }
        refresh()
        if (_active.value == id) use(id)
        _mods.value.first { it.id == id }
    }

    /** Adds the mods that come inside Shiny (the .zip files in assets/bundled-mods) that aren't on the phone yet, or are older. */
    suspend fun installBundled(context: Context) = withContext(Dispatchers.IO) {
        val names = runCatching { context.assets.list("bundled-mods") }.getOrNull().orEmpty().filter { it.endsWith(".zip") }
        val stamp = prefs.getString(BUNDLED_STAMP, "")
        val now = names.sorted().joinToString(",") + "@" + runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        if (stamp == now) return@withContext
        for (name in names) runCatching {
            val bytes = context.assets.open("bundled-mods/$name").use { it.readBytes() }
            val pending = inspect(bytes).getOrThrow()
            val mod = install(pending)
            File(File(root, mod.id), BUNDLED).writeText(name)
        }
        prefs.edit().putString(BUNDLED_STAMP, now).apply()
        refresh()
    }

    private fun refresh() {
        _mods.value = readAll()
        _current.value = _mods.value.find { it.id == _active.value }
    }

    private fun readAll(): List<PlayerMod> =
        root.listFiles().orEmpty().filter { it.isDirectory && !it.name.endsWith(".new") }.mapNotNull { dir ->
            runCatching {
                val base = File(dir, BASE).takeIf { it.isFile }?.readText()
                parse(File(dir, "manifest.json").readText(), dir, base)
            }.getOrNull()
        }.sortedBy { it.name.lowercase() }

    companion object {
        private const val ACTIVE = "active"
        private const val BUNDLED_STAMP = "bundled_stamp"
        private const val BASE = "source.txt"
        private const val BUNDLED = "bundled.txt"
        private const val MaxManifest = 256 * 1024
        private const val MaxFiles = 200
        private const val MaxFile = 24L * 1024 * 1024
        private const val MaxTotal = 48L * 1024 * 1024
        private val Kept = setOf("png", "jpg", "jpeg", "webp", "gif", "ttf", "otf", "agsl", "sksl")

        @Volatile private var instance: ModStore? = null
        fun get(context: Context): ModStore = instance ?: synchronized(this) {
            instance ?: ModStore(context.applicationContext).also { instance = it }
        }

        private val http by lazy { OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build() }
        internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** A github.com page as the raw file it means: a repository's manifest.json on main, or a file's blob. */
        fun rawLink(link: String): String {
            val gh = Regex("""^https://github\.com/([^/]+)/([^/]+?)(?:\.git)?/?$""").find(link)
            if (gh != null) return "https://raw.githubusercontent.com/${gh.groupValues[1]}/${gh.groupValues[2]}/main/manifest.json"
            val blob = Regex("""^https://github\.com/([^/]+)/([^/]+)/(?:blob|raw)/(.+)$""").find(link)
            if (blob != null) return "https://raw.githubusercontent.com/${blob.groupValues[1]}/${blob.groupValues[2]}/${blob.groupValues[3]}"
            return link
        }

        /** Reads a manifest into a mod. It must have an id and a player with at least one block. */
        fun parse(text: String, dir: File, base: String?): PlayerMod {
            val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                ?: error("El manifest.json no se puede leer.")
            val player = root["player"] as? JsonObject ?: error("Este mod no trae un reproductor (\"player\").")
            if ((player["blocks"] as? JsonArray).isNullOrEmpty()) error("El reproductor del mod no tiene bloques.")
            val rawId = root.str("id") ?: error("Al mod le falta su \"id\".")
            val id = rawId.lowercase().replace(Regex("[^a-z0-9._-]"), "-").trim('-', '.').take(64)
            if (id.isEmpty()) error("El \"id\" del mod no sirve.")
            return PlayerMod(
                id = id,
                name = (root.str("name") ?: player.str("name") ?: rawId).take(60),
                version = root.str("version").orEmpty().take(20),
                author = root.str("author").orEmpty().take(60),
                description = root.str("description").orEmpty().take(400),
                dir = dir,
                base = base,
                icon = root.str("icon"),
                banner = root.str("banner"),
                player = player,
                font = (player["font"] ?: root["font"]) as? JsonObject,
                settings = root["settings"] as? JsonArray,
                bundled = File(dir, BUNDLED).isFile,
            )
        }

        /** The manifest in a zip: at its root or in one folder, among the first 200 entries. */
        private fun findManifest(zip: ByteArray): Pair<String, String> {
            ZipInputStream(ByteArrayInputStream(zip)).use { input ->
                var seen = 0
                while (seen < MaxFiles) {
                    val entry = input.nextEntry ?: break
                    seen++
                    val parts = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() }
                    if (parts.firstOrNull() == "__MACOSX") continue
                    if (parts.lastOrNull() == "manifest.json" && parts.size <= 2 && !entry.isDirectory) {
                        val text = readCapped(input, MaxManifest.toLong()) ?: error("El manifest.json pasa de 256 KB.")
                        return (if (parts.size == 2) parts[0] + "/" else "") to text.decodeToString()
                    }
                }
            }
            error("El zip no tiene un manifest.json (en su raíz o en una carpeta).")
        }

        /** Unpacks pictures, fonts and shaders under [prefix] into [into], within the limits. */
        private fun unpack(zip: ByteArray, prefix: String, into: File) {
            var files = 0
            var total = 0L
            ZipInputStream(ByteArrayInputStream(zip)).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    if (!name.startsWith(prefix)) continue
                    val path = safePath(name.removePrefix(prefix)) ?: continue
                    val leaf = path.substringAfterLast('/')
                    if (path.startsWith("__MACOSX/") || leaf.startsWith("._")) continue
                    if (leaf.substringAfterLast('.', "").lowercase() !in Kept) continue
                    if (++files > MaxFiles) break
                    val bytes = readCapped(input, MaxFile) ?: continue
                    total += bytes.size
                    if (total > MaxTotal) error("El zip pasa de 48 MB.")
                    val out = File(into, path)
                    if (!out.canonicalPath.startsWith(into.canonicalPath + File.separator)) continue
                    out.parentFile?.mkdirs()
                    out.writeBytes(bytes)
                }
            }
        }

        private fun readCapped(input: java.io.InputStream, max: Long): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) return null
            }
            return out.toByteArray()
        }
    }
}

/** A path inside a mod, with anything that climbs out of it dropped. */
internal fun safePath(path: String): String? =
    path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/").ifEmpty { null }

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonElement?.prim(): String? = (this as? JsonPrimitive)?.contentOrNull
