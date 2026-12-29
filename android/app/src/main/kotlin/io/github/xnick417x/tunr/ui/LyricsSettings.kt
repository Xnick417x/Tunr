package io.github.xnick417x.tunr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.LYRIC_SOURCES
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.play.Playback
import kotlin.math.roundToInt

private val WEIGHTS = listOf(0 to R.string.ui_theme, 400 to R.string.settings_weight_regular, 500 to R.string.settings_weight_medium, 600 to R.string.settings_weight_semibold, 800 to R.string.settings_weight_bold)
private val SIDES = listOf("" to R.string.ui_theme, "left" to R.string.align_left, "center" to R.string.settings_centre, "right" to R.string.align_right)
private val MOVES = listOf("glide" to R.string.move_glide, "spring" to R.string.move_spring, "fade" to R.string.move_fade)
private val LANGUAGES = "ar bg bn ca cs da de el en es et fa fi fil fr he hi hr hu id it ja ko lt lv ms nl no pl pt ro ru sk sl sr sv sw ta te th tr uk ur vi zh-CN zh-TW".split(' ')

// What there is to set, a part at a time, so that each is seen without scrolling.
private enum class Part(val label: Int) {
    Song(R.string.ui_song),
    Timing(R.string.player_timing),
    Look(R.string.settings_group_look),
    Sources(R.string.settings_sources),
    Translation(R.string.settings_translation),
}

@Composable
fun LyricsScreen() {
    var part by rememberSaveable { mutableStateOf(Part.Look) }
    SettlesSources()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item { TopLine(stringResource(R.string.settings_lyrics)) { BackToNormal(part) } }
        item {
            Parts(Part.entries - Part.Song, part) { part = it }
            if (part == Part.Look) Preview()
            Column(Modifier.padding(horizontal = 12.dp).padding(top = 8.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).padding(vertical = 4.dp)) { Shown(part, page = true) { Sheets.close() } }
        }
    }
}

// Every lyrics tool over the player. The part stays while a language is picked.
private var shown by mutableStateOf(Part.Song)

fun openLyricsTools() {
    shown = Part.Song
    Sheets.show { LyricsTools() }
}

@Composable
private fun LyricsTools(): Unit = Sheet {
    SettlesSources()
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        T(stringResource(R.string.settings_lyrics), Modifier.weight(1f), size = 18.sp, weight = FontWeight.ExtraBold)
        BackToNormal(shown)
    }
    Parts(Part.entries, shown) { shown = it }
    Column(Modifier.animateContentSize(Motion.settle())) { Shown(shown) { Sheets.show { LyricsTools() } } }
}

// Beside the timing it's only about the playing song, and the other settings stay.
@Composable
private fun BackToNormal(part: Part) {
    if (part != Part.Timing) Pill(stringResource(R.string.ui_back_normal), small = true) { Lyric.normal() }
    else if (Lyric.now?.synced == true) Pill(stringResource(R.string.ui_back_normal), small = true) { Lyric.normalTiming() }
}

