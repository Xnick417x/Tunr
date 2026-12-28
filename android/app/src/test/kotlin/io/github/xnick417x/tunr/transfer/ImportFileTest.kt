package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFailsWith
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

class ImportFileTest {
    private fun read(text: String, name: String = "road_trip.csv") = ImportFile.read(ByteArrayInputStream(text.toByteArray()), name)

    private fun problem(bytes: ByteArray, name: String = "a.csv") = assertFailsWith<ImportError> { ImportFile.read(ByteArrayInputStream(bytes), name) }.problem

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            for ((name, text) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun exportifyWithEscapedCommas() {
        val r = read(
            "\"Track URI\",\"Track Name\",\"Artist URI(s)\",\"Artist Name(s)\",\"Album Name\",\"Track Duration (ms)\"\r\n" +
                "\"spotify:track:1\",\"See You Again (feat. Kali Uchis)\",\"a,b\",\"Tyler\\, The Creator,Kali Uchis\",\"Flower Boy\",\"180387\"\r\n",
        )
        assertEquals(
            listOf(WantedList("Road trip", listOf(WantedSong("See You Again (feat. Kali Uchis)", listOf("Tyler, The Creator", "Kali Uchis"), "Flower Boy", 180)))),
            r.lists,
        )
    }

    @Test
    fun exportifyWithSemicolons() {
        val r = read("Track URI,Track Name,Album Name,Artist Name(s),Release Date,Duration (ms)\nspotify:track:1,\"Hello, Goodbye\",1,Earth;Wind & Fire,1967,207000\n")
        assertEquals(WantedSong("Hello, Goodbye", listOf("Earth", "Wind & Fire"), "1", 207), r.lists.single().songs.single())
    }

    @Test
    fun severalPlaylistsInOneFile() {
        val r = read("Track name,Artist name,Album,Playlist name,Type,ISRC\nA,Ann,X,One,Playlist,\nB,Bo,Y,Two,Playlist,\nC,\"Cy, Di\",Z,One,Playlist,\n,Nobody,Z,One,Playlist,\n")
        assertEquals(listOf("One", "Two"), r.lists.map { it.name })
        assertEquals(listOf("A", "C"), r.lists[0].songs.map { it.title })
        assertEquals(listOf("Cy", "Di"), r.lists[0].songs[1].artists)
        assertEquals(1, r.skipped)
    }

    @Test
    fun otherDelimitersAndEncodings() {
        assertEquals(WantedSong("Lied", listOf("Ann"), "Platte", 157), read("title;artist;album;duration\nLied;Ann;Platte;157s\n").lists.single().songs.single())
        val apple = "Name\tArtist\tAlbum\tTime\nSong\tAnn\tDisc\t215\n"
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + apple.toByteArray(Charsets.UTF_16LE)
        assertEquals(WantedSong("Song", listOf("Ann"), "Disc", 215), ImportFile.read(ByteArrayInputStream(utf16), "x.txt").lists.single().songs.single())
        // Not UTF-8: from an old player on Windows.
        assertEquals("Café", ImportFile.decode("Café".toByteArray(charset("windows-1252"))))
        assertEquals("Café", ImportFile.decode("Café".toByteArray()))
    }

    @Test
    fun aListOfIdsAlone() {
        val r = read("Video ID,Playlist Video Creation Timestamp\ndQw4w9WgXcQ,2024-01-01T00:00:00+00:00\n lYBUbBu4W08 ,2024-01-02T00:00:00+00:00\n", "Mix-videos.csv")
        assertEquals(listOf("dQw4w9WgXcQ", "lYBUbBu4W08"), r.lists.single().songs.map { it.videoId })
    }

    @Test
    fun whatIsNotAListOfSongs() {
        assertEquals(ImportProblem.Empty, problem(ByteArray(0)))
        assertEquals(ImportProblem.Empty, problem(" \n \n".toByteArray()))
        assertEquals(ImportProblem.NotText, problem(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 0, 0, 13)))
        assertEquals(ImportProblem.NoTitles, problem("a,b\n1,2\n".toByteArray()))
        assertEquals(ImportProblem.NoTitles, problem("name,year\nThing,2001\n".toByteArray()))
        assertEquals(ImportProblem.NotSongs, problem("title,artist,UPC\nAlbum,Ann,123\n".toByteArray()))
        assertEquals(ImportProblem.NoSongs, problem("title,artist\n".toByteArray()))
        assertEquals(ImportProblem.Backup, problem(zip("backup.json" to "{}"), "aeri.zip"))
        assertEquals(ImportProblem.NotText, problem(zip("cover.jpg" to "x"), "a.zip"))
    }

    @Test
    fun aZipOfPlaylists() {
        val bytes = zip("lists/one.csv" to "title,artist\nA,Ann\n", "lists/broken.csv" to "x,y\n1,2\n", "__MACOSX/._one.csv" to "junk", "two.m3u8" to "#EXTM3U\n#EXTINF:10,Bo - B\nb.mp3\n")
        assertEquals(listOf("One", "Two"), ImportFile.read(ByteArrayInputStream(bytes), "all.zip").lists.map { it.name })
    }

