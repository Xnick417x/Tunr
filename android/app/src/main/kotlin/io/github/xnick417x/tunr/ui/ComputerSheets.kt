package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.link.Computer
import io.github.xnick417x.tunr.link.Computers
import io.github.xnick417x.tunr.link.FoundComputer
import io.github.xnick417x.tunr.link.LinkAddress
import io.github.xnick417x.tunr.link.LinkCmd
import io.github.xnick417x.tunr.link.LinkFail
import io.github.xnick417x.tunr.play.Cast
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.ROOMS
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// The phone, the TVs and speakers on the Wi-Fi, and the computers with Aeri.
@Composable
fun PlayOnSheet(): Unit = Sheet(stringResource(R.string.play_on)) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { Cast.look(context) }
    LaunchedEffect(Unit) { Computers.look(context) }
    val pc = Computers.all.firstOrNull { it.id == Computers.picked }
    if (pc != null) {
        T(stringResource(R.string.pc_playing_on, pc.name), Modifier.padding(horizontal = 20.dp), size = 12.5.sp, color = Ink.dim)
        Now.there?.let { s -> Volume(s.volume, stringResource(R.string.pc_volume)) { Computers.ask(pc.id, LinkCmd.Volume(it)) } }
        if (Playback.queue.isNotEmpty() && Computers.on(pc.id)) MenuRow(Glyph.Computer, stringResource(R.string.pc_send)) { Computers.sendThere() }
        MenuRow(Glyph.X, stringResource(R.string.pc_leave, pc.name)) {
            Computers.leave()
            Sheets.close()
        }
    }
    val now = (Cast.joining ?: Cast.to).takeIf { pc == null }
    val accent = LocalAccent.current
    val here = now == null && pc == null
    MenuRow(if (here) Glyph.Check else Glyph.Headphones, stringResource(R.string.this_phone), if (here) accent else Ink.text) {
        if (pc != null) Computers.playHere() else {
            Playback.playOn(null)
            Sheets.close()
        }
    }
    val all = (Cast.found + listOfNotNull(now)).distinctBy { it.id }.sortedBy { it.name.lowercase() }
    if (pc == null) all.forEach { s ->
        val on = s.id == now?.id
        MenuRow(if (on && Cast.joining == null) Glyph.Check else Glyph.Cast, s.name, if (on) accent else Ink.text, if (on && Cast.joining != null) stringResource(R.string.tv_connecting) else null) { Playback.playOn(s) }
    }
    if (Cast.joining != null) T(stringResource(R.string.tv_asks, Cast.joining?.name.orEmpty()), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), size = 13.sp, color = Ink.dim, lines = 3)
    if (Cast.to != null && pc == null) Volume(Cast.volume, stringResource(R.string.tv_volume)) { Playback.tvVolume(it) }
    Computers.all.forEach { c ->
        val up = Computers.on(c.id)
        val about = when {
            Computers.moving == c.id -> stringResource(R.string.tv_connecting)
            c == pc -> null
            up -> Computers.view(c.id)?.playing?.state?.track?.title ?: stringResource(R.string.pc_ready)
            Computers.trouble(c.id) == LinkFail.Unpaired -> stringResource(R.string.pc_unpaired)
            else -> stringResource(R.string.pc_off)
        }
        MenuRow(if (c == pc) Glyph.Check else Glyph.Computer, c.name, if (c == pc) accent else Ink.text, about) {
            if (up) Computers.playThere(c.id) else Sheets.show { PairSheet(c) }
        }
    }
    if (pc == null && all.isEmpty()) Looking(stringResource(R.string.tv_looking))
    MenuRow(Glyph.ListPlus, stringResource(R.string.pc_pair), Ink.dim) { Sheets.show { PairSheet() } }
}

