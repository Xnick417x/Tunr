package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.Fetch
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.recognize.Heard
import io.github.xnick417x.tunr.recognize.Microphone
import io.github.xnick417x.tunr.recognize.Phase
import io.github.xnick417x.tunr.recognize.Recognized
import io.github.xnick417x.tunr.recognize.RecognizedSongs
import io.github.xnick417x.tunr.recognize.Recognizer
import io.github.xnick417x.tunr.recognize.SAMPLE_RATE
import io.github.xnick417x.tunr.recognize.Shazam
import io.github.xnick417x.tunr.recognize.SoundMeter
import io.github.xnick417x.tunr.recognize.Trouble
import io.github.xnick417x.tunr.recognize.rememberMicrophoneAccess
import io.github.xnick417x.tunr.transfer.ImportMatch
import io.github.xnick417x.tunr.transfer.TrackJson
import io.github.xnick417x.tunr.transfer.WantedSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The song around the phone. The sound itself is never kept: only its fingerprint goes to Shazam.
object Recognizing {
    private val shazam by lazy { Shazam(Fetch.http) }
    private val recognizer by lazy { Recognizer({ shazam.identify(it) }, ::onYouTube) }
    private val file by lazy { App.files("local/recognized.json") }
    private var job: Job? = null

    // The tests put a song's own sound here, as a phone in a drawer hears nothing.
    var ears: () -> Flow<ShortArray> = { Microphone(App.context()).sound() }
    private var paused: String? = null
    var phase by mutableStateOf<Phase>(Phase.Idle)
        private set
    var bars by mutableStateOf(FloatArray(SoundMeter.BARS))
        private set
    var before by mutableStateOf<List<Recognized>>(emptyList())
        private set

    fun load() {
        if (before.isEmpty()) before = runCatching { RecognizedSongs.decode(TrackJson.read(file.readText())) }.getOrDefault(emptyList())
    }

    private suspend fun onYouTube(h: Heard): Track? {
        val want = WantedSong(h.title, h.artist.split(Regex("(?i)\\s+(feat\\.?|ft\\.?|&)\\s+|,\\s*")).filter { it.isNotBlank() })
        val found = Engine.ask<TrackPage>("search_tracks", "query" to "${h.title} ${h.artist}".trim(), "quiet" to true).tracks
        return ImportMatch.best(found.take(5), want)?.takeIf { it.sure }?.track
    }

    fun start() {
        job?.cancel()
        // Tunr's own song would be all it hears.
        val own = Playback.playing
        if (own) {
            paused = Playback.track?.id
            Playback.toggle()
        }
        bars = FloatArray(SoundMeter.BARS)
        job = ui.launch {
            val end = if (shazam.restMs() > 0) Phase.Failed(Trouble.Resting) else recognizer.listen(ears(), if (own) SAMPLE_RATE / 2 else 0, { phase = it }) { now ->
                bars = FloatArray(now.size) { maxOf(now[it], bars[it] - 0.07f) }
            }
            phase = end
            when (end) {
                is Phase.Found -> keep(Recognized(end.heard.title, end.heard.artist, end.track))
                is Phase.Unsure -> keep(Recognized(end.heard.title, end.heard.artist))
                else -> {}
            }
        }
    }

    private suspend fun keep(song: Recognized) {
        before = RecognizedSongs.add(before, song)
        withContext(Dispatchers.IO) { runCatching { file.writeText(TrackJson.write(RecognizedSongs.encode(before))) } }
    }

    fun stop() {
        if (job?.isActive == true) phase = Phase.Idle
        job?.cancel()
    }

    // What was paused for it goes on, unless something else was picked since.
    fun close(goOn: Boolean) {
        stop()
        phase = Phase.Idle
        if (goOn && paused != null && Playback.track?.id == paused && !Playback.playing) Playback.toggle()
        paused = null
    }
}

@Composable
fun RecognizeSheet() = Sheet(stringResource(R.string.recognize)) {
    val mic = rememberMicrophoneAccess()
    val phase = Recognizing.phase
    DisposableEffect(Unit) {
        Recognizing.load()
        onDispose { Recognizing.close(goOn = true) }
    }
    LaunchedEffect(mic.allowed) { if (mic.allowed) Recognizing.start() }
    // Out of the app, the microphone goes off.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { Recognizing.stop() }
    fun play(t: Track) {
        Recognizing.close(goOn = false)
        Sheets.close()
        Playback.playSong(t)
    }
    fun search(title: String, artist: String) {
        Sheets.close()
        val words = "$title $artist".trim()
        Nav.open(Page.Search)
        Searching.text = TextFieldValue(words)
        Searching.run(words)
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 150.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        when {
            !mic.allowed -> {
                Say(stringResource(R.string.recognize_why))
                Pill(stringResource(R.string.recognize_allow), Modifier.padding(16.dp), bright = true) { mic.ask() }
            }
            phase == Phase.Listening || phase == Phase.Identifying -> {
                if (phase == Phase.Listening) Bars() else Box(Modifier.height(56.dp), Alignment.Center) { Spinner() }
                Say(stringResource(if (phase == Phase.Listening) R.string.recognize_listening else R.string.recognize_asking))
            }
            phase is Phase.Found -> TrackRow(phase.track, Modifier.padding(horizontal = 8.dp)) { play(phase.track) }
            phase is Phase.Unsure -> {
                Say("${phase.heard.title} • ${phase.heard.artist}")
                Pill(stringResource(R.string.dialog_lyrics_search), Modifier.padding(12.dp), Glyph.Search) { search(phase.heard.title, phase.heard.artist) }
            }
            else -> Say(stringResource(when ((phase as? Phase.Failed)?.trouble) {
                Trouble.Microphone, Trouble.Silent -> R.string.recognize_no_mic
                Trouble.TooQuiet -> R.string.recognize_quiet
                Trouble.Offline -> R.string.nav_offline
                Trouble.NoAnswer, Trouble.Resting -> R.string.recognize_no_answer
                null -> if (phase == Phase.NoMatch) R.string.recognize_none else R.string.recognize_hint
            }))
        }
        if (mic.allowed && phase != Phase.Listening && phase != Phase.Identifying) Pill(stringResource(R.string.recognize_again), Modifier.padding(12.dp), Glyph.MicVocal) { Recognizing.start() }
    }
    val now = (phase as? Phase.Found)?.track?.id
    val before = Recognizing.before.filter { it.track == null || it.track.id != now }
    if (before.isNotEmpty()) T(stringResource(R.string.recognize_before), Modifier.padding(horizontal = 20.dp).padding(top = 10.dp, bottom = 4.dp), size = 13.sp, weight = FontWeight.SemiBold, color = Ink.dim)
    before.forEach { r ->
        if (r.track != null) TrackRow(r.track, Modifier.padding(horizontal = 8.dp)) { play(r.track) }
        else MenuRow(Glyph.Search, r.title, detail = r.artist) { search(r.title, r.artist) }
    }
}

@Composable
private fun Say(text: String) = T(text, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), size = 14.5.sp, color = Ink.dim, lines = 6, height = 20.sp)

@Composable
private fun Bars() = Row(Modifier.height(56.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
    Recognizing.bars.forEach { Box(Modifier.width(5.dp).height((6 + 50 * it.coerceIn(0f, 1f)).dp).clip(CircleShape).background(LocalAccent.current)) }
}
