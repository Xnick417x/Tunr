package io.github.xnick417x.tunr.ui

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
import androidx.compose.ui.zIndex
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.LYRIC_SOURCES
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.play.Playback
import kotlin.math.roundToInt

private val WEIGHTS = listOf(0 to R.string.settings_theme_default, 400 to R.string.settings_weight_regular, 500 to R.string.settings_weight_medium, 600 to R.string.settings_weight_semibold, 800 to R.string.settings_weight_bold)
private val SIDES = listOf("" to R.string.settings_theme_default, "left" to R.string.align_left, "center" to R.string.settings_centre, "right" to R.string.align_right)
private val MOVES = listOf("glide" to R.string.move_glide, "spring" to R.string.move_spring, "fade" to R.string.move_fade)
private val LANGUAGES = "ar bg bn ca cs da de el en es et fa fi fil fr he hi hr hu id it ja ko lt lv ms nl no pl pt ro ru sk sl sr sv sw ta te th tr uk ur vi zh-CN zh-TW".split(' ')

@Composable
fun LyricsScreen() {
    // The playing song gets its lyrics again once the sources are settled.
    val before = remember { Prefs.sources to Prefs.sourcesOff }
    DisposableEffect(Unit) { onDispose { if (before != Prefs.sources to Prefs.sourcesOff) Lyric.load(Playback.track, again = true) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item { TopLine(stringResource(R.string.settings_lyrics)) }
        item { Preview() }
        section(R.string.settings_section_text) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                T(stringResource(R.string.lyrics_size), size = 15.sp, weight = FontWeight.Medium)
                Slider(Prefs.lyricSize, 0.7f..1.5f, stringResource(R.string.lyrics_size), step = 0.05f) { Prefs.lyricSize = it }
            }
            Choice(stringResource(R.string.settings_line_weight), WEIGHTS.map { stringResource(it.second) }, WEIGHTS.indexOfFirst { it.first == Prefs.lyricWeight }) { Prefs.lyricWeight = WEIGHTS[it].first }
            Choice(stringResource(R.string.lyrics_align), SIDES.map { stringResource(it.second) }, SIDES.indexOfFirst { it.first == Prefs.lyricAlign }) { Prefs.lyricAlign = SIDES[it].first }
            Choice(stringResource(R.string.line_spacing), listOf(R.string.spacing_tight, R.string.settings_theme_default, R.string.spacing_wide).map { stringResource(it) }, Prefs.lyricRoom) { Prefs.lyricRoom = it }
        }
        section(R.string.settings_section_motion) {
            Choice(stringResource(R.string.movement), MOVES.map { stringResource(it.second) }, MOVES.indexOfFirst { it.first == Prefs.lyricMove }) { Prefs.lyricMove = MOVES[it].first }
            Choice(stringResource(R.string.movement_speed), listOf(R.string.speed_slow, R.string.level_normal, R.string.speed_fast).map { stringResource(it) }, Prefs.lyricPace) { Prefs.lyricPace = it }
            Toggle(stringResource(R.string.keep_screen_on), null, Prefs.keepScreenOn) { Prefs.keepScreenOn = it }
        }
        section(R.string.settings_lyrics_timing) {
            Stepper(stringResource(R.string.settings_timing_offset), Prefs.lyricShift, stringResource(R.string.settings_timing_offset_desc)) { Prefs.lyricShift = it.coerceIn(-3_000, 3_000) }
            Stepper(stringResource(R.string.settings_word_synced_trim), Prefs.wordShift, stringResource(R.string.settings_word_synced_trim_desc)) { Prefs.wordShift = it.coerceIn(-3_000, 3_000) }
            Stepper(stringResource(R.string.settings_line_synced_trim), Prefs.lineShift, stringResource(R.string.settings_line_synced_trim_desc)) { Prefs.lineShift = it.coerceIn(-3_000, 3_000) }
        }
        section(R.string.settings_lyrics_sources) { Sources() }
        section(R.string.settings_section_translation) {
            Toggle(stringResource(R.string.show_translation), null, Prefs.translate) { Prefs.translate = it }
            if (Prefs.translate) {
                Toggle(stringResource(R.string.translate_all), stringResource(R.string.translate_all_desc), Prefs.translateAll) { Prefs.translateAll = it }
                val (phone, none) = stringResource(R.string.phone_language) to stringResource(R.string.settings_translate_fallback_none)
                val (into, other, skip) = Triple(stringResource(R.string.settings_translate_into), stringResource(R.string.settings_translate_fallback), stringResource(R.string.settings_skip_translation))
                Action(Glyph.Languages, into, Prefs.translateTo.ifEmpty { null }?.let(::languageName) ?: phone) {
                    Sheets.show { Languages(into, LANGUAGES, setOf(Prefs.translateTo) - "", phone) { Prefs.translateTo = it; Sheets.close() } }
                }
                Action(Glyph.Languages, other, Prefs.translateBack.ifEmpty { null }?.let(::languageName) ?: stringResource(R.string.settings_translate_fallback_desc)) {
                    Sheets.show { Languages(other, LANGUAGES, setOf(Prefs.translateBack) - "", none) { Prefs.translateBack = it; Sheets.close() } }
                }
                Action(Glyph.Languages, skip, Prefs.untranslated.map(::languageName).sorted().joinToString(", ").ifEmpty { none }) {
                    Sheets.show { Languages(skip, LANGUAGES, Prefs.untranslated) { Prefs.translateSkip = Prefs.untranslated.flip(it) } }
                }
            }
            Toggle(stringResource(R.string.show_romanization), null, Prefs.romanize) { Prefs.romanize = it }
            if (Prefs.romanize) {
                Toggle(stringResource(R.string.settings_roman_only), stringResource(R.string.settings_roman_only_desc), Prefs.romanOnly) { Prefs.romanOnly = it }
                Action(Glyph.Languages, stringResource(R.string.keep_script), Prefs.scripts.map(::languageName).sorted().joinToString(", ").ifEmpty { stringResource(R.string.keep_script_desc) }) { Sheets.show { ScriptsSheet() } }
            }
        }
    }
}

