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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.HomePage
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Shelf
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.json
import kotlin.math.roundToInt

// Home's sections as the listener wants them. They are known by their titles, the only name YouTube Music gives them.
object HomeOrder {
    val order get() = names(Prefs.homeOrder)
    val hidden get() = names(Prefs.homeHidden)
    val touched get() = Prefs.homeOrder.isNotEmpty() || Prefs.homeHidden.isNotEmpty()

    private fun names(text: String): List<String> = if (text.isEmpty()) emptyList() else runCatching { json.decodeFromString<List<String>>(text) }.getOrDefault(emptyList())

    private fun text(names: List<String>) = if (names.isEmpty()) "" else json.encodeToString(names.take(100))

    fun shown(all: List<Shelf>): List<Shelf> = if (!touched) all else hidden.toSet().let { h -> arranged(all, order) { it.title }.filter { it.title !in h } }

    // Those that were moved share the places they have among themselves, so a new section stays where it came.
    fun <T> arranged(all: List<T>, order: List<String>, name: (T) -> String): List<T> {
        val place = order.withIndex().associate { it.value to it.index }
        val known = all.filter { name(it) in place }.sortedBy { place.getValue(name(it)) }.iterator()
        return all.map { if (name(it) in place) known.next() else it }
    }

    // A section that isn't there today stays behind the one it was behind.
    fun merged(rows: List<String>, before: List<String>): List<String> {
        val all = rows.toMutableList()
        before.forEachIndexed { i, name ->
            if (name in all) return@forEachIndexed
            all.add(all.indexOf(before.getOrNull(i - 1)) + 1, name)
        }
        return all
    }

    fun move(rows: List<String>) {
        Prefs.homeOrder = text(merged(rows, order))
    }

    fun hide(name: String, on: Boolean) {
        Prefs.homeHidden = text(if (on) hidden + name else hidden - name)
    }

    fun reset() {
        Prefs.homeOrder = ""
        Prefs.homeHidden = ""
    }

    private var busy = false

    // The next part of Home, behind what's there.
    fun more(load: Load<HomePage>) {
        val page = load.value ?: return
        val next = page.continuation ?: return
        if (busy) return
        busy = true
        act {
            try {
                val p = Engine.ask<HomePage>("home", "continuation" to next)
                if (load.value === page) load.value = page.copy(shelves = page.shelves + p.shelves, continuation = p.continuation, unwanted = p.unwanted)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun HomeSectionsScreen() {
    val load = rememberLoad("home/null") { Engine.ask<HomePage>("home", "params" to null) }
    LaunchedEffect(load.value) { HomeOrder.more(load) }
    val page = load.value
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item(key = "top") { TopLine(stringResource(R.string.home_sections)) { if (HomeOrder.touched) Pill(stringResource(R.string.ui_back_normal), small = true) { HomeOrder.reset() } } }
        item(key = "about") { T(stringResource(R.string.home_sections_about), Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), size = 13.5.sp, color = Ink.dim, lines = 4, height = 18.5.sp) }
        val problem = load.problem
        if (page != null) item(key = "rows") { Rows(HomeOrder.arranged(page.shelves.map { it.title }.distinct(), HomeOrder.order) { it }.let { here -> here + (HomeOrder.hidden - here.toSet()) }) }
        else if (problem != null) item(key = "problem") { Problem(problem) { load.refresh() } }
        if (page == null && problem == null || page?.continuation != null) item(key = "wait") { Waiting(Modifier.height(80.dp)) }
    }
}

@Composable
private fun Rows(all: List<String>) {
    var rows by remember(all) { mutableStateOf(all) }
    var held by remember { mutableStateOf<String?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    val hidden = HomeOrder.hidden
    val haptic = LocalHapticFeedback.current
    val rowPx = with(LocalDensity.current) { 48.dp.toPx() }
    val (higher, lower) = stringResource(R.string.settings_higher) to stringResource(R.string.settings_lower)
    fun put(name: String, to: Int) {
        if (to in rows.indices && name in rows) rows = rows.toMutableList().apply { add(to, removeAt(indexOf(name))) }
    }
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).padding(vertical = 4.dp)) {
        rows.forEachIndexed { i, name ->
            key(name) {
                val on = name !in hidden
                Row(
                    Modifier.zIndex(if (held == name) 1f else 0f).graphicsLayer { translationY = if (held == name) shift else 0f }
                        .then(if (held == name) Modifier.background(Ink.menu.copy(alpha = 0.9f), CardShape) else Modifier).fillMaxWidth().height(48.dp)
                        .toggleable(on, null, Press, role = Role.Switch) { HomeOrder.hide(name, !it) }
                        .semantics { customActions = listOf(CustomAccessibilityAction(higher) { put(name, i - 1); HomeOrder.move(rows); true }, CustomAccessibilityAction(lower) { put(name, i + 1); HomeOrder.move(rows); true }) }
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
                                    if (from >= 0 && to != from) {
                                        put(name, to)
                                        shift -= (to - from) * rowPx
                                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    }
                                }
                                held = null
                                shift = 0f
                                HomeOrder.move(rows)
                            }
                        },
                        Alignment.Center,
                    ) { Icon(Glyph.GripVertical, size = 18.dp, color = Ink.dim) }
                    T(name, Modifier.weight(1f).padding(start = 4.dp, end = 12.dp), size = 15.sp, weight = FontWeight.Medium, color = if (on) Ink.text else Ink.dim)
                    Switch(on)
                }
            }
        }
    }
}