@Composable
private fun Parts(parts: List<Part>, now: Part, onPick: (Part) -> Unit) = Segments(parts.map { stringResource(it.label) }, parts.indexOf(now), Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { onPick(parts[it]) }

// "back" is where picking a language leads to.
@Composable
private fun Shown(part: Part, page: Boolean = false, back: () -> Unit) = when (part) {
    Part.Song -> ThisSong()
    Part.Timing -> Times()
    Part.Look -> Look(page)
    Part.Sources -> Sources()
    Part.Translation -> Languages(back)
}

// The playing song gets its lyrics again once the sources are settled.
@Composable
private fun SettlesSources() {
    val before = remember { Prefs.sources to Prefs.sourcesOff }
    DisposableEffect(Unit) { onDispose { if (before != Prefs.sources to Prefs.sourcesOff) Lyric.load(Playback.track, again = true) } }
}

// Side by side in one row, whatever the language: longer words get more of it, and all get smaller if they must.
@Composable
fun Segments(names: List<String>, now: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
    names.forEachIndexed { i, name ->
        val on = i == now
        Box(
            Modifier.weight(name.length + 3f).height(32.dp).clip(Themes.now.pill).background(if (on) Ink.bright else Ink.fillStrong).semantics { selected = on }.tap(role = Role.Tab) { onPick(i) }.padding(horizontal = 4.dp),
            Alignment.Center,
        ) {
            BasicText(name, style = TextStyle(color = if (on) Ink.bg else Ink.text, fontFamily = Fonts.of(Themes.now.font), fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(8.sp, 12.5.sp, 0.5.sp))
        }
    }
}

// How finely lyrics are timed, in words.
internal fun Lyrics.timed() = when (sync) {
    "Word" -> if (syllables) R.string.player_sync_syllable else R.string.player_sync_word
    "Line" -> R.string.player_sync_line
    else -> R.string.player_sync_none
}

@Composable
private fun ThisSong() {
    val context = LocalContext.current
    val copied = stringResource(R.string.player_lyrics_copied)
    Lyric.sources.forEachIndexed { i, l ->
        Row(Modifier.fillMaxWidth().height(40.dp).tap { Lyric.pick(i) }.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(19.dp)) { if (i == Lyric.picked) Icon(Glyph.Check, size = 19.dp, color = Ink.dim) }
            T(l.provider, Modifier.weight(1f).padding(start = 14.dp), size = 15.sp, weight = FontWeight.Medium)
            T(stringResource(l.timed()), size = 13.sp, color = Ink.dim)
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        val wide = Modifier.fillMaxWidth()
        Lyric.now?.let { l ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(stringResource(R.string.player_copy_lyrics), Modifier.weight(1f), Glyph.Copy, small = true) {
                    Sheets.close()
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, l.lines.joinToString("\n") { it.text }))
                    Toasts.show(copied)
                }
                Pill(stringResource(R.string.share_lyrics), Modifier.weight(1f), Glyph.Share2, small = true) {
                    Sheets.close()
                    Picking.start()
                }
            }
        }
        Pill(stringResource(R.string.player_search_lyrics), wide, Glyph.Search, small = true) { Sheets.show { FindLyrics() } }
        if (Lyric.hand != null) Pill(stringResource(R.string.player_reset_lyrics), wide, Glyph.RotateCcw, small = true) {
            Sheets.close()
            Lyric.forget()
        }
        Lyric.now?.credit?.let { url -> Pill(stringResource(R.string.player_lyrics_from_unison), wide, Glyph.Globe, small = true) { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } }
    }
}

@Composable
private fun Times() {
    if (Lyric.now?.synced == true) Stepper(stringResource(R.string.ui_song), Lyric.shift, Playback.track?.title) { Lyric.nudge(it - Lyric.shift) }
    Stepper(stringResource(R.string.settings_timing_offset), Prefs.lyricShift, stringResource(R.string.settings_timing_offset_desc)) { Prefs.lyricShift = it.coerceIn(-3_000, 3_000) }
    Stepper(stringResource(R.string.settings_word_synced_trim), Prefs.wordShift, stringResource(R.string.settings_word_synced_trim_desc), idle = Lyric.now?.sync == "Line") { Prefs.wordShift = it.coerceIn(-3_000, 3_000) }
    Stepper(stringResource(R.string.settings_line_synced_trim), Prefs.lineShift, stringResource(R.string.settings_line_synced_trim_desc), idle = Lyric.now?.sync == "Word") { Prefs.lineShift = it.coerceIn(-3_000, 3_000) }
}

@Composable
private fun Look(page: Boolean) {
    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        T(stringResource(R.string.lyrics_size), size = 13.sp, color = Ink.dim)
        Slider(Prefs.lyricSize, 0.7f..1.5f, stringResource(R.string.lyrics_size), Modifier.weight(1f), step = 0.05f) { Prefs.lyricSize = it }
    }
    Pick(R.string.settings_line_weight, WEIGHTS, Prefs.lyricWeight) { Prefs.lyricWeight = it }
    Pick(R.string.lyrics_align, SIDES, Prefs.lyricAlign) { Prefs.lyricAlign = it }
    Pick(R.string.line_spacing, listOf(0 to R.string.spacing_tight, 1 to R.string.ui_theme, 2 to R.string.spacing_wide), Prefs.lyricRoom) { Prefs.lyricRoom = it }
    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp)) {
        Pick(R.string.movement, MOVES, Prefs.lyricMove, Modifier.weight(1f)) { Prefs.lyricMove = it }
        Pick(R.string.movement_speed, listOf(0 to R.string.speed_slow, 1 to R.string.level_normal, 2 to R.string.speed_fast), Prefs.lyricPace, Modifier.weight(1f)) { Prefs.lyricPace = it }
    }
    // The page has less room, and the settings have this one in their own list.
    if (!page) Flip(R.string.lyrics_alone, Prefs.lyricsAlone, R.string.lyrics_alone_desc) { Prefs.lyricsAlone = it }
    Flip(R.string.keep_screen_on, Prefs.keepScreenOn) { Prefs.keepScreenOn = it }
}

