package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.Credentials
import io.github.xnick417x.tunr.transfer.readUntilKnown

import android.util.Log
import io.github.xnick417x.tunr.data.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

// Who scrobbles go to, for Settings › Last.fm and ListenBrainz.
data class ScrobbleState(
    // Whether this build has a Last.fm API key at all.
    val lastFmAvailable: Boolean = false,
    val lastFmUser: String? = null,
    val listenBrainzUser: String? = null,
    // The server listens go to, when it is not ListenBrainz itself.
    val listenBrainzServer: String? = null,
)

// Sends what plays to Last.fm and ListenBrainz, as the desktop app does (`ui/integrations.rs`): "now playing" when a song starts, and the play once half of it or 4 minutes were heard.
class Scrobbler(http: OkHttpClient, dir: () -> File, vault: Credentials, version: String, lastFmApi: Pair<String, String>?, private val trouble: (String, String) -> Unit = { _, _ -> }) {
    private val lastFm = LastFm(http, dir, vault, lastFmApi)
    private val listenBrainz = ListenBrainz(http, dir, vault, version)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tracker = ScrobbleTracker()
    private val loaded = CompletableDeferred<Unit>()
    private val reading = Mutex()
    private var read = false

    private val _state = MutableStateFlow(ScrobbleState(lastFmAvailable = lastFm.available))
    val state: StateFlow<ScrobbleState> = _state.asStateFlow()

    init {
        scope.launch {
            try {
                load()
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    // Reads the saved sign-ins, a few times when the Keystore fails.
    private suspend fun load() = reading.withLock {
        if (read) return@withLock
        read = readUntilKnown {
            val both = listOf(lastFm.load(), listenBrainz.load()).all { it }
            publish()
            both
        }
    }

    // Tries the saved sign-ins again, if one could not be read (not while the first read is still at it).
    fun retry() {
        if (loaded.isCompleted) scope.launch { load() }
    }

    private fun publish() {
        _state.value = ScrobbleState(lastFm.available, lastFm.user(), listenBrainz.user(), listenBrainz.server())
        // The app keeps this and says so: the service ended the sign-in, or takes no plays.
        if (lastFm.takeRevoked()) trouble(LASTFM, LOST)
        if (listenBrainz.takeRevoked()) trouble(LISTENBRAINZ, LOST) else listenBrainz.held?.let { trouble(LISTENBRAINZ, if (it) HELD else "") }
    }

    // Called (on the main thread) about once a second while a song really plays. play counts the plays: a new number for every song that starts.
    fun tick(play: Long, track: Track, positionMs: Long, durationMs: Long, speed: Float, nowSec: Long = System.currentTimeMillis() / 1000) {
        val s = _state.value
        val step = synchronized(tracker) { tracker.tick(play, ScrobbleRule.due(durationMs, positionMs)) }
        if (step == ScrobbleTracker.Step.None || (s.lastFmUser == null && s.listenBrainzUser == null)) return
        val first = track.artists.firstOrNull()?.name.orEmpty()
        val all = track.artists.joinToString(", ") { it.name }
        // Nothing to file a play under.
        if (first.isBlank()) return
        val seconds = (durationMs / 1000).toInt().takeIf { it > 0 }
        val at = ScrobbleRule.startedAt(nowSec, positionMs, speed)
        val scrobble = Scrobble(first, track.title, track.album?.name, seconds, at)
        val listen = Listen(all, track.title, track.album?.name, seconds, at, track.id)
        scope.launch {
            try {
                coroutineScope {
                    if (step == ScrobbleTracker.Step.NowPlaying) {
                        if (s.lastFmUser != null) launch { lastFm.nowPlaying(scrobble) }
                        if (s.listenBrainzUser != null) launch { listenBrainz.nowPlaying(listen) }
                    } else {
                        if (s.lastFmUser != null) launch { lastFm.scrobble(scrobble) }
                        if (s.listenBrainzUser != null) launch { listenBrainz.submit(listen) }
                    }
                }
            } finally {
                // A revoked sign-in shows as signed out at once.
                publish()
            }
        }
    }

    // Signs in to Last.fm: open gets the page to allow the app on.
    suspend fun connectLastFm(open: (String) -> Unit): String = withContext(Dispatchers.IO) {
        loaded.await()
        val name = lastFm.signIn(open)
        Log.i(TAG, "Last.fm connected")
        trouble(LASTFM, "")
        synchronized(tracker) { tracker.reset() }
        publish()
        name
    }

    suspend fun disconnectLastFm() = withContext(Dispatchers.IO) {
        loaded.await()
        lastFm.signOut()
        trouble(LASTFM, "")
        publish()
    }

    // Checks the token (with server, empty for ListenBrainz itself) and signs in.
    suspend fun connectListenBrainz(token: String, server: String): String = withContext(Dispatchers.IO) {
        loaded.await()
        val name = listenBrainz.connect(token, server)
        Log.i(TAG, "ListenBrainz connected")
        trouble(LISTENBRAINZ, "")
        synchronized(tracker) { tracker.reset() }
        publish()
        name
    }

    suspend fun disconnectListenBrainz() = withContext(Dispatchers.IO) {
        loaded.await()
        listenBrainz.signOut()
        trouble(LISTENBRAINZ, "")
        publish()
    }

    companion object {
        const val LASTFM = "Last.fm"
        const val LISTENBRAINZ = "ListenBrainz"
        const val LOST = "lost"
        const val HELD = "held"
        private const val TAG = "Tunr"
    }
}
