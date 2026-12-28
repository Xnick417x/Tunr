package io.github.xnick417x.tunr.sources

import org.junit.Test

// Which of a source's tracks are taken for a song.
class SourceMatchTest {
    // How near a track is to the song, or null when it isn't the song.
    private fun accepts(want: SourceSong, title: String, artist: String, duration: Int?): Int? = judge(want, title, artist, duration).takeIf { it.miss == null }?.fit

    private fun miss(want: SourceSong, title: String, artist: String, duration: Int?): Miss? = judge(want, title, artist, duration).miss

    // Whether a source's track is taken for the song wanted, both four minutes long.
    private fun taken(title: String, by: List<String>, gotTitle: String, gotBy: String): Boolean = accepts(SourceSong(title, by, 240), gotTitle, gotBy, 240) != null

    private fun taken(title: String, by: String, gotTitle: String, gotBy: String): Boolean = taken(title, listOf(by), gotTitle, gotBy)

    private fun titles(want: String, got: String): Boolean = taken(want, "New Order", got, "New Order")

    private fun artist(want: String, got: String): Boolean = taken("Blue Monday", want, "Blue Monday", got)

    @Test fun onlyTheSameRecordingMatches() {
        val want = SourceSong("Blue Monday", listOf("New Order"), 447)
        fun has(title: String, artist: String, secs: Int?) = accepts(want, title, artist, secs) != null
        assertTrue(has("Blue Monday", "New Order", 448))
        assertTrue(has("Blue Monday (2016 Remaster)", "New Order", 450))
        assertTrue(has("blue monday", "NEW ORDER, Someone Else", 444))
        // Another take, someone else's, another length.
        assertFalse(has("Blue Monday (Live)", "New Order", 447))
        assertFalse(has("Blue Monday - Instrumental", "New Order", 447))
        assertFalse(has("Blue Monday", "Orgy", 447))
        assertFalse(has("Blue Monday", "", 447))
        assertFalse(has("Blue Monday", "New Order", 457))
        assertFalse(has("Blue Monday '88", "New Order", 447))
        assertFalse(has("True Faith", "New Order", 447))
        // No length given: the title and the artist exactly, or nothing.
        assertTrue(has("Blue Monday", "New Order", null))
        assertFalse(has("Blue Mondays", "New Order", null))
        assertFalse(has("Blue Monday", "New Order & Friends", null))
        assertFalse(has("Blue Monday (Live)", "New Order", null))
        // The length isn't known here: what the source says has to be a song's length, not a preview's.
        val unknown = want.copy(duration = null)
        assertNotNull(accepts(unknown, "Blue Monday", "New Order", 448))
        assertNull(accepts(unknown, "Blue Mondays", "New Order", 448))
        assertNotNull(accepts(unknown, "Blue Monday", "New Order", 60))
        assertNull(accepts(unknown, "Blue Monday", "New Order", 59))
        assertNull(accepts(unknown, "Blue Monday", "New Order", 30))
        // Nobody says how long it is: nothing to hold the file to, so no.
        assertNull(accepts(unknown, "Blue Monday", "New Order", null))

        // A live take wanted finds the live take, and "Alive" isn't one.
        val live = SourceSong("Around the World (Live)", listOf("Daft Punk"), 300)
        assertNotNull(accepts(live, "Around the World - Live", "Daft Punk", 301))
        assertNull(accepts(live, "Around the World", "Daft Punk", 300))
        val alive = SourceSong("Alive", listOf("Daft Punk"), 300)
        assertNotNull(accepts(alive, "Alive", "Daft Punk", 300))
        assertNull(accepts(alive, "Alive (Live)", "Daft Punk", 300))
        assertEquals(listOf("karaoke", "sped up", "version"), versions("Alive (Sped Up) [Karaoke Version]"))
        // Nobody to compare with: no.
        assertNull(accepts(SourceSong("Alive", emptyList(), 300), "Alive", "Daft Punk", 300))
    }

    @Test fun whatATitleAddsHasToBeTheSameUnlessItSaysNothing() {
        // Who else is on it, a remaster, the explicit, album, single or original one, a deluxe
        for (added in listOf(
            "(feat. Someone)", "[ft. Someone]", "(Featuring Someone & Another)", "feat. Someone", "ft. Someone Else",
            "(Remastered)", "(2016 Remaster)", "- Remastered 2011", "- 2009 Remastered Version", "(Digital Remaster)", "[2015 Digitally Remastered]",
            "(Explicit)", "[Explicit Version]", "(Album Version)", "(Original Mix)", "- Original Version", "(Single Version)", "(Deluxe Edition)", "[Deluxe]", "(Bonus Track)",
            "(Official Audio)", "[Official Music Video]", "(Official Video)", "(Lyric Video)", "(Lyrics)", "(From the Film)",
        )) {
            assertTrue(titles("Blue Monday", "Blue Monday $added"), "the source's has $added")
            assertTrue(titles("Blue Monday $added", "Blue Monday"), "the wanted one has $added")
        }
        assertTrue(titles("Blue Monday (2016 Remaster)", "Blue Monday - Remastered 2011"))
        assertTrue(titles("Blue Monday (feat. Someone) [Explicit]", "Blue Monday"))
        // Anything else says which recording it is: on one side only, it's another.
        for (added in listOf(
            "(Clean)", "(Demo)", "- Demo", "(Acapella)", "(A Cappella)", "(Reprise)", "(Re-Recorded)", "(Re-Recorded Version)", "(Somebody's Version)", "(Pt. 2)", "- Part II", "(Vol. 3)",
            "(Radio Edit)", "- Radio Edit", "(Mono)", "- Mono", "(Stereo)", "(Live)", "- Live at the Hall", "(Instrumental)", "(Someone Remix)", "- Extended Mix", "(Sped Up)", "(Acoustic)",
            "- I. Allegro con brio", "(From the Vault)", "(Interlude)", "(Edit)", "(1988)", "(Mono; 2014 Remaster)", "(Bonus Track Demo)", "(Explicit 2011)",
        )) {
            assertFalse(titles("Blue Monday", "Blue Monday $added"), "the source's has $added")
            assertFalse(titles("Blue Monday $added", "Blue Monday"), "the wanted one has $added")
        }
        // On both sides, the same however it's written; different, another.
        assertTrue(titles("Blue Monday (Demo)", "Blue Monday - Demo"))
        assertTrue(titles("Blue Monday (Radio Edit)", "Blue Monday [Radio Edit] (2016 Remaster)"))
        assertTrue(titles("Blue Monday \u2013 Live", "Blue Monday (Live)"))
        assertFalse(titles("Blue Monday (Demo)", "Blue Monday (Live)"))
        assertFalse(titles("Blue Monday (Pt. 1)", "Blue Monday (Pt. 2)"))
        assertFalse(titles("Blue Monday (Part I)", "Blue Monday (Part II)"))
        assertFalse(titles("Blue Monday (Vol. 1)", "Blue Monday (Vol. 2)"))
        assertFalse(titles("Symphony No. 5 - I. Allegro con brio", "Symphony No. 5 - II. Andante con moto"))
        assertFalse(titles("Symphony No. 5 - I. Allegro con brio", "Symphony No. 5: I. Allegro con brio"), "a movement written another way isn't guessed at")
        assertTrue(titles("Symphony No. 5 - II. Andante con moto", "Symphony No. 5 (II. Andante con moto)"))
        assertFalse(titles("Blue Monday (Someone Remix)", "Blue Monday (Another Remix)"))
        // A title that starts with brackets keeps them.
        assertTrue(titles("(Sittin' On) The Dock of the Bay", "(Sittin' On) The Dock of the Bay (2020 Remaster)"))
        assertFalse(titles("(Sittin' On) The Dock of the Bay", "The Dock of the Bay"))
    }

