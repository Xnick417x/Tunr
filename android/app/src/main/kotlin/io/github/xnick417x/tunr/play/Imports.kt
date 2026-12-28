package io.github.xnick417x.tunr.play

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Safe
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.transfer.ApiError
import io.github.xnick417x.tunr.transfer.Credentials
import io.github.xnick417x.tunr.transfer.ImportError
import io.github.xnick417x.tunr.transfer.ImportProblem
import io.github.xnick417x.tunr.transfer.Importer
import io.github.xnick417x.tunr.transfer.NotSignedIn
import io.github.xnick417x.tunr.transfer.PlaylistMaker
import io.github.xnick417x.tunr.transfer.SongSearch
import io.github.xnick417x.tunr.transfer.SpotifyAccount
import io.github.xnick417x.tunr.transfer.SpotifyPlaylist
import io.github.xnick417x.tunr.transfer.SpotifySignIn
import io.github.xnick417x.tunr.transfer.Stored
import io.github.xnick417x.tunr.ui.Loads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.IOException

// Playlists from other services: Aeri's importer, with Tunr's engine to search and to make the playlists.
object Imports {
    // Whether the app is on the screen: searching waits while it's away and nothing plays.
    var shown by mutableStateOf(false)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val spotify = SpotifySignIn(SignIns)
    val importer by lazy {
        Importer(
            file = { App.folder("import.jsonl") },
            search = Songs,
            spotify = { SpotifyPlaylist(Fetch.http).read(it) },
            library = SpotifyAccount(Fetch.http, spotify),
            maker = Account,
            awake = snapshotFlow { shown || Playback.playing },
            scope = scope,
        ).also { i -> scope.launch { i.stops.collect { Loads.drop("library/saved_playlists") } } }
    }

    fun signIn(cookie: String) = scope.launch {
        spotify.signIn(cookie)
        if (spotify.state.value == SpotifySignIn.State.SignedIn) importer.signedIn()
    }

    fun signOut() = scope.launch {
        spotify.signOut()
        importer.signedOut()
    }

    fun read(at: Uri) {
        val files = App.files()
        importer.readFile({
            files.query(at, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: at.lastPathSegment.orEmpty()
        }) { files.openInputStream(at) ?: throw IOException("nothing there") }
    }
}

private suspend fun <T> asked(run: suspend () -> T): T = try {
    run()
} catch (e: EngineError) {
    throw when {
        e.offline -> IOException("offline", e)
        e.signIn -> NotSignedIn()
        else -> ApiError(Regex("HTTP (?:status )?\\D{0,20}(\\d{3})").find(e.raw)?.groupValues?.get(1)?.toInt() ?: 500, e.raw)
    }
}

private object Songs : SongSearch {
    override val signedIn get() = Prefs.signedIn

    // These searches stay out of the account's search history.
    override suspend fun songs(query: String, asAccount: Boolean): List<Track> = asked { Engine.ask<TrackPage>("search_tracks", "query" to query, "quiet" to !asAccount).tracks }

    override suspend fun videos(query: String): List<Track> = asked { Engine.ask<TrackPage>("search_tracks", "query" to query, "quiet" to true, "videos" to true).tracks }

    override suspend fun byId(ids: List<String>): List<Track> = coroutineScope {
        val few = Semaphore(4)
        ids.map { id -> async { few.withPermit { asked { Engine.ask<Track?>("song", "id" to id) } } } }.awaitAll().filterNotNull()
    }
}

private object Account : PlaylistMaker {
    override val account get() = if (Prefs.signedIn) Prefs.accountName else null

    override suspend fun create(name: String, ids: List<String>): String = asked { Engine.ask("create_playlist", "title" to name.trim().take(150).ifEmpty { App.text(R.string.import_title) }, "ids" to ids) }

    override suspend fun add(id: String, ids: List<String>) {
        asked { Engine.call("add_to_playlist", "playlist" to id, "ids" to ids, "duplicates" to "skip") }
    }

    override suspend fun onPhone(name: String, tracks: List<Track>): String = throw ImportError(ImportProblem.Account)
}

// Sign-ins to other services, each in a file of its own that only this phone can read.
object SignIns : Credentials {
    private fun at(name: String): File = App.folder("sign-ins").apply { mkdirs() }.resolve(name)

    override fun get(name: String): Stored<ByteArray> {
        val f = at(name)
        if (!f.isFile) return Stored.None
        return runCatching { Safe.unseal(f.readBytes()) }.getOrNull()?.let { Stored.Found(it) } ?: Stored.Unreadable
    }

    override fun set(name: String, secret: ByteArray): Boolean = runCatching { at(name).writeBytes(Safe.seal(secret) ?: return false) }.isSuccess

    override fun delete(name: String) {
        at(name).delete()
    }
}