// A few lines as the player shows them: of the playing song, or the names of songs played before.
@Composable
private fun Preview() {
    val words = Lyric.now?.lines.orEmpty().map { it.text }.filter { it.isNotBlank() }.take(3).ifEmpty { Local.history.take(3).map { it.title } }
    if (words.isEmpty()) return
    val look = Themes.now
    val side = side(false)
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).padding(vertical = 10.dp), horizontalAlignment = side.column) {
        words.forEachIndexed { i, w -> BasicText(w, Modifier.padding(horizontal = 16.dp, vertical = (look.lyricGap * lyricRoom()).dp), lyricStyle(look, side).copy(color = if (i == 0) look.sung(null) else look.unsung(null)), overflow = TextOverflow.Ellipsis, maxLines = 1) }
    }
}

@Composable
fun Stepper(title: String, ms: Int, about: String? = null, onChange: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 10.dp)) {
        T(title, size = 15.sp, weight = FontWeight.Medium, lines = 2, height = 19.sp)
        if (about != null) T(about, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim, lines = 4, height = 16.5.sp)
    }
    Pill("−", small = true) { onChange(ms - 100) }
    T("%+.1f s".format(ms / 1000f), Modifier.padding(horizontal = 10.dp), size = 13.sp, color = Ink.dim)
    Pill("+", small = true) { onChange(ms + 100) }
}

@Composable
private fun Sources() {
    var rows by remember { mutableStateOf(Prefs.sources) }
    var held by remember { mutableStateOf<String?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val rowPx = with(LocalDensity.current) { 50.dp.toPx() }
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
                    .then(if (held == name) Modifier.background(Ink.menu.copy(alpha = 0.9f), CardShape) else Modifier).fillMaxWidth().height(50.dp)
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