    @Test fun aTitleALetterOffIsAnotherTitle() {
        // No typo is let by, in a word or in a number,
        assertFalse(titles("Mas Que Nada", "Mais Que Nada"))
        assertFalse(titles("Interlud 2", "Interlude 2"))
        assertFalse(titles("Blue Monday", "Blue Mondays"))
        assertFalse(titles("Interlude 1", "Interlude 2"))
        assertFalse(titles("Interlude 2", "Interlude 12"))
        assertFalse(titles("Blue Monday II", "Blue Monday III"))
        assertFalse(titles("Blue Monday", "Blue Monday 2"))
        // but how it's written is: capitals, accents, punctuation, apostrophes, "&".
        assertTrue(titles("Interlude 2", "interlude 2"))
        assertTrue(titles("Blue Monday II", "blue monday ii"))
        assertTrue(titles("D\u00e9j\u00e0 Vu", "Deja Vu"))
        assertTrue(titles("Don't Stop Me Now", "Don\u2019t Stop Me Now") && titles("Don't Stop Me Now", "Dont Stop Me Now"))
        assertTrue(titles("Mr. Brightside", "Mr Brightside") && titles("Help!", "Help"))
        assertTrue(titles("You & Me", "You and Me"))
        // Nor does a number in what says nothing matter ("2011 Remaster").
        assertTrue(titles("Interlude 2 (2011 Remaster)", "Interlude 2 (2016 Remaster)"))
    }

    // "with Someone" is who else is on it only if the other side says they are.
    @Test fun withSomeoneCountsWhenTheOtherSideCreditsThem() {
        val one = listOf("New Order")
        // On one side only, and nobody credited: another recording.
        assertFalse(taken("Blue Monday", one, "Blue Monday (with Someone)", "New Order"))
        assertFalse(taken("Blue Monday (with Someone)", one, "Blue Monday", "New Order"))
        assertFalse(taken("Blue Monday", one, "Blue Monday (with Strings)", "New Order"))
        assertFalse(taken("Blue Monday", one, "Blue Monday - With Orchestra", "New Order"))
        // Credited by the other side, as an artist or in its title: the same.
        assertTrue(taken("Blue Monday", listOf("New Order", "Someone"), "Blue Monday (with Someone)", "New Order"))
        assertTrue(taken("Blue Monday (with Someone)", one, "Blue Monday", "New Order, Someone"))
        assertTrue(taken("Blue Monday (with Someone)", one, "Blue Monday", "New Order & Someone"))
        assertTrue(taken("Blue Monday (feat. Someone)", one, "Blue Monday (with Someone)", "New Order"))
        assertTrue(taken("Blue Monday (with Someone)", one, "Blue Monday [with Someone]", "New Order"))
        assertTrue(taken("Blue Monday (with Someone & Another)", one, "Blue Monday", "New Order, Another, Someone"))
        // All of them, not one of two; and not someone else.
        assertFalse(taken("Blue Monday (with Someone & Another)", one, "Blue Monday", "New Order, Someone"))
        assertFalse(taken("Blue Monday (with Someone)", one, "Blue Monday (with Another)", "New Order"))
        // "feat." says nothing of the recording, on either side or both.
        assertTrue(taken("Blue Monday", one, "Blue Monday (feat. Someone)", "New Order"))
        assertTrue(taken("Blue Monday (feat. Someone)", one, "Blue Monday", "New Order"))
        assertTrue(taken("Blue Monday feat. Someone", one, "Blue Monday (ft. Another)", "New Order"))
        // A title that only starts with the word isn't about who's on it.
        assertFalse(taken("Blue Monday", one, "Blue Monday (Without You)", "New Order"))
        assertEquals(listOf(Guests(true, "Someone"), Guests(false, "A & B"), null, null), listOf("with Someone", "Feat. A & B", "with", "Within").map(::guests))
    }

    private class Listed(val title: String, val by: List<String>, val gotTitle: String, val gotBy: String, val taken: Boolean)

