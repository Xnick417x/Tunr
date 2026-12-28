// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.transfer

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.FilterInputStream
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToInt

// The library that iTunes exports: one XML list with every song under "Tracks", and "Playlists" that name only the songs' numbers.
internal object AppleLibrary {
    // head is the start of the file.
    fun looksLike(head: String): Boolean = head.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("<?xml") && "plist" in head

    fun read(input: InputStream, name: String): ReadLists {
        val found = Handler()
        try {
            val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false; isValidating = false }
            val reader = factory.newSAXParser().xmlReader
            for (f in listOf("http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities", "http://apache.org/xml/features/nonvalidating/load-external-dtd")) {
                // Not every parser knows them all; none of them gets past the resolver below either.
                runCatching { reader.setFeature(f, false) }
            }
            reader.contentHandler = found
            reader.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            reader.parse(InputSource(NoEntities(input)))
        } catch (e: SAXException) {
            throw ImportError(if (found.tooBig) ImportProblem.TooBig else ImportProblem.NotText, e)
        }
        val music = found.tracks.filterValues(::isMusic)
        val library = music.values.map(::song)
        if (library.isEmpty()) throw ImportError(ImportProblem.NoSongs)
        val playlists = found.playlists.filter { it.own }.map { p -> WantedList(p.about["Name"] ?: name, p.songs.mapNotNull { id -> music[id]?.let(::song) }) }.filter { it.songs.isNotEmpty() }
        return ReadLists(listOf(WantedList(name, library, whole = true)) + playlists, skipped = found.tracks.size - music.size)
    }

    // from, turned down where it defines an entity: a library has none, and in a file made to do harm a few stand for gigabytes.
    private class NoEntities(from: InputStream) : FilterInputStream(from) {
        private var matched = 0

        override fun read(): Int = super.read().also { if (it >= 0) look(it.toByte()) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n -> for (i in off until off + n) look(b[i]) }

        private fun look(b: Byte) {
            matched = if (b == ENTITY[matched]) matched + 1 else if (b == ENTITY[0]) 1 else 0
            if (matched == ENTITY.size) throw ImportError(ImportProblem.NotText)
        }
    }

    private fun isMusic(t: Map<String, String>): Boolean {
        if (t["Podcast"] == "true" || t["Movie"] == "true" || t["TV Show"] == "true") return false
        val kind = t["Kind"].orEmpty().lowercase()
        return "book" !in kind && !t["Name"].isNullOrBlank()
    }

    private fun song(t: Map<String, String>) = WantedSong(
        title = t["Name"].orEmpty().trim(),
        artists = ImportFile.splitArtists(t["Artist"], ImportFile.Joined.Guess),
        album = t["Album"]?.trim()?.ifEmpty { null },
        duration = t["Total Time"]?.toDoubleOrNull()?.takeIf { it > 0 }?.let { (it / 1000).roundToInt() },
    )

    private class Playlist {
        val about = HashMap<String, String>()
        val songs = ArrayList<String>()

        // Made by the listener: not the library itself, Apple's own lists or a folder.
        val own: Boolean get() = about["Master"] != "true" && about["Distinguished Kind"] == null && about["Folder"] != "true" && about["Visible"] != "false"
    }

    // The shape is fixed, so how deep a value is says what it belongs to: the top list's keys (1) name the parts, 3 is one song or one playlist, 5 an entry of a playlist's.
    private class Handler : DefaultHandler() {
        // In the file's order.
        val tracks = LinkedHashMap<String, Map<String, String>>()
        val playlists = ArrayList<Playlist>()

        private var depth = 0
        private var part: String? = null
        private var key: String? = null
        private val text = StringBuilder()
        private var track: HashMap<String, String>? = null
        private var playlist: Playlist? = null
        private var inItems = false
        private var entries = 0

        // More is in it than any library has.
        var tooBig = false
            private set

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
            if (tracks.size > ImportFile.MOST_SONGS || entries > MOST_ENTRIES) {
                tooBig = true
                throw SAXException("too big")
            }
            text.setLength(0)
            if (qName == "dict") {
                depth++
                if (depth == 3 && part == "Tracks") track = HashMap()
                if (depth == 3 && part == "Playlists") playlist = Playlist()
            } else if (qName == "array") {
                depth++
                if (depth == 4 && playlist != null && key == "Playlist Items") inItems = true
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (text.length < ImportFile.LONGEST) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            when (qName) {
                "dict" -> {
                    if (depth == 3) {
                        track?.let { t -> t["Track ID"]?.let { id -> tracks[id] = t } }
                        playlist?.let {
                            playlists.add(it)
                            entries += 10
                        }
                        track = null
                        playlist = null
                    }
                    depth--
                }
                "array" -> {
                    if (depth == 4) inItems = false
                    depth--
                }
                "key" -> if (depth == 1) part = text.toString() else key = text.toString()
                "true", "false" -> value(qName)
                "string", "integer", "real", "date" -> value(text.toString())
            }
        }

        private fun value(v: String) {
            val k = key ?: return
            if (depth == 3) {
                if (k !in KEPT) return
                track?.put(k, v)
                playlist?.about?.put(k, v)
            } else if (depth == 5 && inItems && k == "Track ID") {
                playlist?.songs?.add(v)
                entries++
            }
        }
    }

    // What is asked about a song and about a playlist; the rest of what the file says of them is not kept.
    private val KEPT = setOf(
        "Track ID", "Name", "Artist", "Album", "Total Time", "Kind", "Podcast", "Movie", "TV Show",
        "Master", "Distinguished Kind", "Folder", "Visible",
    )

    private val ENTITY = "<!ENTITY".toByteArray()

    // Songs in all its playlists together, each playlist counted as a few.
    private const val MOST_ENTRIES = 2_000_000
}
