package io.github.xnick417x.tunr.transfer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// The sign-in to Spotify: the value of the one cookie its web player knows an account by, kept in kept and nowhere else.
class SpotifySignIn internal constructor(private val kept: Credentials, private val waits: List<Long>) {
    constructor(kept: Credentials) : this(kept, READ_AGAIN_MS)

    enum class State { Loading, SignedOut, SignedIn }

    // One thing at a time, the disk included: whatever comes later finds the sign-in as it is by then.
    private val lock = Mutex()
    private var cookie: String? = null
    private var looked = false

    private val _state = MutableStateFlow(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    // Reads what is kept, once; later calls return at once.
    suspend fun load() = lock.withLock { look() }

    // Takes the value of sp_dc.
    suspend fun signIn(cookie: String): Boolean {
        if (cookie.isEmpty() || !cookie.all { inCookie(it) }) return false
        return lock.withLock {
            now(cookie)
            // An older one must not come back in its place.
            onDisk { kept.set(NAME, cookie.toByteArray()).also { saved -> if (!saved) kept.delete(NAME) } }
        }
    }

    suspend fun signOut() = lock.withLock { forget() }

    internal suspend fun cookie(): String? = lock.withLock {
        look()
        cookie
    }

    // Spotify refused cookie: forgotten, unless there is a newer one.
    internal suspend fun refused(cookie: String) = lock.withLock { if (cookie == this.cookie) forget() }

    private suspend fun look() {
        if (looked) return
        var found: String? = null
        withContext(Dispatchers.IO) {
            readUntilKnown(waits) {
                val r = kept.get(NAME)
                if (r is Stored.Found) found = String(r.value)
                r != Stored.Unreadable
            }
        }
        now(found)
    }

    private suspend fun forget() {
        now(null)
        onDisk { kept.delete(NAME) }
    }

    private fun now(cookie: String?) {
        this.cookie = cookie
        looked = true
        _state.value = if (cookie == null) State.SignedOut else State.SignedIn
    }

    // Begun, it is done: what is in memory and what is on the disk stay the same.
    private suspend fun <T> onDisk(what: () -> T): T = withContext(NonCancellable + Dispatchers.IO) { what() }

    private companion object {
        const val NAME = "spotify"

        fun inCookie(c: Char): Boolean = c in '!'..'~' && c !in "\"',;\\"
    }
}
