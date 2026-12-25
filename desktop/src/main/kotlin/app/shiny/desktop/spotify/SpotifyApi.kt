package app.shiny.desktop.spotify

import app.shiny.desktop.lyra.Secrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** A song, album or artist as Spotify's search gives it. */
data class SpotifyItem(val uri: String, val kind: Kind, val title: String, val by: String, val art: String?, val durationMs: Long = 0, val album: String? = null) {
    enum class Kind(val label: String) { Track("Canción"), Album("Álbum"), Artist("Artista") }
}

/**
 * Spotify's Web API, signed in with PKCE: no secret in the app, only the listener's own client ID. The ID and the
 * refresh token are kept sealed with Windows' data protection.
 */
class SpotifyApi(private val http: OkHttpClient, file: File) {
    private val secrets = Secrets(file)
    private var access: String? = null
    private var until = 0L

    val clientId: String? get() = secrets.get("client")
    val connected: Boolean get() = secrets.get("refresh") != null

    fun forget() { secrets.set("refresh", null); access = null }

    /** Opens Spotify's page in the browser and waits (three minutes at most) for it to come back here. */
    suspend fun connect(client: String) = withContext(Dispatchers.IO) {
        val id = client.trim()
        require(id.matches(Regex("[0-9a-fA-F]{32}"))) { "El Client ID son 32 letras y números." }
        val verifier = random(64)
        val state = random(16)
        ServerSocket(Port, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val url = "https://accounts.spotify.com/authorize?response_type=code&client_id=$id&scope=${enc(Scopes)}" +
                "&redirect_uri=${enc(Redirect)}&state=$state&code_challenge_method=S256&code_challenge=${challenge(verifier)}"
            java.awt.Desktop.getDesktop().browse(URI(url))
            val end = System.currentTimeMillis() + 180_000
            var code: String? = null
            while (code == null) {
                val left = (end - System.currentTimeMillis()).toInt()
                check(left > 0) { "No llegó respuesta de Spotify." }
                server.soTimeout = left
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val asked = runCatching { socket.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty().split(' ').getOrNull(1).orEmpty()
                    val query = asked.substringAfter('?', "").split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
                    val ours = asked.startsWith("/callback") && query["state"] == state
                    val page = if (ours) "Listo. Ya puedes volver a Shiny." else "Shiny"
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<h2>$page</h2>".toByteArray())
                    if (ours) code = query["code"] ?: error("Spotify no dio permiso (${query["error"]}).")
                }
            }
            token(FormBody.Builder().add("grant_type", "authorization_code").add("code", code!!).add("redirect_uri", Redirect).add("client_id", id).add("code_verifier", verifier).build())
            secrets.set("client", id)
        }
    }

    private fun token(form: FormBody) {
        http.newCall(Request.Builder().url("https://accounts.spotify.com/api/token").post(form).build()).execute().use { r ->
            val o = runCatching { Json.parseToJsonElement(r.body!!.string()).jsonObject }.getOrNull()
            if (!r.isSuccessful || o == null) {
                // A token Spotify no longer takes is let go, so the listener is asked to connect again.
                if (o?.text("error") == "invalid_grant") forget()
                error("Spotify no aceptó la conexión (${r.code}).")
            }
            access = o.text("access_token")
            until = System.currentTimeMillis() + ((o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600) - 60) * 1000
            o.text("refresh_token")?.let { secrets.set("refresh", it) }
        }
    }

    @Synchronized
    private fun bearer(): String {
        if (access == null || System.currentTimeMillis() > until) {
            val refresh = secrets.get("refresh") ?: error("Conecta Spotify primero.")
            token(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh).add("client_id", clientId.orEmpty()).build())
        }
        return access!!
    }

    /** The status and the body of a call. */
    private suspend fun call(method: String, path: String, body: String? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        val payload = body?.toRequestBody("application/json".toMediaType()) ?: if (method == "GET") null else ByteArray(0).toRequestBody()
        val request = Request.Builder().url("https://api.spotify.com/v1$path").header("Authorization", "Bearer ${bearer()}").method(method, payload).build()
        http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
    }

    suspend fun search(words: String): List<SpotifyItem> {
        // Ten of each is the most a new (development mode) app is given.
        val (code, body) = call("GET", "/search?q=${enc(words)}&type=track,album,artist&limit=10")
        check(code == 200) { problem(code) }
        val o = Json.parseToJsonElement(body).jsonObject
        fun items(name: String) = ((o[name] as? JsonObject)?.get("items") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return items("tracks").mapNotNull { track(it) } +
            items("albums").take(5).mapNotNull { a -> a.text("uri")?.let { SpotifyItem(it, SpotifyItem.Kind.Album, a.text("name").orEmpty(), names(a), image(a)) } } +
            items("artists").take(5).mapNotNull { a -> a.text("uri")?.let { SpotifyItem(it, SpotifyItem.Kind.Artist, a.text("name").orEmpty(), "Artista", image(a)) } }
    }

    /** What Spotify has lined up after the song that's on. */
    suspend fun upcoming(): List<SpotifyItem> {
        val (code, body) = call("GET", "/me/player/queue")
        if (code != 200) return emptyList()
        return (Json.parseToJsonElement(body).jsonObject["queue"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { track(it) }
    }

    /** Sends songs, or an album or artist, to Spotify on this computer. Null when it went; else what's wrong. */
    suspend fun play(uris: List<String>, context: Boolean): String? {
        val body = if (context) """{"context_uri":"${uris.first()}"}""" else """{"uris":[${uris.joinToString(",") { "\"$it\"" }}]}"""
        var (code, _) = call("PUT", "/me/player/play", body)
        // No device is the active one: this computer's is asked by name.
        if (code == 404) computer()?.let { code = call("PUT", "/me/player/play?device_id=${enc(it)}", body).first }
        return if (code in 200..299) null else problem(code)
    }

    private suspend fun computer(): String? {
        val (code, body) = call("GET", "/me/player/devices")
        if (code != 200) return null
        val all = (Json.parseToJsonElement(body).jsonObject["devices"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return (all.firstOrNull { it.text("type") == "Computer" })?.text("id")
    }

    private fun problem(code: Int) = when (code) {
        401 -> "Spotify pide conectar otra vez."
        403 -> "Spotify no lo permite: hace falta Premium y que tu cuenta esté en la app del panel."
        404 -> "Abre Spotify en este equipo."
        429 -> "Spotify pide esperar un poco."
        else -> "Spotify respondió $code."
    }

    private fun track(t: JsonObject): SpotifyItem? {
        val uri = t.text("uri") ?: return null
        val album = t["album"] as? JsonObject
        return SpotifyItem(uri, SpotifyItem.Kind.Track, t.text("name").orEmpty(), names(t), album?.let { image(it) }, t["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0, album?.text("name"))
    }

    private fun names(o: JsonObject) = (o["artists"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { it.text("name") }.joinToString(", ")
    private fun image(o: JsonObject) = (o["images"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().firstOrNull()?.text("url")

    companion object {
        const val Port = 8898
        const val Redirect = "http://127.0.0.1:$Port/callback"
        const val Scopes = "user-read-playback-state user-modify-playback-state user-read-currently-playing"

        private fun JsonObject.text(name: String) = (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        private fun random(n: Int) = base64(ByteArray(n).also { SecureRandom().nextBytes(it) })
        fun challenge(verifier: String) = base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}
