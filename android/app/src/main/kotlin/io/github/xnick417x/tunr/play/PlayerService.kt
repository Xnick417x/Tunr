package io.github.xnick417x.tunr.play

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import io.github.xnick417x.tunr.engine.EngineError
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.xnick417x.tunr.MainActivity
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.link.Computers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// Keeps the music going in the background and shows it to Android.
class PlayerService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaLibrarySession? = null
    private val catalog by lazy { Catalog(this) }

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_note) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.PLAYER, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val made = MediaLibrarySession.Builder(this, shown(), Calls()).setSessionActivity(open).setMediaButtonPreferences(buttons()).build()
        session = made
        Playback.onSwap = { if (computer == null) made.player = shown() }
        scope.launch {
            snapshotFlow { Computers.picked?.takeIf { Now.track != null } to Computers.view(Computers.picked)?.playing }.collect { (id, _) ->
                if (id == shownId) return@collect computer?.told() ?: Unit
                shownId = id
                val before = computer
                computer = id?.let(::ComputerPlayer)
                made.player = shown()
                before?.release()
            }
        }
        scope.launch { snapshotFlow { Cast.volume }.collect { (made.player as? TvPlayer)?.told() } }
        scope.launch(Dispatchers.IO) { Covers.trim(this@PlayerService) }
        scope.launch { snapshotFlow { Triple(Now.track?.let(Now::liked), Now.shuffle, Now.repeat) }.collect { made.setMediaButtonPreferences(buttons()) } }
    }

    // The computer that's picked is controlled in the phone's place.
    private var computer: ComputerPlayer? = null
    private var shownId: String? = null

    private fun shown(): Player = computer ?: if (Cast.on) TvPlayer(Playback.exo, scope) else Playback.exo

    private fun buttons(): List<CommandButton> {
        val liked = Now.track?.let(Now::liked) == true
        return listOf(
            CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(getString(if (liked) R.string.ui_unlike else R.string.ui_like))
                .setSessionCommand(SessionCommand(LIKE, Bundle.EMPTY))
                .build(),
            CommandButton.Builder(if (Now.shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
                .setDisplayName(getString(R.string.ui_shuffle))
                .setSessionCommand(SessionCommand(SHUFFLE, Bundle.EMPTY))
                .build(),
        )
    }

    override fun onGetSession(info: MediaSession.ControllerInfo) = session

    // Swiped away while paused, or when set to stop with the app.
    override fun onTaskRemoved(rootIntent: Intent?) {
        Playback.save()
        if (Prefs.stopWithApp) Playback.exo.pause()
        if (!isPlaybackOngoing) stopSelf()
    }

    override fun onDestroy() {
        Playback.save()
        Playback.onSwap = null
        scope.cancel()
        session?.release()
        session = null
        computer?.release()
        super.onDestroy()
    }

    // Only the phone itself, a car, a watch or the assistant sees the owner's music.
    private fun known(c: MediaSession.ControllerInfo) = c.isTrusted || c.packageName == packageName ||
        c.packageName in OTHERS && packageManager.getPackagesForUid(c.uid)?.contains(c.packageName) == true

    private fun <T : Any> answer(run: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> {
        val answer = SettableFuture.create<LibraryResult<T>>()
        scope.launch {
            answer.set(
                try {
                    run()
                } catch (e: EngineError) {
                    LibraryResult.ofError(SessionError(if (e.signIn) SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED else SessionError.ERROR_IO, e.message.orEmpty()))
                } catch (e: IllegalArgumentException) {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                } catch (e: NoSuchElementException) {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                },
            )
        }
        return answer
    }

    private fun page(all: List<MediaItem>, page: Int, size: Int) = ImmutableList.copyOf(all.drop((page.toLong() * size).coerceAtMost(all.size.toLong()).toInt()).take(size))

    private inner class Calls : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItem(catalog.root(), params))

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?) =
            answer { LibraryResult.ofItemList(page(catalog.children(parentId), page, pageSize), params) }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?) = answer {
            session.notifySearchResultChanged(browser, query, catalog.search(query).size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?) =
            answer { LibraryResult.ofItemList(page(catalog.search(query), page, pageSize), params) }

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = (if (known(controller)) MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS else MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS).buildUpon().add(SessionCommand(LIKE, Bundle.EMPTY)).add(SessionCommand(SHUFFLE, Bundle.EMPTY)).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (command.customAction) {
                LIKE -> Now.like()
                SHUFFLE -> Now.toggleShuffle()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        // The notification and lock screen are the phone's own; a headset's button isn't.
        override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo, command: Int): Int {
            if (command == Player.COMMAND_PLAY_PAUSE && !Playback.exo.playWhenReady && controller.packageName == "com.android.systemui") Playback.pressedPlay()
            return super.onPlayerCommandRequest(session, controller, command)
        }

        // The play button of a headset or the system, after the app was closed.
        override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            return waiting()?.let { Futures.immediateFuture(it) } ?: Futures.immediateFailedFuture(UnsupportedOperationException())
        }

        private fun waiting(): MediaSession.MediaItemsWithStartPosition? {
            val exo = Playback.exo
            if (exo.mediaItemCount == 0) return null
            return MediaSession.MediaItemsWithStartPosition(List(exo.mediaItemCount) { exo.getMediaItemAt(it) }, exo.currentMediaItemIndex, Playback.place)
        }

        // Another app or the assistant asks for songs by id or in words.
        override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>, start: Int, position: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val answer = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val words = items.firstOrNull()?.requestMetadata?.searchQuery
                val listed = if (words == null && items.size == 1 && known(controller)) runCatching { catalog.play(items[0].mediaId) }.getOrNull() else null
                if (listed != null) {
                    answer.set(MediaSession.MediaItemsWithStartPosition(listed.first, listed.second, 0))
                    return@launch
                }
                // "Play music" comes as an empty search.
                if (words?.isBlank() == true) waiting()?.let {
                    answer.set(it)
                    return@launch
                }
                val tracks = runCatching {
                    if (words?.isBlank() == true) catalog.any() else if (words != null) find(words) else items.mapNotNull { Engine.ask<Track?>("song", "id" to it.mediaId) }
                }.getOrDefault(emptyList())
                if (tracks.isEmpty()) {
                    answer.setException(UnsupportedOperationException())
                    return@launch
                }
                val (made, first) = Playback.adopt(tracks, if (words != null || start == C.INDEX_UNSET) 0 else start.coerceIn(tracks.indices))
                answer.set(MediaSession.MediaItemsWithStartPosition(made, first, position))
            }
            return answer
        }
    }

    companion object {
        private val OTHERS = setOf("com.google.android.projection.gearhead", "com.google.android.googlequicksearchbox", "com.google.android.carassistant", "com.google.android.wearable.app")
        const val LIKE = "tunr.like"
        const val SHUFFLE = "tunr.shuffle"

        suspend fun find(words: String): List<Track> = Engine.ask<TrackPage>("search_tracks", "query" to words).tracks.take(1)
    }
}
