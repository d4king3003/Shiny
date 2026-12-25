package app.shiny.desktop.discord

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * What goes through Discord's local pipe: eight bytes (what kind, how long) and then JSON.
 */

internal fun discordFrame(op: Int, json: String): ByteArray {
    val body = json.toByteArray(Charsets.UTF_8)
    return ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN).putInt(op).putInt(body.size).put(body).array()
}

data class DiscordMember(val id: String, val name: String, val avatar: String, val muted: Boolean, val deafened: Boolean)

internal fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
internal fun JsonObject.yes(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull == true

/** One of a voice channel's people, as GET_SELECTED_VOICE_CHANNEL and the voice state events give them. */
internal fun discordMember(o: JsonObject): DiscordMember? {
    val user = o.obj("user") ?: return null
    val id = user.str("id")?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return null
    val state = o.obj("voice_state")
    val hash = user.str("avatar")
    val avatar = if (hash.isNullOrBlank()) "https://cdn.discordapp.com/embed/avatars/${((id.toULong() shr 22) % 6u)}.png"
    else "https://cdn.discordapp.com/avatars/$id/$hash.png?size=64"
    val deaf = state != null && (state.yes("deaf") || state.yes("self_deaf"))
    val mute = state != null && (state.yes("mute") || state.yes("self_mute") || state.yes("suppress"))
    return DiscordMember(id, o.str("nick") ?: user.str("username").orEmpty(), avatar, mute || deaf, deaf)
}