    @Test
    fun artistsAndLengths() {
        val guess = ImportFile.Joined.Guess
        assertEquals(listOf("Tyler, The Creator", "Kali Uchis"), ImportFile.splitArtists("Tyler, The Creator, Kali Uchis", guess))
        assertEquals(listOf("Simon & Garfunkel"), ImportFile.splitArtists("Simon & Garfunkel", guess))
        assertEquals(emptyList(), ImportFile.splitArtists(" ", guess))
        assertEquals(listOf(205, 3723, 157, 215, 215), listOf("3:25", "1:02:03", "157s", "215", "215000").map(ImportFile::seconds))
        assertNull(ImportFile.seconds("soon"))
        assertNull(ImportFile.seconds("0"))
    }

    @Test
    fun rowsKeepWhatIsInQuotes() {
        assertEquals(
            listOf(listOf("a", "b, \"c\"\nd"), listOf("e", ""), listOf("f")),
            ImportFile.rows("a,\"b, \"\"c\"\"\nd\"\r\ne,\rf"),
        )
    }

    @Test
    fun linksToSongs() {
        assertEquals("dQw4w9WgXcQ", ImportFile.videoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=x"))
        assertEquals("dQw4w9WgXcQ", ImportFile.videoId("https://www.youtube.com/watch?list=PL1&v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", ImportFile.videoId("https://youtu.be/dQw4w9WgXcQ?t=3"))
        assertNull(ImportFile.videoId("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"))
    }

    @Test
    fun m3uWithAndWithoutItsLines() {
        val r = read("#EXTM3U\n#PLAYLIST:Night drive\n#EXTINF:215 x=\"1\",Ann, Bo - One - Two\nmusic/one.mp3\n#EXTINF:-1,Just a title\nhttps://youtu.be/dQw4w9WgXcQ\nC:\\Music\\03 - Cy - Three.flac\n99 Problems.mp3\n", "x.m3u")
        val l = r.lists.single()
        assertEquals("Night drive", l.name)
        assertEquals(WantedSong("One - Two", listOf("Ann", "Bo"), duration = 215), l.songs[0])
        assertEquals(WantedSong("Just a title", videoId = "dQw4w9WgXcQ"), l.songs[1])
        assertEquals(WantedSong("Three", listOf("Cy")), l.songs[2])
        assertEquals("99 Problems", l.songs[3].title)
    }

    @Test
    fun aFileMadeToFillTheMemoryIsTurnedDown() {
        assertEquals(ImportProblem.TooBig, problem(("title,artist" + "\n".repeat(2_000_000)).toByteArray()))
        assertEquals(ImportProblem.TooBig, problem(("title,artist\n" + ",".repeat(3_000_000)).toByteArray()))
        assertEquals(ImportProblem.TooBig, problem(("#EXTM3U\n" + "a\n".repeat(200_001)).toByteArray(), "a.m3u"))
        val laughs = (1..9).joinToString("") { "<!ENTITY l$it \"${"&l${it - 1};".repeat(10)}\">" }
        val xml = "<?xml version=\"1.0\"?><!DOCTYPE plist [<!ENTITY l0 \"ha\">$laughs]><plist><dict><key>&l9;</key></dict></plist>"
        assertEquals(ImportProblem.NotText, problem(xml.toByteArray(), "Library.xml"))
    }

    @Test
    fun appleMusicsLibrary() {
        fun track(id: Int, name: String, artist: String, more: String = "") =
            "<key>$id</key><dict><key>Track ID</key><integer>$id</integer><key>Name</key><string>$name</string><key>Artist</key><string>$artist</string><key>Total Time</key><integer>215400</integer>$more</dict>"

        fun list(name: String, ids: List<Int>, more: String = "") =
            "<dict><key>Name</key><string>$name</string>$more<key>Playlist Items</key><array>${ids.joinToString("") { "<dict><key>Track ID</key><integer>$it</integer></dict>" }}</array></dict>"
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple Computer//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0"><dict><key>Major Version</key><integer>1</integer><key>Tracks</key><dict>
            ${track(1, "Rock &amp; Roll", "Ann")}${track(2, "Talk", "Bo", "<key>Podcast</key><true/>")}${track(3, "Three", "Cy")}
            </dict><key>Playlists</key><array>
            ${list("Library", listOf(1, 2, 3), "<key>Master</key><true/>")}
            ${list("Music", listOf(1, 3), "<key>Distinguished Kind</key><integer>4</integer>")}
            ${list("Mine", listOf(3, 2, 1))}
            ${list("Folder", listOf(1), "<key>Folder</key><true/>")}
            </array></dict></plist>"""
        val r = read(xml, "Library.xml")
        assertEquals(listOf("Library", "Mine"), r.lists.map { it.name })
        assertEquals(listOf(true, false), r.lists.map { it.whole })
        assertEquals(WantedSong("Rock & Roll", listOf("Ann"), duration = 215), r.lists[0].songs[0])
        assertEquals(listOf("Three", "Rock & Roll"), r.lists[1].songs.map { it.title })
        assertEquals(1, r.skipped)
    }
}