// The speed and effects of the computer that's picked, which are set there.
@Composable
fun ComputerSpeedSheet(): Unit = Sheet(stringResource(R.string.settings_playback_speed)) {
    val s = Now.there
    val e = s?.effects
    Column(Modifier.padding(horizontal = 20.dp)) {
        T(stringResource(if (s?.jam == true) R.string.pc_in_jam else R.string.pc_playing_on, Now.computer?.name.orEmpty()), Modifier.padding(bottom = 6.dp), size = 12.5.sp, color = Ink.dim, lines = 2)
        if (e == null || s.jam) return@Column
        Knob(stringResource(R.string.settings_speed), e.speed, 0.5f..2f, "%.2f×".format(e.speed), 0.05f) { Computers.effects(LinkCmd.Effects(speed = it)) }
        Knob(stringResource(R.string.pitch), e.transpose.toFloat(), -12f..12f, "%+d".format(e.transpose), 1f) { Computers.effects(LinkCmd.Effects(transpose = it.roundToInt())) }
        Knob(stringResource(R.string.settings_eq_bass_boost), e.bass.toFloat(), 0f..100f, "+${e.bass}%", 5f) { Computers.effects(LinkCmd.Effects(bass = it.roundToInt())) }
        Knob(stringResource(R.string.settings_reverb), e.reverb.toFloat(), 0f..100f, "${e.reverb}%", 5f) { Computers.effects(LinkCmd.Effects(reverb = it.roundToInt())) }
        Segments(listOf(R.string.settings_reverb_room, R.string.settings_reverb_hall, R.string.settings_reverb_big_hall).map { stringResource(it) }, if (e.reverb == 0) -1 else ROOMS.indexOf(e.room)) {
            Computers.effects(if (e.reverb > 0 && ROOMS[it] == e.room) LinkCmd.Effects(reverb = 0) else LinkCmd.Effects(reverb = if (e.reverb == 0) 30 else e.reverb, room = ROOMS[it]))
        }
        Pill(stringResource(R.string.ui_back_normal), Modifier.padding(top = 10.dp).align(Alignment.CenterHorizontally), small = true) { Computers.effects(LinkCmd.Effects.NORMAL) }
    }
}

// What a computer plays, from anywhere in the app. The phone's own music isn't touched.
@Composable
fun ComputerSheet(c: Computer): Unit = Sheet(c.name) {
    Remote(c)
    MenuRow(Glyph.Cast, stringResource(R.string.play_on)) { Sheets.show { PlayOnSheet() } }
    MenuRow(Glyph.X, stringResource(R.string.pc_forget), Ink.dim) {
        Computers.forget(c.id)
        Sheets.close()
    }
}

// In Settings, where a computer is paired and forgotten.
@Composable
fun ComputerRows() {
    Computers.all.forEach { c ->
        val up = Computers.on(c.id)
        val about = when {
            up -> Computers.view(c.id)?.playing?.state?.track?.title ?: stringResource(R.string.pc_ready)
            Computers.trouble(c.id) == LinkFail.Unpaired -> stringResource(R.string.pc_unpaired)
            else -> stringResource(R.string.pc_off)
        }
        Action(Glyph.Computer, c.name, about) { Sheets.show { if (up) ComputerSheet(c) else PairSheet(c, Sheets::close) } }
    }
    Action(Glyph.Computer, stringResource(R.string.pc_pair), stringResource(R.string.pc_desc)) { Sheets.show { PairSheet(after = Sheets::close) } }
}

@Composable
private fun Looking(text: String) = Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Spinner(Modifier.size(19.dp), Ink.dim)
    T(text, size = 13.sp, color = Ink.dim, lines = 4)
}

@Composable
private fun Volume(value: Float, label: String, onChange: (Float) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Icon(Glyph.Volume2, size = 19.dp, color = Ink.dim)
    Slider(value, 0f..1f, label, Modifier.weight(1f), onChange = onChange)
}

