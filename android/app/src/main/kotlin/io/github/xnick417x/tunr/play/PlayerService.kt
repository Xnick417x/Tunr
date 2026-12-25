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
import androidx.media3.session.MediaSessionService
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// Keeps the music going in the background and shows it to Android.
class PlayerService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_note) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.PLAYER, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val made = MediaSession.Builder(this, Playback.exo).setSessionActivity(open).setCallback(Calls()).setMediaButtonPreferences(buttons()).build()
        session = made
        scope.launch { snapshotFlow { Triple(Playback.track?.let(Likes::liked), Prefs.shuffle, Prefs.repeat) }.collect { made.setMediaButtonPreferences(buttons()) } }
    }

    private fun buttons(): List<CommandButton> {
        val liked = Playback.track?.let(Likes::liked) == true
        return listOf(
            CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(getString(if (liked) R.string.ui_unlike else R.string.ui_like))
                .setSessionCommand(SessionCommand(LIKE, Bundle.EMPTY))
                .build(),
            CommandButton.Builder(if (Prefs.shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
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
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }

    private inner class Calls : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SessionCommand(LIKE, Bundle.EMPTY)).add(SessionCommand(SHUFFLE, Bundle.EMPTY)).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (command.customAction) {
                LIKE -> Playback.like()
                SHUFFLE -> Playback.toggleShuffle()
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
            val exo = Playback.exo
            if (exo.mediaItemCount == 0) return Futures.immediateFailedFuture(UnsupportedOperationException())
            val items = List(exo.mediaItemCount) { exo.getMediaItemAt(it) }
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, exo.currentMediaItemIndex, exo.currentPosition))
        }

        // Another app or the assistant asks for songs by id or in words.
        override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>, start: Int, position: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val answer = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val words = items.firstOrNull()?.requestMetadata?.searchQuery
                val tracks = runCatching {
                    if (words != null) find(words) else items.mapNotNull { Engine.ask<Track?>("song", "id" to it.mediaId) }
                }.getOrDefault(emptyList())
                val made = Playback.adopt(tracks)
                answer.set(MediaSession.MediaItemsWithStartPosition(made, if (words != null || start == C.INDEX_UNSET) 0 else start, position))
            }
            return answer
        }
    }

    companion object {
        const val LIKE = "tunr.like"
        const val SHUFFLE = "tunr.shuffle"

        suspend fun find(words: String): List<Track> = Engine.ask<TrackPage>("search_tracks", "query" to words).tracks.take(1)
    }
}