@Composable
private fun <T> Pick(title: Int, all: List<Pair<T, Int>>, now: T, modifier: Modifier = Modifier.padding(horizontal = 16.dp), onPick: (T) -> Unit) = Column(modifier.padding(vertical = 4.dp)) {
    T(stringResource(title), Modifier.padding(bottom = 4.dp), size = 13.sp, color = Ink.dim)
    Segments(all.map { stringResource(it.second) }, all.indexOfFirst { it.first == now }) { onPick(all[it].first) }
}

@Composable
private fun Flip(title: Int, on: Boolean, about: Int? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(on, null, Press, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 14.dp)) {
        T(stringResource(title), size = 15.sp, weight = FontWeight.Medium)
        if (about != null) T(stringResource(about), Modifier.padding(top = 2.dp), size = 12.sp, color = Ink.dim, lines = 4, height = 15.sp)
    }
    Switch(on)
}

@Composable
fun Flip(title: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(on, null, Press, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
) {
    T(title, Modifier.weight(1f).padding(end = 14.dp), size = 15.sp, weight = FontWeight.Medium, lines = 2, height = 19.sp)
    Switch(on)
}

// A setting with what it's set to at its end.
@Composable
private fun Line(title: String, value: String, onTap: () -> Unit) = Row(Modifier.fillMaxWidth().height(44.dp).tap(onTap = onTap).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    T(title, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
    T(value, Modifier.widthIn(max = 130.dp), size = 13.sp, color = Ink.dim)
}

@Composable
private fun Languages(back: () -> Unit) {
    val none = stringResource(R.string.settings_translate_fallback_none)
    fun names(codes: Set<String>) = codes.map(::languageName).sorted().joinToString(", ").ifEmpty { none }
    Flip(R.string.show_translation, Prefs.translate) { Prefs.translate = it }
    if (Prefs.translate) {
        Flip(R.string.translate_all, Prefs.translateAll, R.string.translate_all_desc) { Prefs.translateAll = it }
        val phone = stringResource(R.string.phone_language)
        val (into, other, skip) = Triple(stringResource(R.string.settings_translate_into), stringResource(R.string.settings_translate_fallback), stringResource(R.string.settings_skip_translation))
        Line(into, Prefs.translateTo.ifEmpty { null }?.let(::languageName) ?: phone) { Sheets.show { Languages(into, LANGUAGES, setOf(Prefs.translateTo) - "", phone) { Prefs.translateTo = it; back() } } }
        Line(other, names(setOf(Prefs.translateBack) - "")) { Sheets.show { Languages(other, LANGUAGES, setOf(Prefs.translateBack) - "", none) { Prefs.translateBack = it; back() } } }
        Line(skip, names(Prefs.untranslated)) { Sheets.show { Languages(skip, LANGUAGES, Prefs.untranslated) { Prefs.translateSkip = Prefs.untranslated.flip(it) } } }
    }
    Flip(R.string.show_romanization, Prefs.romanize) { Prefs.romanize = it }
    if (Prefs.romanize) {
        Flip(R.string.settings_roman_only, Prefs.romanOnly) { Prefs.romanOnly = it }
        Line(stringResource(R.string.keep_script), names(Prefs.scripts)) { Sheets.show { ScriptsSheet() } }
    }
}

// Two lines as the player shows them: of the playing song, or the names of songs played before.
@Composable
private fun Preview() {
    val words = Lyric.now?.lines.orEmpty().map { it.text }.filter { it.isNotBlank() }.take(2).ifEmpty { Local.history.take(2).map { it.title } }
    if (words.isEmpty()) return
    val look = Themes.now
    val side = side(false)
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).padding(vertical = 2.dp), horizontalAlignment = side.column) {
        words.forEachIndexed { i, w -> BasicText(w, Modifier.padding(horizontal = 16.dp, vertical = (look.lyricGap * lyricRoom()).dp), lyricStyle(look, side).copy(color = if (i == 0) look.sung(null) else look.unsung(null)), overflow = TextOverflow.Ellipsis, maxLines = 1) }
    }
}