    // Songs as YouTube Music lists them against tracks as a source may.
    @Test fun realTitlesAndArtistsAreToldApart() {
        val wrong = LISTED.filter { taken(it.title, it.by, it.gotTitle, it.gotBy) != it.taken }
            .map { "${it.title} by ${it.by} and ${it.gotTitle} by ${it.gotBy} should${if (it.taken) "" else "n't"} match" }
        assertEquals(103, LISTED.size)
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun titlesOfSymbolsAloneHaveToBeWrittenTheSame() {
        assertTrue(titles("\u00f7", "\u00f7"))
        assertTrue(titles(" + ", "+"))
        assertTrue(titles("...", "..."))
        assertFalse(titles("\u00f7", "+"))
        assertFalse(titles("...", "."))
        assertFalse(titles("!!!", "???"))
        assertFalse(titles("+", "+ (Live)"))
        assertFalse(titles("+", "Plus"))
        assertFalse(titles("", ""))
        // They compare as nothing, so what's remembered of one is kept by the title itself.
        assertEquals(norm("+"), norm("\u00f7"))
        assertNotEquals(SourceSong("+", listOf("Ed Sheeran"), 240), SourceSong("\u00f7", listOf("Ed Sheeran"), 240))
        assertNotEquals(SourceSong("T", listOf("A", "B"), null), SourceSong("T", listOf("A, B"), null))
    }

    @Test fun anArtistIsOneByAWholeName() {
        assertTrue(artist("New Order", "new order"))
        assertTrue(artist("The Beatles", "Beatles") && artist("Beatles", "The Beatles"))
        assertTrue(artist("Beyonc\u00e9", "Beyonce"))
        // A name that only holds the other isn't it.
        assertFalse(artist("Queen", "The Queen Tribute Band"))
        assertFalse(artist("The Queen Tribute Band", "Queen"))
        assertFalse(artist("Eve", "Stevie Wonder"))
        assertFalse(artist("Stevie Wonder", "Eve"))
        assertFalse(artist("Low", "Flo Rida"))
        assertFalse(artist("New Order", "New Order Tribute"))
        assertFalse(artist("New Order", "Order"))
        // One of several in the source's line, however they're listed. The wanted artist is never taken apart.
        for (line in listOf(
            "New Order, Someone", "Someone & New Order", "Someone feat. New Order", "Someone ft. New Order", "Someone x New Order", "Someone X New Order", "Someone and New Order", "Someone/New Order",
            "Someone / New Order & Another", "Someone; New Order", "Someone with New Order", "Someone vs. New Order",
        )) {
            assertTrue(artist("New Order", line), line)
            assertFalse(artist(line, "New Order"), line)
            assertTrue(artist(line, line), line)
            assertFalse(artist("Orgy", line), line)
        }
        assertFalse(artist("Earth, Wind & Fire", "Earth") || artist("Earth, Wind & Fire", "Wind") || artist("Earth, Wind & Fire", "Fire"))
        assertTrue(artist("Earth, Wind & Fire", "Earth, Wind & Fire") && artist("Earth, Wind & Fire", "Earth Wind and Fire"))
        assertFalse(artist("Tyler, The Creator", "Tyler"))
        // But for two joined by "&", the first of them, which the source's line starts with.
        assertTrue(artist("CA7RIEL & Paco Amoroso", "CA7RIEL") && artist("CA7RIEL & Paco Amoroso", "CA7RIEL, Paco Amoroso") && artist("Simon & Garfunkel", "Simon"))
        assertFalse(artist("CA7RIEL & Paco Amoroso", "Paco Amoroso") || artist("CA7RIEL & Paco Amoroso", "Someone, CA7RIEL") || artist("Simon & Garfunkel", "Simone"))
        assertFalse(artist("Earth, Wind & Fire", "Someone, Earth") || artist("Earth, Wind & Fire", "Earth, Wind"))
        assertFalse(artist("Iron and Wine", "Iron") || artist("Florence and the Machine", "Florence") || artist("AC/DC", "AC"))
        assertTrue(artist("Tyler, The Creator", "Tyler, the Creator") && artist("Tyler, The Creator", "Tyler The Creator"))
        // A name with what lines are joined with in it is found in a line of several, whole.
        assertTrue(artist("Tyler, The Creator", "Someone, Tyler, The Creator & Another") && artist("Someone", "Someone, Tyler, The Creator & Another"))
        assertTrue(artist("Macklemore & Ryan Lewis", "Macklemore & Ryan Lewis, Ray Dalton") && artist("Ray Dalton", "Macklemore & Ryan Lewis, Ray Dalton"))
        assertTrue(artist("Earth, Wind & Fire", "Earth, Wind & Fire, The Emotions") && artist("The Emotions", "Earth, Wind & Fire, The Emotions"))
        assertTrue(artist("Florence + the Machine", "Calvin Harris, Florence + The Machine"))
        // "The" after a comma starts a name as often as it's in the middle of one.
        assertTrue(artist("The Weeknd", "Ariana Grande, The Weeknd") && artist("Ariana Grande", "Ariana Grande, The Weeknd"))
        assertTrue(artist("The Chainsmokers", "Coldplay, The Chainsmokers") && artist("Coldplay", "Coldplay, The Chainsmokers"))
        // A name that ends in what lines are joined with isn't cut there.
        assertTrue(!artist("Lil Nas", "Lil Nas X") && artist("Lil Nas X", "Lil Nas X"))
        assertTrue(artist("Lil Nas X", "Lil Nas X & Billy Ray Cyrus") && artist("Billy Ray Cyrus", "Lil Nas X & Billy Ray Cyrus"))
        assertTrue(artist("Lil Nas X", "Lil Nas X x Someone") && artist("Someone", "Lil Nas X x Someone") && artist("Lil Nas X", "Someone x Lil Nas X, Another"))
        // Never from the middle of a word, or of a name between two joins.
        assertFalse(artist("Nas", "Lil Nas X & Billy Ray Cyrus") || artist("Ryan", "Macklemore & Ryan Lewis, Ray Dalton") || artist("Order", "New Order, Someone"))
        assertEquals(listOf("lilnas", "billyraycyrus", "band"), split("Lil Nas X & Billy Ray Cyrus, The Band"))
        assertEquals(listOf("a", "b"), split("A x and B"))
        // What can't be told: a source's line that lists names can't be told from one name written with the same marks.
        assertTrue(artist("Earth", "Earth, Wind & Fire") && artist("Tyler", "Tyler, The Creator"))
        // A line of a great many names is read as far as its first two dozen joins.
        assertTrue(artist("New Order", "New Order" + ", Someone".repeat(200)))
        // Nor is a name the cap on a line's length cuts short taken for another's.
        val long = "New Order, ${"x".repeat(982)}, Queensryche"
        assertTrue(long.take(1000).endsWith(", Queen"))
        assertTrue(artist("New Order", long) && !artist("Queen", long))
        // A name with one of those in it is still itself, as a whole.
        assertTrue(artist("Simon & Garfunkel", "Simon and Garfunkel"))
        assertTrue(artist("AC/DC", "ac/dc") && artist("AC/DC", "ACDC"))
        assertTrue(artist("Florence + the Machine", "Florence + The Machine"))
        assertFalse(artist("Simon & Garfunkel", "Paul Simon"))
        // Names of symbols alone, by how they're written.
        assertTrue(artist("!!!", "!!!") && !artist("!!!", "???"))
        // The wanted song's other artists count too.
        val want = SourceSong("Blue Monday", listOf("Someone", "New Order"), 240)
        assertNotNull(accepts(want, "Blue Monday", "New Order", 240))
        assertNull(accepts(want, "Blue Monday", "Orgy", 240))
    }

    // A song from a film, show or game says so on one side and not the other; and YouTube Music may have its two artists as one name.
    @Test fun aSoundtracksSongIsTheSongHoweverItsListed() {
        val guests = listOf("CA7RIEL & Paco Amoroso", "PinkPantheress", "Fred again..", "Etienne De Cr\u00e9cy")
        for ((title, by) in listOf(
            "Sexy Magic (from GTAVI: The Album) (feat. Grand Theft Auto VI)" to guests,
            "Sexy Magic (from GTAVI: The Album)" to listOf("CA7RIEL & Paco Amoroso"),
            "Sexy Magic (from GTAVI: The Album)" to listOf("CA7RIEL", "Paco Amoroso"),
        )) {
            val want = SourceSong(title, by, 196)
            assertEquals("Sexy Magic", searched(title))
            for (got in listOf("Sexy Magic", "Sexy Magic (from GTAVI: The Album)", "Sexy Magic - From GTAVI: The Album", "Sexy Magic - From \"GTAVI\"", "Sexy Magic (feat. PinkPantheress)")) {
                for (artist in listOf("CA7RIEL & Paco Amoroso", "CA7RIEL, Paco Amoroso", "CA7RIEL", "CA7RIEL & Paco Amoroso, PinkPantheress, Fred again.. & Etienne De Cr\u00e9cy")) {
                    assertNotNull(accepts(want, got, artist, 195), "$got by $artist")
                }
            }
            for (got in listOf("Sexy Magic (Live)", "Sexy Magic (Instrumental)", "Sexy Magic (Sped Up)", "Sexy Magic (Remix)", "Sexy")) {
                assertEquals(Miss.Title, miss(want, got, "CA7RIEL & Paco Amoroso", 196), got)
            }
            assertEquals(Miss.Artist, miss(want, "Sexy Magic", "Someone", 196))
        }
        val magic = SourceSong("Sexy Magic (from GTAVI: The Album) (feat. Grand Theft Auto VI)", guests, 196)
        assertEquals(Miss.Artist, miss(magic, "Sexy Magic", "CA7RIEL", 191), "the first of one name takes a nearer length")
        for (from in listOf(
            "(From \"Frozen\")", "- From \"Frozen\"", "(From \u201cFrozen\u201d)", "(From \"Frozen\" Soundtrack)", "(From \"Frozen\"/Soundtrack Version)", "[From The Motion Picture \"Frozen\"]",
            "- From the Motion Picture Frozen", "(From the Film)", "(From the Original Soundtrack Frozen)", "(From Frozen: The Album)", "(from GTAVI: Original Motion Picture Soundtrack)",
        )) {
            val with = "Let It Go $from"
            assertTrue(taken("Let It Go", "Someone", with, "Someone"), "the source's has $from")
            assertTrue(taken(with, "Someone", "Let It Go", "Someone"), "the wanted one has $from")
            assertTrue(taken(with, "Someone", with, "Someone"), "both have $from")
            // On one side alone it takes a length that near, known on both.
            fun want(duration: Int?) = SourceSong("Let It Go", listOf("Someone"), duration)
            assertEquals(Miss.Length, miss(want(240), with, "Someone", 244), from)
            assertNull(miss(want(240), "Let It Go", "Someone", 244))
            assertEquals(Miss.Length, miss(want(null), with, "Someone", 240), from)
            assertEquals(Miss.Length, miss(want(240), with, "Someone", null), from)
        }
        for (other in listOf(
            "(From The Ed Sullivan Show)", "(From The Tonight Show Starring Jimmy Fallon)", "(From the BBC Radio Show)", "(From \"Tiny Desk\")", "(From \"The Vault\")", "(\"From The Vault\")",
            "(From \"Frozen\" / Remixed)", "(From \"Frozen\" / A Cappella)", "(From \"Frozen\" / Re-Recorded)", "(From \"Frozen\" / Extended)", "(From \"Frozen\" / Spanish)", "(From \"Frozen\" / Nightcore)",
            "(From \"Star Wars\" / Pt. 2)", "(From '99)", "(From the '70s)", "(From \"Frozen\" / Instrumental)", "(From \"Frozen\" / Film Version)", "(From \"Frozen\") [Karaoke Version]", "(From \"Frozen)",
            "(From \"Live Lounge\")", "(From \"MTV Unplugged\")", "(From \"The Late Show\")", "(From \"Abbey Road Sessions\")", "(From the Motion Picture Frozen / Spanish)", "(From the Film Version)",
            "(From \"Fearless Taylor's Version\")", "(From Fearless Taylor's Version: The Album)", "(From \"Triple J Like A Version\")", "(From \"Frozen Spanish Version\")",
            "(From the Motion Picture Frozen, Spanish)", "(From the Motion Picture Frozen Clean)", "(From the Film Frozen Pt. 2)", "(From the Soundtrack Sing-Along)", "(From the Movie Score)", "(From the Film Frozen: Cast Recording)",
            "(From the Alternate Soundtrack)", "(From \"Later with Jools Holland\")", "(From \"KEXP\")",
            "(From the Vault)", "- From THE FIRST TAKE", "- From \"THE FIRST TAKE\"", "(From the Live Album)", "(Live From \"Frozen\")", "- movie ver.", "(Movie Version)", "(From)", "(From Frozen)",
        )) {
            assertFalse(taken("Let It Go", "Someone", "Let It Go $other", "Someone"), "the source's has $other")
            assertFalse(taken("Let It Go $other", "Someone", "Let It Go", "Someone"), "the wanted one has $other")
        }
        // Both name one: the same, however it's written, or it's another film's song.
        fun both(a: String, b: String) = taken("Main Title $a", "Someone", "Main Title $b", "Someone")
        assertFalse(both("(From \"Star Wars\")", "(From \"Superman\")"))
        assertFalse(both("(From Star Wars: The Album)", "- From the Motion Picture Superman"))
        assertTrue(both("(from GTAVI: The Album)", "- From \"GTAVI\"") && both("(From \"Star Wars\" Soundtrack)", "(From the Motion Picture \"Star Wars\")"))
        assertTrue(both("(From the Film)", "(From \"Star Wars\")"))
    }

    // "Artist - Title", as a source may title a track, is the title.
    @Test fun aTitleAfterItsArtistIsTheTitle() {
        assertTrue(titles("Blue Monday", "New Order - Blue Monday"))
        assertTrue(titles("Blue Monday", "New Order \u2013 Blue Monday (Official Video)"))
        assertTrue(titles("Blue Monday (Live)", "New Order - Blue Monday - Live"))
        assertFalse(titles("Blue Monday", "New Order - Blue Monday (Live)"))
        assertFalse(titles("Blue Monday", "Orgy - Blue Monday"))
        assertFalse(titles("Blue Monday", "New Order - True Faith"))
        // A song named for its artist still is.
        assertTrue(titles("New Order", "New Order - 2016 Remaster") && !titles("New Order", "New Order - Live"))
    }

    // The same recording on another release is a few seconds longer or shorter; another cut, or a preview, is further off.
    @Test fun aTracksLengthIsTheSongsGiveOrTakeFiveSeconds() {
        val want = SourceSong("September", listOf("Earth, Wind & Fire"), 218)
        for ((secs, fit) in listOf(213 to 0, 214 to 1, 218 to 5, 223 to 0)) assertEquals(Verdict(fit), judge(want, "September", "Earth, Wind & Fire", secs))
        for (secs in listOf(30, 60, 144, 212, 224, 235, 429)) assertEquals(Miss.Length, miss(want, "September", "Earth, Wind & Fire", secs))
    }

    // Told by its length and its names, as sources write them: who else is on it in the artist line, and a title's own brackets.
    @Test fun aTrackFoundByOneLineIsToldFromTheOthers() {
        val world = SourceSong("Lost In The World", listOf("Kanye West"), 257)
        assertEquals(Verdict(NEAR), judge(world, "Lost In The World", "Kanye West, Bon Iver", 257))
        assertEquals(Miss.Artist, miss(world, "Lost In The World", "Bon Iver", 257))
        val tour = SourceSong("World Tour (Aquafina)", listOf("Juice WRLD"), 200)
        assertEquals(Verdict(NEAR), judge(tour, "World Tour (Aquafina)", "Juice WRLD", 200))
        assertEquals(Miss.Title, miss(tour, "World Tour", "Juice WRLD", 200))
        assertEquals(Miss.Title, miss(tour, "World Tour (Aquafina) [Live]", "Juice WRLD", 200))
        // All of its artists, however they're joined, where the source gives no length.
        val queen = SourceSong("Under Pressure", listOf("Queen", "David Bowie"), 248)
        for (line in listOf("Queen & David Bowie", "David Bowie, Queen", "Queen")) assertNotNull(accepts(queen, "Under Pressure", line, null), line)
        assertNull(accepts(queen, "Under Pressure", "Queen & Someone", null))
    }

    @Test fun aSongIsSearchedForWithoutWhatSaysNothing() {
        for ((title, asSearched) in listOf(
            "Levitating (feat. DaBaby)" to "Levitating",
            "Here Comes The Sun (Remastered 2009)" to "Here Comes The Sun",
            "Sexy Magic (from GTAVI: The Album)" to "Sexy Magic",
            "Let It Go (From \"Frozen\")" to "Let It Go",
            "Stuck with U (with Justin Bieber)" to "Stuck with U",
            // What tells the recording stays, and so does a title that's all brackets or symbols.
            "Comfortably Numb (Live)" to "Comfortably Numb Live",
            "Despacito (Remix) (feat. Justin Bieber)" to "Despacito Remix",
            "World Tour (Aquafina)" to "World Tour Aquafina",
            "Love Story (Taylor\u2019s Version)" to "Love Story Taylor\u2019s Version",
            "(Sittin' On) The Dock of the Bay" to "(Sittin' On) The Dock of the Bay",
            "\u00f7" to "\u00f7",
            "\u591c\u306b\u99c6\u3051\u308b" to "\u591c\u306b\u99c6\u3051\u308b",
        )) assertEquals(asSearched, searched(title))
    }

    // Vowel signs are letters here, in every script: without them other words would be the same.
    @Test fun wordsOfOtherScriptsAreKeptWhole() {
        assertNotEquals(norm("\u0e01\u0e34\u0e19"), norm("\u0e01\u0e31\u0e19"))
        assertNotEquals(norm("\u0926\u093f\u0932"), norm("\u0926\u0941\u0932"))
        assertFalse(titles("\u0926\u093f\u0932", "\u0926\u0941\u0932"))
        assertEquals("rude", norm("R\u016eDE"))
        assertEquals("abc1", norm("\uff21\uff22\uff23\uff11"))
    }

    private companion object {
        val LISTED = listOf(
            // Remasters, editions, who's featured: the same recording.
            Listed("Blue Monday", listOf("New Order"), "Blue Monday - 2011 Remaster", "New Order", true),
            Listed("Bohemian Rhapsody - Remastered 2011", listOf("Queen"), "Bohemian Rhapsody", "Queen", true),
            Listed("Hotel California (2013 Remaster)", listOf("Eagles"), "Hotel California", "The Eagles", true),
            Listed("Yesterday - Remastered 2009", listOf("The Beatles"), "Yesterday", "Beatles", true),
            Listed("Rock 'n' Roll Star", listOf("Oasis"), "Rock 'N' Roll Star - Remastered", "Oasis", true),
            Listed("Beat It", listOf("Michael Jackson"), "Beat It - Single Version", "Michael Jackson", true),
            Listed("Under Pressure", listOf("Queen", "David Bowie"), "Under Pressure - Remastered 2011", "Queen & David Bowie", true),
            Listed("Levitating (feat. DaBaby)", listOf("Dua Lipa"), "Levitating", "Dua Lipa", true),
            Listed("Empire State of Mind (feat. Alicia Keys)", listOf("JAY-Z"), "Empire State Of Mind", "JAY-Z, Alicia Keys", true),
            Listed("Starboy", listOf("The Weeknd", "Daft Punk"), "Starboy (feat. Daft Punk)", "The Weeknd", true),
            Listed("See You Again (feat. Kali Uchis)", listOf("Tyler, The Creator"), "See You Again", "Tyler, The Creator, Kali Uchis", true),
            Listed("Old Town Road - Remix", listOf("Lil Nas X", "Billy Ray Cyrus"), "Old Town Road (feat. Billy Ray Cyrus) [Remix]", "Lil Nas X", true),
            // "with": the same when the other side credits them, another when it doesn't.
            Listed("Stuck with U (with Justin Bieber)", listOf("Ariana Grande", "Justin Bieber"), "Stuck with U", "Ariana Grande & Justin Bieber", true),
            Listed("Stuck with U", listOf("Ariana Grande", "Justin Bieber"), "Stuck with U (with Justin Bieber)", "Ariana Grande", true),
            Listed("bad guy", listOf("Billie Eilish"), "bad guy (with Justin Bieber)", "Billie Eilish, Justin Bieber", false),
            Listed("Nothing Else Matters", listOf("Metallica"), "Nothing Else Matters (with the San Francisco Symphony)", "Metallica", false),
            // How it's written: capitals, accents, apostrophes, punctuation, "&".
            Listed("Easy On Me", listOf("Adele"), "Easy on Me", "ADELE", true),
            Listed("Se\u00f1orita", listOf("Shawn Mendes", "Camila Cabello"), "Senorita", "Shawn Mendes & Camila Cabello", true),
            Listed("Je te laisserai des mots", listOf("Patrick Watson"), "Je Te Laisserai Des Mots", "Patrick Watson", true),
            Listed("Don't Stop Believin'", listOf("Journey"), "Don\u2019t Stop Believin\u2019", "Journey", true),
            Listed("Sweet Child O' Mine", listOf("Guns N' Roses"), "Sweet Child O\u2019 Mine", "Guns N\u2019 Roses", true),
            Listed("Rock and Roll", listOf("Led Zeppelin"), "Rock & Roll", "Led Zeppelin", true),
            Listed("\"Heroes\" - 2017 Remaster", listOf("David Bowie"), "Heroes", "David Bowie", true),
            Listed("Paint It, Black", listOf("The Rolling Stones"), "Paint It Black", "Rolling Stones", true),
            Listed("HUMBLE.", listOf("Kendrick Lamar"), "Humble", "Kendrick Lamar", true),
            Listed("N.Y. State of Mind", listOf("Nas"), "NY State of Mind", "Nas", true),
            Listed("99 Problems", listOf("JAY-Z"), "99 Problems", "Jay Z", true),
            Listed("Back In Black", listOf("AC/DC"), "Back in Black", "AC/DC", true),
            Listed("Gymnop\u00e9die No. 1", listOf("Erik Satie"), "Gymnopedie No. 1", "Erik Satie", true),
            Listed("F\u00fcr Elise", listOf("Ludwig van Beethoven"), "Fur Elise", "Ludwig van Beethoven", true),
            Listed("My Heart Will Go On (Love Theme from \"Titanic\")", listOf("C\u00e9line Dion"), "My Heart Will Go On - Love Theme from \"Titanic\"", "Celine Dion", true),
            Listed("Sunflower (Spider-Man: Into the Spider-Verse)", listOf("Post Malone", "Swae Lee"), "Sunflower - Spider-Man: Into the Spider-Verse", "Post Malone, Swae Lee", true),
            // Not in Latin letters.
            Listed("\u591c\u306b\u99c6\u3051\u308b", listOf("YOASOBI"), "\u591c\u306b\u99c6\u3051\u308b", "YOASOBI", true),
            Listed("\ubd04\ub0a0", listOf("BTS"), "\ubd04\ub0a0", "BTS", true),
            Listed("\u041a\u0443\u043a\u043b\u0430 \u043a\u043e\u043b\u0434\u0443\u043d\u0430", listOf("\u041a\u043e\u0440\u043e\u043b\u044c \u0438 \u0428\u0443\u0442"), "\u041a\u0443\u043a\u043b\u0430 \u041a\u043e\u043b\u0434\u0443\u043d\u0430", "\u041a\u043e\u0440\u043e\u043b\u044c \u0438 \u0428\u0443\u0442", true),
            Listed("\u611b\u306b\u3067\u304d\u308b\u3053\u3068\u306f\u307e\u3060\u3042\u308b\u304b\u3044", listOf("RADWIMPS"), "\u611b\u306b\u3067\u304d\u308b\u3053\u3068\u306f\u307e\u3060\u3042\u308b\u304b\u3044 (Movie edit)", "RADWIMPS", false),
            Listed("\u591c\u306b\u99c6\u3051\u308b", listOf("YOASOBI"), "Yoru ni Kakeru", "YOASOBI", false), // strict: another alphabet
            Listed("\u30a2\u30a4\u30c9\u30eb", listOf("YOASOBI"), "\u30a2\u30a4\u30c9\u30eb (Idol)", "YOASOBI", false), // strict: a translation added
            Listed("Dynamite", listOf("BTS"), "Dynamite", "\ubc29\ud0c4\uc18c\ub144\ub2e8", false), // strict: the artist in another script
            // Other takes: live, edits, mixes, acoustic, mono.
            Listed("Bohemian Rhapsody", listOf("Queen"), "Bohemian Rhapsody (Live Aid)", "Queen", false),
            Listed("Smells Like Teen Spirit", listOf("Nirvana"), "Smells Like Teen Spirit (Live at Reading)", "Nirvana", false),
            Listed("Wish You Were Here", listOf("Pink Floyd"), "Wish You Were Here (Live)", "Pink Floyd", false),
            Listed("Hotel California (Live)", listOf("Eagles"), "Hotel California - Live", "Eagles", true),
            Listed("Hotel California (Live)", listOf("Eagles"), "Hotel California - Live On MTV, 1994", "Eagles", false),
            Listed("Blinding Lights", listOf("The Weeknd"), "Blinding Lights - Radio Edit", "The Weeknd", false),
            Listed("Blinding Lights (Radio Edit)", listOf("The Weeknd"), "Blinding Lights - Radio Edit", "The Weeknd", true),
            Listed("One More Time (Radio Edit)", listOf("Daft Punk"), "One More Time", "Daft Punk", false),
            Listed("Thriller", listOf("Michael Jackson"), "Thriller - 2003 Edit", "Michael Jackson", false),
            Listed("Come Together", listOf("The Beatles"), "Come Together - 2019 Mix", "The Beatles", false),
            Listed("Paint It, Black - Mono", listOf("The Rolling Stones"), "Paint It, Black", "The Rolling Stones", false),
            Listed("I Like Me Better", listOf("Lauv"), "I Like Me Better (Acoustic)", "Lauv", false),
            Listed("Chandelier", listOf("Sia"), "Chandelier (Piano Version)", "Sia", false),
            Listed("The Sound of Silence", listOf("Simon & Garfunkel"), "The Sound of Silence - Acoustic Version", "Simon and Garfunkel", false),
            Listed("Despacito - Remix", listOf("Luis Fonsi", "Daddy Yankee", "Justin Bieber"), "Despacito", "Luis Fonsi, Daddy Yankee", false),
            // Parts and movements.
            Listed("Another Brick in the Wall, Pt. 2", listOf("Pink Floyd"), "Another Brick In The Wall, Pt. 2", "Pink Floyd", true),
            Listed("Another Brick in the Wall, Pt. 2", listOf("Pink Floyd"), "Another Brick in the Wall, Pt. 1", "Pink Floyd", false),
            Listed("Shine On You Crazy Diamond (Pts. 1-5)", listOf("Pink Floyd"), "Shine On You Crazy Diamond (Pts. 6-9)", "Pink Floyd", false),
            Listed("Shine On You Crazy Diamond (Pts. 1-5)", listOf("Pink Floyd"), "Shine On You Crazy Diamond [Pts. 1-5]", "Pink Floyd", true),
            Listed("Gymnop\u00e9die No. 1", listOf("Erik Satie"), "Gymnop\u00e9die No. 3", "Erik Satie", false),
            Listed("Symphony No. 5 in C Minor, Op. 67: I. Allegro con brio", listOf("Ludwig van Beethoven", "Berliner Philharmoniker", "Herbert von Karajan"), "Symphony No. 5 in C Minor, Op. 67: I. Allegro con brio", "Berliner Philharmoniker, Herbert von Karajan", true),
            Listed("Symphony No. 5 in C Minor, Op. 67: I. Allegro con brio", listOf("Ludwig van Beethoven"), "Symphony No. 5 in C Minor, Op. 67: II. Andante con moto", "Ludwig van Beethoven", false),
            Listed("The Four Seasons, Violin Concerto in E Major, RV 269 \"Spring\": I. Allegro", listOf("Antonio Vivaldi"), "The Four Seasons, Violin Concerto in E Major, RV 269 \"Spring\": III. Allegro", "Antonio Vivaldi", false),
            Listed("Another Brick in the Wall, Pt. 2", listOf("Pink Floyd"), "Another Brick in the Wall (Part 2)", "Pink Floyd", false), // strict: a part written another way
            Listed("Shine On You Crazy Diamond (Pts. 1-5)", listOf("Pink Floyd"), "Shine On You Crazy Diamond (Parts I-V)", "Pink Floyd", false), // strict
            Listed("Clair de Lune", listOf("Claude Debussy"), "Suite bergamasque, L. 75: III. Clair de lune", "Claude Debussy", false), // strict: the work's full name
            // A letter off, a word off, a subtitle on one side only.
            Listed("Don't Stop Believin'", listOf("Journey"), "Dont Stop Believing", "Journey", false), // strict
            Listed("The Sound of Silence", listOf("Simon & Garfunkel"), "The Sounds of Silence", "Simon & Garfunkel", false), // strict
            Listed("Rock and Roll", listOf("Led Zeppelin"), "Rock 'n' Roll", "Led Zeppelin", false), // strict
            Listed("Ni**as In Paris", listOf("JAY-Z", "Kanye West"), "Niggas In Paris", "JAY-Z & Kanye West", false), // strict: censored on one side
            Listed("Sunflower", listOf("Post Malone", "Swae Lee"), "Sunflower (Spider-Man: Into the Spider-Verse)", "Post Malone, Swae Lee", false), // strict
            Listed("Shallow", listOf("Lady Gaga", "Bradley Cooper"), "Shallow (From A Star Is Born Soundtrack)", "Lady Gaga, Bradley Cooper", true),
            Listed("MONTERO (Call Me By Your Name)", listOf("Lil Nas X"), "MONTERO", "Lil Nas X", false), // strict
            Listed("Mrs. Robinson - From \"The Graduate\" Soundtrack", listOf("Simon & Garfunkel"), "Mrs. Robinson", "Simon & Garfunkel", true),
            // Artists: whole names, others beside them, and what isn't the same name.
            Listed("September", listOf("Earth, Wind & Fire"), "September", "Earth, Wind & Fire", true),
            Listed("September", listOf("Earth, Wind & Fire"), "September", "Earth Wind and Fire", true),
            Listed("September", listOf("Earth, Wind & Fire"), "September", "Earth", false),
            Listed("EARFQUAKE", listOf("Tyler, The Creator"), "EARFQUAKE", "Tyler, The Creator", true),
            Listed("EARFQUAKE", listOf("Tyler, The Creator"), "EARFQUAKE", "Tyler", false),
            Listed("EARFQUAKE", listOf("Tyler"), "EARFQUAKE", "Tyler, The Creator", true), // can't be told from a list of two
            Listed("Save Your Tears (Remix)", listOf("The Weeknd", "Ariana Grande"), "Save Your Tears - Remix", "Ariana Grande, The Weeknd", true),
            Listed("Save Your Tears (Remix)", listOf("The Weeknd"), "Save Your Tears (Remix)", "Ariana Grande, The Weeknd", true),
            Listed("Something Just Like This", listOf("The Chainsmokers", "Coldplay"), "Something Just Like This", "Coldplay, The Chainsmokers", true),
            Listed("Something Just Like This", listOf("The Chainsmokers"), "Something Just Like This", "Coldplay, The Chainsmokers", true),
            Listed("Old Town Road (Remix)", listOf("Lil Nas X"), "Old Town Road - Remix", "Lil Nas X & Billy Ray Cyrus", true),
            Listed("Old Town Road (Remix)", listOf("Billy Ray Cyrus"), "Old Town Road - Remix", "Lil Nas X & Billy Ray Cyrus", true),
            Listed("Can't Hold Us (feat. Ray Dalton)", listOf("Macklemore & Ryan Lewis"), "Can't Hold Us", "Macklemore & Ryan Lewis, Ray Dalton", true),
            Listed("Can't Hold Us (feat. Ray Dalton)", listOf("Macklemore & Ryan Lewis"), "Can't Hold Us (feat. Ray Dalton)", "Macklemore & Ryan Lewis", true),
            Listed("Can't Hold Us", listOf("Macklemore"), "Can't Hold Us", "Macklemore & Ryan Lewis, Ray Dalton", true),
            Listed("Can't Hold Us", listOf("Macklemore & Ryan Lewis"), "Can't Hold Us", "Macklemore", true),
            Listed("Can't Hold Us", listOf("Macklemore & Ryan Lewis"), "Can't Hold Us", "Ryan Lewis", false), // strict: the second of one name
            Listed("Best of My Love", listOf("The Emotions"), "Best of My Love", "Earth, Wind & Fire, The Emotions", true),
            Listed("Boogie Wonderland", listOf("Earth, Wind & Fire", "The Emotions"), "Boogie Wonderland", "Earth, Wind & Fire with The Emotions", true),
            Listed("Bohemian Rhapsody", listOf("Queen"), "Bohemian Rhapsody", "Someone & The Queen Tribute Band", false),
            Listed("Stuck with U (with Earth, Wind & Fire)", listOf("Someone"), "Stuck with U", "Someone, Earth, Wind & Fire", true),
            Listed("The Sound of Silence", listOf("Simon & Garfunkel"), "The Sound of Silence", "Simon and Garfunkel", true),
            Listed("Sicko Mode", listOf("Travis Scott"), "SICKO MODE", "Travis Scott, Drake", true),
            Listed("Leave The Door Open", listOf("Bruno Mars", "Anderson .Paak", "Silk Sonic"), "Leave the Door Open", "Silk Sonic", true),
            Listed("Die With A Smile", listOf("Lady Gaga", "Bruno Mars"), "Die With A Smile", "Lady Gaga, Bruno Mars", true),
            Listed("Blue Monday", listOf("New Order"), "Blue Monday", "Orgy", false),
            Listed("Bohemian Rhapsody", listOf("Queen"), "Bohemian Rhapsody", "The Queen Tribute Band", false),
            Listed("Mr. Blue Sky", listOf("Electric Light Orchestra"), "Mr. Blue Sky", "ELO", false), // strict: a short name
            Listed("Take Five", listOf("The Dave Brubeck Quartet"), "Take Five", "Dave Brubeck", false), // strict: the band and its leader
            Listed("Rich Girl", listOf("Daryl Hall & John Oates"), "Rich Girl", "Hall & Oates", false), // strict
        )
    }
}
