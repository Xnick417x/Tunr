package io.github.xnick417x.tunr.sources

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.github.xnick417x.tunr.data.Track
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest

// One source in the user's list.
data class UserSource(
    // Its address, without "/manifest.json".
    val url: String,
    // What it calls itself.
    val name: String,
    // Its own id, made safe to show and to name things by.
    val id: String,
    val enabled: Boolean = true,
    // Whether songs saved for offline may come from it.
    val allowDownloads: Boolean = false,
) {
    // The host it's on, which is as much of the address as is ever shown, and all the log has of the source.
    val host: String get() = addressOf(url)?.host.orEmpty()

    // This source, told from the others by a number that gives nothing of its address away.
    val mark: Long by lazy(LazyThreadSafetyMode.PUBLICATION) { markOf(url) }

    // Whether it's on the home network by its address, which Android asks a permission for.
    val onHomeNetwork: Boolean get() = onHomeNetwork(url)

    override fun toString(): String = "UserSource($host, enabled=$enabled, allowDownloads=$allowDownloads)"

    companion object {
        // The list as it's saved, in the user's order: the same as the desktop app's.
        fun write(list: List<UserSource>): String = buildJsonArray {
            for (s in list) add(
                buildJsonObject {
                    put("url", s.url)
                    put("name", s.name)
                    put("id", s.id)
                    put("enabled", s.enabled)
                    put("allow_downloads", s.allowDownloads)
                },
            )
        }.toString()

        // The saved list; one that's damaged is an empty one.
        fun read(bytes: ByteArray): List<UserSource> {
            val body = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                return emptyList()
            }
            val list = parseAnswer(body) as? JsonArray ?: return emptyList()
            return list.map { v ->
                val url = v["url"].str ?: return emptyList()
                val name = v["name"].str ?: return emptyList()
                val id = v["id"].str ?: return emptyList()
                UserSource(url, name, id, v["enabled"].bool ?: false, v["allow_downloads"].bool ?: false)
            }
        }
    }
}

fun Track.asSourceSong(): SourceSong? {
    val pages = artists.mapNotNull { it.id } + listOfNotNull(album?.id)
    if (video || musicVideo || pages.any { it.contains("privately_owned") || it.startsWith("MPSP") }) return null
    val by = artists.map { it.name.trim() }.filter { it.isNotEmpty() }
    val name = title.trim()
    if (name.isEmpty() || by.isEmpty()) return null
    return SourceSong(name, by, duration?.takeIf { it > 0 })
}

// What audio is wanted for.
enum class Purpose {
    Play,

    // Saving for offline, which a source can refuse.
    Download,
}

// A song's audio at one of the sources.
class FoundAudio internal constructor(
    // The source it's from.
    val source: UserSource,
    // Where, and what the source says it is.
    val audio: SourceAudio,
    // Whether the source is a local one, which SourceClient.get needs to know to fetch it.
    val local: Boolean,
    // The track's id at the source.
    internal val track: String,
    // How long the source says the track runs (seconds): what its file is held to.
    val duration: Int?,
    // What it was looked for as.
    val song: SourceSong,
) {
    // The track's id at the source, as a number: tells its files apart, and gives nothing away.
    val trackMark: Long by lazy(LazyThreadSafetyMode.PUBLICATION) { markOf(track) }

    // Whether other is the same track of the same source, in the same form: its file at another address.
    fun sameFile(other: FoundAudio): Boolean =
        source.url == other.source.url && track == other.track && audio.dash == other.audio.dash && audio.codec == other.audio.codec && audio.container == other.audio.container

    override fun toString(): String = "FoundAudio(${source.host}, ${audio.codec}, dash=${audio.dash})"
}

private fun markOf(s: String): Long = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())).long
