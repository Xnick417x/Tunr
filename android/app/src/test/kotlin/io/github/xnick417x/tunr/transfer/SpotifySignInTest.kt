package io.github.xnick417x.tunr.transfer

import kotlinx.coroutines.runBlocking
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFalse
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

// Secrets kept in memory.
internal class SpotifyVault(vararg given: Pair<String, String>) : Credentials {
    val all = given.associate { it.first to it.second.toByteArray() }.toMutableMap()
    var full = false
    var unreadable = false
    var reads = 0

    override fun get(name: String): Stored<ByteArray> {
        reads++
        return if (unreadable) Stored.Unreadable else all[name]?.let { Stored.Found(it) } ?: Stored.None
    }

    override fun set(name: String, secret: ByteArray): Boolean {
        if (!full) all[name] = secret
        return !full
    }

    override fun delete(name: String) {
        all.remove(name)
    }

    val spotify: String? get() = all["spotify"]?.let { String(it) }
}

class SpotifySignInTest {
    private fun signIn(vault: SpotifyVault) = SpotifySignIn(vault, emptyList())

    @Test
    fun whatIsKeptIsReadOnce() = runBlocking<Unit> {
        val vault = SpotifyVault("spotify" to "made-up")
        val s = signIn(vault)
        assertEquals(0, vault.reads)
        assertEquals(SpotifySignIn.State.Loading, s.state.value)
        s.load()
        s.load()
        assertEquals(SpotifySignIn.State.SignedIn, s.state.value)
        assertEquals("made-up", s.cookie())
        assertEquals(1, vault.reads)
        val none = signIn(SpotifyVault())
        none.load()
        assertEquals(SpotifySignIn.State.SignedOut, none.state.value)
        assertNull(none.cookie())
    }

    @Test
    fun oneThatCantBeReadCountsAsSignedOutAndIsLeftAlone() = runBlocking<Unit> {
        val vault = SpotifyVault("spotify" to "made-up").apply { unreadable = true }
        val s = signIn(vault)
        s.load()
        assertEquals(SpotifySignIn.State.SignedOut, s.state.value)
        assertEquals("made-up", vault.spotify)
        // A new one takes its place all the same.
        assertTrue(s.signIn("newer"))
        assertEquals("newer", s.cookie())
        assertEquals(SpotifySignIn.State.SignedIn, s.state.value)
        assertEquals("newer", vault.spotify)
    }

    @Test
    fun aSignInIsKeptAndForgottenAgain() = runBlocking<Unit> {
        val vault = SpotifyVault()
        val s = signIn(vault)
        assertTrue(s.signIn("made-up"))
        assertEquals(SpotifySignIn.State.SignedIn, s.state.value)
        assertEquals("made-up", vault.spotify)
        s.signOut()
        assertEquals(SpotifySignIn.State.SignedOut, s.state.value)
        assertNull(vault.spotify)
        s.load()
        assertNull(s.cookie())
    }

    @Test
    fun oneThatCantBeSavedWorksUntilTheAppIsClosed() = runBlocking<Unit> {
        val vault = SpotifyVault("spotify" to "older").apply { full = true }
        val s = signIn(vault)
        assertFalse(s.signIn("newer"))
        assertEquals("newer", s.cookie())
        assertEquals(SpotifySignIn.State.SignedIn, s.state.value)
        // The older one, maybe somebody else's, doesn't come back.
        assertNull(vault.spotify)
    }

    @Test
    fun whatNoCookieCanHaveIsNotTaken() = runBlocking<Unit> {
        val vault = SpotifyVault("spotify" to "made-up")
        val s = signIn(vault)
        for (bad in listOf("", "a b", "a;b", "a,b", "a\"b", "a\nb", "a\u0000", "\u00e9")) assertFalse(s.signIn(bad), bad)
        assertEquals("made-up", s.cookie())
        assertEquals("made-up", vault.spotify)
    }

    @Test
    fun aRefusalOnlyEndsTheSignInItIsAbout() = runBlocking<Unit> {
        val vault = SpotifyVault("spotify" to "older")
        val s = signIn(vault)
        assertEquals("older", s.cookie())
        s.signIn("newer")
        s.refused("older")
        assertEquals("newer", s.cookie())
        assertEquals("newer", vault.spotify)
        s.refused("newer")
        assertNull(s.cookie())
        assertNull(vault.spotify)
        assertEquals(SpotifySignIn.State.SignedOut, s.state.value)
    }

    @Test
    fun itDoesNotSayWhatItKeeps() = runBlocking<Unit> {
        val s = signIn(SpotifyVault())
        s.signIn("made-up")
        assertFalse("made-up" in s.toString())
    }
}
