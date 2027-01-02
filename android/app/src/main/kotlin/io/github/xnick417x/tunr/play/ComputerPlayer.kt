// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.play

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.link.Computers
import io.github.xnick417x.tunr.link.LinkCmd
import io.github.xnick417x.tunr.link.LinkRepeat
import io.github.xnick417x.tunr.link.LinkView
import kotlin.math.roundToInt

// The picked computer as a player, for the notification, the lock screen and the volume keys. It makes no sound itself.
internal class ComputerPlayer(private val id: String) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: LinkView? = Computers.view(id)?.playing

    // The volume asked for a moment ago. Until the computer has heard, the next step goes from this one.
    private var aimed: Int? = null
    private val settle = Runnable {
        aimed = null
        invalidateState()
    }

    fun told() {
        view = Computers.view(id)?.playing
        invalidateState()
    }

    override fun getState(): State {
        val v = view
        val s = v?.state
        val t = s?.track
        val commands = Player.Commands.Builder().addAll(Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA, Player.COMMAND_RELEASE)
        if (t == null) return State.Builder().setAvailableCommands(commands.build()).build()
        commands.addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        )
        // The songs before and after are only there to be skipped to.
        val around = s.repeat == LinkRepeat.All
        val items = ArrayList<MediaItemData>(3)
        if (around || s.index > 0) {
            commands.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            items += beside("previous")
        }
        val current = items.size
        val meta = MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album?.name).setArtworkUri(t.thumbs.at(544)?.toUri()).build()
        val long = s.dur.takeIf { it > 0 } ?: t.duration?.times(1000L)
        items += MediaItemData.Builder("song:${t.id}").setMediaItem(MediaItem.Builder().setMediaId(t.id).setMediaMetadata(meta).build()).setDurationUs(long?.times(1000) ?: C.TIME_UNSET).setIsSeekable(true).build()
        if (around || s.index + 1 < s.count) {
            commands.addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            items += beside("next")
        }
        return State.Builder()
            .setPlaylist(items)
            .setCurrentMediaItemIndex(current)
            .setContentPositionMs { v.positionAt(SystemClock.elapsedRealtime()) }
            .setPlaybackState(Player.STATE_READY)
            .setPlayWhenReady(Computers.on(id) && (s.playing || s.loading), Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(STEPS).build())
            .setDeviceVolume(aimed ?: (s.volume * STEPS).roundToInt().coerceIn(0, STEPS))
            .setAvailableCommands(commands.build())
            .build()
    }

    private fun beside(uid: String) = MediaItemData.Builder(uid).setMediaItem(MediaItem.Builder().setMediaId(uid).build()).build()

    private fun ask(cmd: LinkCmd): ListenableFuture<*> {
        Computers.ask(id, cmd)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = ask(if (playWhenReady) LinkCmd.Play else LinkCmd.Pause)

    override fun handleStop() = ask(LinkCmd.Pause)

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> = when (seekCommand) {
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> ask(LinkCmd.Prev)
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> ask(LinkCmd.Next)
        else -> if (positionMs == C.TIME_UNSET) Futures.immediateVoidFuture() else ask(LinkCmd.Seek(positionMs.coerceAtLeast(0)))
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int) = volume(deviceVolume)

    override fun handleIncreaseDeviceVolume(flags: Int) = volume(deviceVolume + 1)

    override fun handleDecreaseDeviceVolume(flags: Int) = volume(deviceVolume - 1)

    private fun volume(step: Int): ListenableFuture<*> {
        val to = step.coerceIn(0, STEPS)
        aimed = to
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, 1_000)
        return ask(LinkCmd.Volume(to / STEPS.toFloat()))
    }

    override fun handleRelease(): ListenableFuture<*> {
        handler.removeCallbacks(settle)
        return Futures.immediateVoidFuture()
    }

    private companion object {
        const val STEPS = 20
    }
}