// "ms" is how much later lyrics come. Sooner is on the right.
@Composable
private fun Stepper(title: String, ms: Int, about: String? = null, idle: Boolean = false, onChange: (Int) -> Unit) = Row(Modifier.fillMaxWidth().alpha(if (idle) 0.45f else 1f).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 10.dp)) {
        T(title, size = 15.sp, weight = FontWeight.Medium, lines = 2, height = 19.sp)
        if (about != null) T(about, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim, lines = 4, height = 16.5.sp)
    }
    Pill("+", small = true) { onChange(ms + 100) }
    T("%+.1f s".format(ms / 1000f), Modifier.padding(horizontal = 10.dp), size = 13.sp, color = Ink.dim)
    Pill("−", small = true) { onChange(ms - 100) }
}

@Composable
private fun Sources() {
    var rows by remember(Prefs.lyricOrder) { mutableStateOf(Prefs.sources) }
    var held by remember { mutableStateOf<String?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val rowPx = with(LocalDensity.current) { 44.dp.toPx() }
    val (higher, lower) = stringResource(R.string.settings_higher) to stringResource(R.string.settings_lower)
    fun put(name: String, to: Int) {
        if (to !in rows.indices) return
        rows = rows.toMutableList().apply { add(to, removeAt(indexOf(name))) }
    }
    fun keep() {
        Prefs.lyricOrder = if (rows == LYRIC_SOURCES) "" else rows.joinToString(",")
    }
    T(stringResource(R.string.lyrics_sources_desc), Modifier.padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 4.dp), size = 12.5.sp, color = Ink.dim, lines = 6, height = 16.5.sp)
    rows.forEachIndexed { i, name ->
        key(name) {
            val on = name !in Prefs.sourcesOff
            Row(
                Modifier.zIndex(if (held == name) 1f else 0f).graphicsLayer { translationY = if (held == name) shift else 0f }
                    .then(if (held == name) Modifier.background(Ink.menu.copy(alpha = 0.9f), CardShape) else Modifier).fillMaxWidth().height(44.dp)
                    // The last one stays on.
                    .toggleable(on, null, Press, enabled = !on || Prefs.sourcesOff.size < LYRIC_SOURCES.size - 1, role = Role.Switch) { Prefs.lyricOff = Prefs.sourcesOff.flip(name) }
                    .semantics { customActions = listOf(CustomAccessibilityAction(higher) { put(name, i - 1); keep(); true }, CustomAccessibilityAction(lower) { put(name, i + 1); keep(); true }) }
                    .padding(start = 6.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).pointerInput(name) {
                        awaitEachGesture {
                            // Taken at once, so the page behind doesn't scroll.
                            val down = awaitFirstDown().also { it.consume() }
                            held = name
                            shift = 0f
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            verticalDrag(down.id) {
                                shift += it.positionChange().y
                                it.consume()
                                val from = rows.indexOf(name)
                                val to = (from + (shift / rowPx).roundToInt()).coerceIn(rows.indices)
                                if (to != from) {
                                    put(name, to)
                                    shift -= (to - from) * rowPx
                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                            }
                            held = null
                            shift = 0f
                            keep()
                        }
                    },
                    Alignment.Center,
                ) { Icon(Glyph.GripVertical, size = 18.dp, color = Ink.dim) }
                T(name, Modifier.weight(1f).padding(start = 4.dp), size = 15.sp, weight = FontWeight.Medium, color = if (on) Ink.text else Ink.dim)
                Switch(on)
            }
        }
    }
}