// What a computer plays, and its buttons.
@Composable
private fun Remote(c: Computer) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 10.dp)) {
    val view = Computers.view(c.id)?.playing
    val s = view?.state
    val t = s?.track
    DisposableEffect(c.id) {
        Computers.wantQueue(c.id, true)
        onDispose { Computers.wantQueue(c.id, false) }
    }
    T(stringResource(R.string.pc_playing_on, c.name), size = 12.5.sp, color = Ink.dim)
    if (view == null || s == null || t == null) {
        T(stringResource(R.string.pc_nothing), Modifier.padding(vertical = 18.dp), color = Ink.dim)
        return@Column
    }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(t.thumbs, 64.dp, Modifier.size(64.dp), ThumbShape, t.id)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            T(t.title, size = 16.sp, weight = FontWeight.SemiBold)
            T(t.artist, Modifier.padding(top = 3.dp), size = 13.sp, color = Ink.dim)
        }
        Heart(s.liked) { Computers.ask(c.id, LinkCmd.Like(!s.liked)) }
    }
    var at by remember { mutableLongStateOf(0L) }
    LaunchedEffect(view) {
        while (true) {
            at = view.positionAt(android.os.SystemClock.elapsedRealtime())
            delay(250)
        }
    }
    var held by remember { mutableStateOf<Float?>(null) }
    val long = s.dur.coerceAtLeast(1).toFloat()
    Slider(held ?: at.toFloat().coerceIn(0f, long), 0f..long, stringResource(R.string.ui_seek), onEnd = {
        Computers.ask(c.id, LinkCmd.Seek(it.toLong()))
        held = null
    }) { held = it }
    Row {
        T(clock((held?.toLong() ?: at) / 1000), Modifier.weight(1f), size = 12.sp, color = Ink.dim)
        T(clock(s.dur / 1000), Modifier.weight(1f), size = 12.sp, color = Ink.dim, align = TextAlign.End)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        val accent = LocalAccent.current
        IconButton(Glyph.Shuffle, stringResource(if (s.shuffle) R.string.player_shuffle_on else R.string.player_shuffle_off), color = if (s.shuffle) accent else Ink.dim) { Computers.ask(c.id, LinkCmd.Shuffle) }
        IconButton(Glyph.SkipBack, stringResource(R.string.ui_previous), size = 52.dp, icon = 26.dp) { Computers.ask(c.id, LinkCmd.Prev) }
        IconButton(if (s.playing || s.loading) Glyph.Pause else Glyph.Play, stringResource(if (s.playing) R.string.ui_pause else R.string.ui_play), size = 60.dp, icon = 32.dp) {
            Computers.ask(c.id, if (s.playing || s.loading) LinkCmd.Pause else LinkCmd.Play)
        }
        IconButton(Glyph.SkipForward, stringResource(R.string.ui_next), size = 52.dp, icon = 26.dp) { Computers.ask(c.id, LinkCmd.Next) }
        IconButton(if (s.repeat.wire == "one") Glyph.Repeat1 else Glyph.Repeat, stringResource(when (s.repeat.wire) { "one" -> R.string.player_repeat_one; "all" -> R.string.player_repeat_all; else -> R.string.player_repeat_off }), color = if (s.repeat.wire != "off") accent else Ink.dim) {
            val modes = io.github.xnick417x.tunr.link.LinkRepeat.entries
            Computers.ask(c.id, LinkCmd.Repeat(modes[(s.repeat.ordinal + 1) % modes.size]))
        }
    }
    Volume(s.volume, stringResource(R.string.pc_volume)) { Computers.ask(c.id, LinkCmd.Volume(it)) }
    Computers.view(c.id)?.queue?.after(s.index)?.take(30)?.forEach { (i, next) ->
        TrackRow(next, current = false, menu = {}) { Computers.ask(c.id, LinkCmd.Jump(i, next.id)) }
    }
}

// Pairs with a computer that shows a code, or looks after one that's paired.
@Composable
fun PairSheet(known: Computer? = null, after: () -> Unit = { Sheets.show { PlayOnSheet() } }): Unit = Sheet(known?.name ?: stringResource(R.string.pc_pair)) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { Computers.look(context) }
    var chosen by remember { mutableStateOf<FoundComputer?>(null) }
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var why by remember { mutableStateOf<LinkFail?>(null) }
    var busy by remember { mutableStateOf(false) }
    val found = Computers.found.filter { f -> known == null || f.id == known.id }
    LaunchedEffect(found) { if (chosen == null) chosen = found.singleOrNull() }
    Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
        T(stringResource(R.string.pc_how), size = 13.sp, color = Ink.dim, lines = 5)
        Field(code, stringResource(R.string.pc_code), Glyph.Lock, digits = true) { s -> code = s.filter { it.isDigit() }.take(6) }
        found.forEach { f -> MenuRow(if (f == chosen) Glyph.Check else Glyph.Computer, f.name) { chosen = f } }
        if (found.isEmpty()) {
            Looking(stringResource(R.string.pc_looking))
            Field(address, stringResource(R.string.pc_address)) { address = it }
        }
        why?.let { T(stringResource(told(it)), size = 13.sp, color = LocalAccent.current, lines = 4) }
        val typed = LinkAddress.parse(address)
        if (busy) Spinner(Modifier.size(26.dp)) else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill(stringResource(R.string.pc_pair_do), bright = code.length == 6 && (chosen != null || typed != null)) {
                if (code.length != 6 || (chosen == null && typed == null)) return@Pill
                busy = true
                scope.launch {
                    why = Computers.pair(chosen, typed, code)
                    busy = false
                    if (why == null) after()
                }
            }
            if (known != null) Pill(stringResource(R.string.pc_forget)) {
                Computers.forget(known.id)
                after()
            }
        }
    }
}

private fun told(why: LinkFail) = when (why) {
    LinkFail.WrongCode -> R.string.pc_wrong_code
    LinkFail.NoCode, LinkFail.Tries -> R.string.pc_no_code
    LinkFail.Unreachable, LinkFail.Vpn, LinkFail.NoNetwork -> R.string.pc_unreachable
    else -> R.string.pc_not_paired
}
