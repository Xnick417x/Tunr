package io.github.xnick417x.tunr.play

import android.content.Context
import android.media.AudioDeviceInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Resample
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.Native
import io.github.xnick417x.tunr.ui.Toasts
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data class Screen(val id: String, val name: String, val kind: String)

// Music on a TV or speaker on the Wi-Fi. The player runs as always, at the time heard there.
object Cast {
    const val RATE = 44_100
    const val STEPS = 50

    @Serializable
    private data class Found(val found: List<Screen>, val lost: Boolean)

    @Serializable
    private data class Joined(val why: String? = null, val volume: Float? = null)

    var found by mutableStateOf<List<Screen>>(emptyList())
        private set
    var to by mutableStateOf<Screen?>(null)
        private set
    var joining by mutableStateOf<Screen?>(null)
        private set
    var volume by mutableFloatStateOf(0.3f)
        private set

    // For the player's own threads.
    @Volatile var on = false
        private set
    private var job: Job? = null
    private var watch: Job? = null
    private var told: Job? = null
    private var volumes: Job? = null

    // While the list is open.
    suspend fun look(context: Context) {
        val lock = context.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("tunr").apply { setReferenceCounted(false) }
        try {
            lock.acquire()
            Engine.call("cast_look", "on" to true)
            while (true) {
                found = Engine.ask<Found>("cast_found").found
                delay(700)
            }
        } finally {
            lock.release()
        }
    }

    fun play(scope: CoroutineScope, context: Context, screen: Screen?) {
        if (screen == to && joining == null) return
        job?.cancel()
        told?.cancel()
        joining = screen
        job = scope.launch {
            if (on) {
                leave()
                Playback.reopen()
            }
            Engine.call("cast_leave")
            if (screen == null) return@launch
            Playback.track?.let { tell(it) }
            told = scope.launch { snapshotFlow { Playback.track }.filterNotNull().collect(::tell) }
            val joined = runCatching { Engine.ask<Joined>("cast_to", "id" to screen.id) }.getOrElse { Joined("failed") }
            if (joining != screen) return@launch
            joining = null
            if (joined.why != null) {
                told?.cancel()
                val why = when (joined.why) {
                    "unreachable" -> R.string.tv_unreachable
                    "refused" -> R.string.tv_refused
                    else -> R.string.tv_failed
                }
                return@launch Toasts.show(context.getString(why, screen.name))
            }
            joined.volume?.let { volume = it }
            to = screen
            on = true
            Log.i("Tunr", "playing on a TV over ${screen.kind}")
            Playback.reopen()
            watch = scope.launch {
                while (!Engine.ask<Found>("cast_found").lost) delay(1_000)
                Log.w("Tunr", "the TV stopped playing")
                leave()
                // As when headphones are unplugged.
                Playback.exo.pause()
                Playback.reopen()
                Toasts.show(context.getString(R.string.tv_lost, screen.name))
            }
        }
    }

    // The TV shows it, with its cover. How far into the song it is matters only as one goes on into the next.
    private suspend fun tell(t: Track) {
        val back = Playback.place.takeIf { it <= 1_000 } ?: 0
        Engine.call("cast_song", "id" to t.id, "title" to t.title, "artist" to t.artist, "album" to t.album?.name.orEmpty(), "cover" to t.thumbs.at(800)?.takeIf { it.startsWith("http") }.orEmpty(), "back" to back)
    }

    private fun leave() {
        on = false
        to = null
        watch?.cancel()
        told?.cancel()
    }

    fun setVolume(scope: CoroutineScope, v: Float) {
        volume = v.coerceIn(0f, 1f)
        volumes?.cancel()
        volumes = scope.launch { Engine.call("cast_volume", "v" to volume) }
    }

