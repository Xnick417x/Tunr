package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFalse
import io.github.xnick417x.tunr.sources.assertTrue

// The desktop app's own cases, so that both apps find the same songs.
class ImportMatchTest {
    private fun hit(title: String, artists: String, id: String = title, secs: Int? = null) = Track(id, title, listOf(Link(artists)), duration = secs)

    private fun song(title: String, vararg artists: String, secs: Int? = null) = WantedSong(title, artists.toList(), duration = secs)

    private fun pick(t: WantedSong, vararg hits: Track): Pair<String, Boolean> = ImportMatch.best(hits.toList(), t)!!.let { it.track.id to it.sure }

    private fun sure(hit: Track, t: WantedSong) = ImportMatch.best(listOf(hit), t)!!.sure

    @Test
    fun ranking() {
        // Another song by the same artist on top.
        assertEquals("One Dance", pick(song("One Dance", "Drake", "Wizkid", "Kyla"), hit("Passionfruit", "Drake"), hit("One Dance", "Drake, Wizkid & Kyla")).first)
        // A cover or edit by someone else.
        assertEquals("No Lie", pick(song("No Lie", "Sean Paul", "Dua Lipa"), hit("No Lie (Relax Edit)", "Release"), hit("No Lie", "Sean Paul & Dua Lipa")).first)
        // Ties go to YouTube Music's own order.
        assertEquals("first", pick(song("Numb", "Linkin Park"), hit("Numb", "Linkin Park", "first"), hit("Numb", "Linkin Park", "second")).first)
        // Only a different song by the same artist: picked, but doubtful.
        assertFalse(sure(hit("Lucid Dreams", "Juice WRLD"), song("Chimp", "Juice WRLD")))
        assertTrue(sure(hit("Chimp", "Juice WRLD"), song("Chimp", "Juice WRLD")))
        // Titles in their own script with the Latin one after a dash, and "&" for "and".
        assertTrue(sure(hit("死ぬのがいいわ - Shinunoga E-Wa", "Fujii Kaze"), song("Shinunoga E-Wa", "Fujii Kaze")))
        assertTrue(sure(hit("Silk and Cologne (Spider-Verse Remix)", "EI8HT & Offset"), song("Silk & Cologne (EI8HT & Offset) - Spider-Verse Remix", "EI8HT", "Offset")))
    }

    @Test
    fun rankingWithLengths() {
        // The 1967 single, not a 4:35 compilation recording or a smooth-jazz cover.
        assertEquals(
            "mono" to true,
            pick(
                song("Respect", "Aretha Franklin", secs = 147),
                hit("Respect", "Aretha Franklin", "long", 275), hit("Respect", "Smooth Jazz All Stars", "cover", 180), hit("Respect (Mono)", "Aretha Franklin", "mono", 146),
            ),
        )
        // Only a recording of a very different length: picked, but doubtful.
        assertFalse(sure(hit("Respect", "Aretha Franklin", "long", 275), song("Respect", "Aretha Franklin", secs = 147)))
        // A spelling a letter off by the right artist beats the exact title by someone else.
        assertEquals(
            "real" to true,
            pick(song("Mas Que Nada", "Sergio Mendes & Brasil '66", secs = 159), hit("Mas Que Nada", "Styline, Raul Mendes", "styline", 275), hit("Mais Que Nada", "Sergio Mendes & Brasil '66", "real", 159)),
        )
        // Accents: "RŮDE" is "Rude.".
        assertTrue(sure(hit("Loneliness", "Rude."), song("Loneliness", "RŮDE")))
        // The artist in another script, with the same length.
        assertEquals("a" to true, pick(song("夜空のイヤリング", "Junko Yagami", secs = 238), hit("夜空のイヤリング", "八神純子", "a", 239)))
        // But not someone else's song of the same name and length in the same script.
        assertFalse(sure(hit("Come To Me", "itsnottheis", "a", 251), song("Come To Me", "ITSA THEIS", secs = 250)))
        // A cover with the English title against the artist's own "原題 - English title".
        assertEquals(
            "ado" to true,
            pick(song("Fleeting Lullaby", "Ado", secs = 173), hit("Fleeting Lullaby (from \"One Piece Film: Red\")", "AmaLee", "cover", 173), hit("ウタカタララバイ - Fleeting Lullaby", "Ado", "ado", 174)),
        )
        // The remix the list names, not the original.
        assertEquals(
            "remix" to true,
            pick(
                song("You're My Angel - Hypnose Remix Edit", "Styles & Breeze", "Hypnose", secs = 170),
                hit("You're My Angel", "Styles & Breeze", "orig", 315), hit("You're My Angel (Hypnose Remix Edit)", "Styles & Breeze", "remix", 171),
            ),
        )
        // A length alone doesn't make an unrelated song likelier than the artist's others.
        assertEquals("same artist" to false, pick(song("Friends Die", "F1guss", secs = 205), hit("Burn", "F1guss", "same artist", 218), hit("Stolen", "ABress", "same length", 205)))
    }

    @Test
    fun bracketedTitlesAndGroups() {
        assertEquals("sittinonthedockofthebay", ImportMatch.baseTitle("(Sittin' On) the Dock of the Bay"))
        assertEquals("loveislikeaheatwave", ImportMatch.baseTitle("(Love Is Like A) Heat Wave (Mono) - 2005 Remaster"))
        assertEquals("respect", ImportMatch.baseTitle("Respect (Mono)"))
        assertTrue(sure(hit("I Left My Heart in San Francisco", "Tony Bennett"), song("(I Left My Heart) In San Francisco", "Tony Bennett")))
        assertTrue(sure(hit("Wonderful World", "Sam Cooke"), song("(What A) Wonderful World", "Sam Cooke")))
        assertTrue(sure(hit("Who's Lovin' You", "Jackson 5"), song("Who's Lovin' You", "The Jackson 5")))
        assertTrue(sure(hit("The Tracks of My Tears", "The Miracles"), song("The Tracks Of My Tears", "Smokey Robinson & The Miracles")))
        assertTrue(sure(hit("A Natural Woman", "Aretha Frankiln"), song("A Natural Woman", "Aretha Franklin")))
        // Someone else whose name is in the group's isn't the group.
        assertFalse(sure(hit("Black Magic Woman", "Madeaux"), song("Black Magic Woman", "Santana")))
        assertFalse(sure(hit("Found a Way", "Drake"), song("Found a Way", "Drake Bell")))
    }

    @Test
    fun nearTitles() {
        assertTrue(ImportMatch.similar("masquenada", "maisquenada"))
        assertFalse(ImportMatch.similar("loveme", "loveyou"))
        assertFalse(ImportMatch.similar("numb", "numa"))
    }

    @Test
    fun plainQueries() {
        assertEquals("GO The Kid LAROI", ImportMatch.queries(song("GO (feat. Juice WRLD)", "The Kid LAROI", "Juice WRLD"))[0])
        assertEquals("Drunk And Nasty Pi'erre Bourne", ImportMatch.queries(song("Drunk And Nasty (feat. Sharc)", "Pi'erre Bourne", "Sharc"))[0])
        assertEquals(listOf("Numb Linkin Park"), ImportMatch.queries(song("Numb", "Linkin Park")))
        assertEquals("Wonderwall", ImportMatch.plainTitle("Wonderwall - Remastered"))
        assertEquals("(What's the Story) Morning Glory?", ImportMatch.plainTitle("(What's the Story) Morning Glory?"))
        assertEquals(listOf("Hallo"), ImportMatch.queries(song("Hallo")))
    }
}