    // What the player's sound goes to: the phone, or the TV while it plays there.
    fun outputs(context: Context): AudioOutputProvider = object : ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
        override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput = if (on) Remote() else super.getAudioOutput(config)
    }

    // The engine keeps the sound until the TV has played it, and says how much that is.
    private class Remote : AudioOutput {
        private val listeners = CopyOnWriteArraySet<AudioOutput.Listener>()
        private var bytes = ByteArray(0)
        private var written = 0L
        private var moving = false
        private var since = SystemClock.elapsedRealtime()
        private var parameters = PlaybackParameters.DEFAULT

        init {
            Native.castDo(FLUSH)
        }

        override fun play() = Native.castDo(PLAY)
        override fun pause() = Native.castDo(PAUSE)
        override fun stop() = Native.castDo(END)

        override fun flush() {
            Native.castDo(FLUSH)
            written = 0
            moving = false
            since = SystemClock.elapsedRealtime()
        }

        override fun release() {
            Native.castDo(PAUSE)
            Native.castDo(FLUSH)
            listeners.forEach { it.onReleased() }
        }

        override fun write(buffer: ByteBuffer, count: Int, timeUs: Long): Boolean {
            val size = buffer.remaining()
            if (bytes.size < size) bytes = ByteArray(size)
            buffer.duplicate().get(bytes, 0, size)
            val taken = Native.castWrite(bytes, size)
            buffer.position(buffer.position() + taken)
            written += taken / 4
            return taken == size
        }

        override fun getPositionUs(): Long {
            val heard = Native.castHeard().coerceAtMost(written)
            if (heard > 0 && !moving) {
                moving = true
                Log.i("Tunr", "heard on the TV after ${SystemClock.elapsedRealtime() - since} ms")
                listeners.forEach { it.onPositionAdvancing(System.currentTimeMillis()) }
            }
            return heard * 1_000_000 / RATE
        }

        override fun isStalled() = false
        override fun isOffloadedPlayback() = false
        override fun getAudioSessionId() = C.AUDIO_SESSION_ID_UNSET
        override fun getSampleRate() = RATE
        // The player looks at the position again after half of this, so not what the TV really holds.
        override fun getBufferSizeInFrames() = RATE / 10L
        override fun getPlaybackParameters() = parameters
        override fun setPlaybackParameters(p: PlaybackParameters) {
            parameters = p
        }

        override fun addListener(l: AudioOutput.Listener) {
            listeners.add(l)
        }

        override fun removeListener(l: AudioOutput.Listener) {
            listeners.remove(l)
        }

        // The TV has its own.
        override fun setVolume(volume: Float) {}
        override fun setOffloadDelayPadding(delay: Int, padding: Int) {}
        override fun setOffloadEndOfStream() {}
        override fun attachAuxEffect(id: Int) {}
        override fun setAuxEffectSendLevel(level: Float) {}
        override fun setPreferredDevice(device: AudioDeviceInfo?) {}
    }

    private const val PAUSE = 0
    private const val PLAY = 1
    private const val FLUSH = 2
    private const val END = 3
}

// Every song at the one rate the TV gets, so that songs of different rates go on without a gap.
class TvProcessor : BaseAudioProcessor() {
    private var made: Resample? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (!Cast.on) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return AudioProcessor.AudioFormat(Cast.RATE, 2, C.ENCODING_PCM_16BIT)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        made = Resample(inputAudioFormat.sampleRate, Cast.RATE)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val r = made ?: return
        val channels = inputAudioFormat.channelCount
        while (inputBuffer.remaining() >= 2 * channels) {
            val left = inputBuffer.short
            val right = if (channels > 1) inputBuffer.short else left
            repeat(channels - 2) { inputBuffer.short }
            r.put(left, right)
        }
        give(r)
    }

    override fun onQueueEndOfStream() {
        made?.let {
            it.finish()
            give(it)
        }
    }

    private fun give(r: Resample) {
        if (r.size == 0) return
        val out = replaceOutputBuffer(2 * r.size)
        for (i in 0 until r.size) out.putShort(r.out[i])
        r.size = 0
        out.flip()
    }
}

// For the phone's volume keys, which then set the TV's.
class TvPlayer(player: Player, private val scope: CoroutineScope) : ForwardingPlayer(player) {
    private val info = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(Cast.STEPS).build()
    private val listeners = CopyOnWriteArraySet<Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        listeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .addAll(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS).build()

    override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
    override fun getDeviceInfo() = info
    override fun getDeviceVolume() = (Cast.volume * Cast.STEPS).roundToInt()
    override fun isDeviceMuted() = deviceVolume == 0
    override fun setDeviceVolume(volume: Int, flags: Int) = set(volume)
    override fun increaseDeviceVolume(flags: Int) = set(deviceVolume + 1)
    override fun decreaseDeviceVolume(flags: Int) = set(deviceVolume - 1)
    override fun setDeviceMuted(muted: Boolean, flags: Int) {
        if (muted) set(0)
    }

    private fun set(steps: Int) {
        Cast.setVolume(scope, steps / Cast.STEPS.toFloat())
        told()
    }

    fun told() = listeners.forEach { it.onDeviceVolumeChanged(deviceVolume, isDeviceMuted) }
}
