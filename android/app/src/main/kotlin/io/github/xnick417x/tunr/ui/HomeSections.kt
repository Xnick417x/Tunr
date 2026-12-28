package io.github.xnick417x.tunr.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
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
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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

    // What stands for a section in the list: its first cover.
    fun cover(s: Shelf) = s.kind.cards?.firstOrNull { it.thumbs.isNotEmpty() }?.thumbs ?: s.kind.songs?.tracks?.firstOrNull { it.thumbs.isNotEmpty() }?.thumbs.orEmpty()

    // The pages whose next part is being asked for, and the one that didn't get it.
    private val asked = mutableListOf<HomePage>()
    var stuck by mutableStateOf<Pair<HomePage, EngineError>?>(null)
        private set

    fun problem(page: HomePage) = stuck?.takeIf { it.first === page }?.second

    // The next part of Home, behind what's there.
    fun more(load: Load<HomePage>) {
        val page = load.value ?: return
        val next = page.continuation ?: return
        if (asked.any { it === page }) return
        asked += page
        stuck = null
        ui.launch {
            try {
                val p = Engine.ask<HomePage>("home", "continuation" to next)
                if (load.value === page) load.value = page.copy(shelves = page.shelves + p.shelves, continuation = p.continuation, unwanted = p.unwanted)
            } catch (e: EngineError) {
                stuck = page to e
            } finally {
                asked.removeAll { it === page }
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
        item(key = "top") { TopLine(stringResource(R.string.home_sections)) }
        item(key = "about") { T(stringResource(R.string.home_sections_about), Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), size = 13.5.sp, color = Ink.dim, lines = 4, height = 18.5.sp) }
        val problem = load.problem
        if (page != null) {
            val covers = page.shelves.associate { it.title to HomeOrder.cover(it) }
            val hidden = HomeOrder.hidden
            val shown = HomeOrder.arranged(page.shelves.map { it.title }.distinct(), HomeOrder.order) { it } - hidden.toSet()
            if (shown.isNotEmpty()) item(key = "rows") { Shown(shown, covers) }
            if (hidden.isNotEmpty()) item(key = "hidden") {
                Column {
                    T(stringResource(R.string.home_sections_hidden), Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp), size = 13.sp, weight = FontWeight.SemiBold, color = Ink.dim)
                    Panel { hidden.forEach { name -> key(name) { SectionRow(name, covers[name].orEmpty(), false) } } }
                }
            }
        } else if (problem != null) item(key = "problem") { Problem(problem) { load.refresh() } }
        val stuck = page?.let(HomeOrder::problem)
        if (stuck != null) item(key = "stuck") { Problem(stuck) { HomeOrder.more(load) } }
        else if (page == null && problem == null || page?.continuation != null) item(key = "wait") { Waiting(Modifier.height(80.dp)) }
        else if (page != null) item(key = "reset") {
            val done = stringResource(R.string.home_sections_reset_done)
            val undo = stringResource(R.string.undo)
            Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), Alignment.Center) {
                Pill(stringResource(R.string.home_sections_reset), glyph = Glyph.RotateCcw, small = true) {
                    val (order, hidden) = Prefs.homeOrder to Prefs.homeHidden
                    HomeOrder.reset()
                    Toasts.show(done, undo) {
                        Prefs.homeOrder = order
                        Prefs.homeHidden = hidden
                    }
                }
            }
        }
    }
}

private val ROW = 60.dp

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).animateContentSize(tween(220)).padding(vertical = 4.dp), content = content)

// The sections Home has, to move by their handles. The others make room while one is held.
@Composable
private fun Shown(rows: List<String>, covers: Map<String, List<Thumb>>) {
    var held by remember { mutableStateOf<String?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    val now by rememberUpdatedState(rows)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val rowPx = with(LocalDensity.current) { ROW.toPx() }
    val (higher, lower) = stringResource(R.string.settings_higher) to stringResource(R.string.settings_lower)
    val from = rows.indexOf(held)
    fun target(at: Int) = (at + (shift / rowPx).roundToInt()).coerceIn(now.indices)
    fun put(name: String, to: Int) {
        if (name in now && to in now.indices) HomeOrder.move(now.toMutableList().apply { add(to, removeAt(indexOf(name))) })
    }
    Panel {
        rows.forEachIndexed { i, name ->
            key(name) {
                val lifted = held == name
                val to = if (from >= 0) target(from) else -1
                val aside by animateFloatAsState(if (from < 0 || lifted) 0f else if (i in (from + 1)..to) -rowPx else if (i in to until from) rowPx else 0f, if (from >= 0) tween(180) else snap(), label = "aside")
                val look = if (lifted) Modifier.clip(CardShape).background(Ink.bg).background(LocalAccent.current.copy(alpha = 0.24f)).border(0.8.dp, Themes.now.edgeBrush, CardShape) else Modifier
                SectionRow(name, covers[name].orEmpty(), true, Modifier.zIndex(if (lifted) 1f else 0f).graphicsLayer { translationY = if (lifted) shift else aside }.then(look)
                    .semantics { customActions = listOf(CustomAccessibilityAction(higher) { put(name, i - 1); true }, CustomAccessibilityAction(lower) { put(name, i + 1); true }) }) {
                    Box(
                        Modifier.size(48.dp, ROW).pointerInput(name, rowPx) {
                            awaitEachGesture {
                                // Taken at once, so the page behind doesn't scroll.
                                val down = awaitFirstDown().also { it.consume() }
                                val at = now.indexOf(name)
                                if (held in now || at < 0) return@awaitEachGesture
                                held = name
                                shift = 0f
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                verticalDrag(down.id) {
                                    val was = target(at)
                                    shift = (shift + it.positionChange().y).coerceIn(-at * rowPx, (now.lastIndex - at) * rowPx)
                                    it.consume()
                                    if (target(at) != was) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                                val end = target(at)
                                scope.launch {
                                    try {
                                        animate(shift, (end - at) * rowPx, animationSpec = tween(120)) { v, _ -> shift = v }
                                    } finally {
                                        if (end != at) put(name, end)
                                        held = null
                                        shift = 0f
                                    }
                                }
                            }
                        },
                        Alignment.Center,
                    ) { Icon(Glyph.GripVertical, size = 18.dp, color = Ink.dim) }
                }
            }
        }
    }
}

// A section with its first cover, and the button that takes it off Home or brings it back.
@Composable
private fun SectionRow(name: String, cover: List<Thumb>, on: Boolean, modifier: Modifier = Modifier, handle: @Composable () -> Unit = {}) = Row(modifier.fillMaxWidth().height(ROW).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val label = stringResource(if (on) R.string.ui_remove else R.string.settings_hidden_home_show) + ": " + name
    val back = if (on) Ink.red else LocalAccent.current
    val mark = if (on || back.luminance() < 0.4f) Color.White else Color.Black
    Box(Modifier.size(44.dp).clip(CircleShape).semantics { contentDescription = label }.tap { HomeOrder.hide(name, on) }, Alignment.Center) {
        Canvas(Modifier.size(22.dp)) {
            val arm = 5.dp.toPx()
            drawCircle(back)
            drawLine(mark, center - Offset(arm, 0f), center + Offset(arm, 0f), 2.4.dp.toPx(), StrokeCap.Round)
            if (!on) drawLine(mark, center - Offset(0f, arm), center + Offset(0f, arm), 2.4.dp.toPx(), StrokeCap.Round)
        }
    }
    Cover(cover, 42.dp, Modifier.padding(start = 4.dp).size(42.dp).alpha(if (on) 1f else 0.55f), ThumbShape)
    T(name, Modifier.weight(1f).padding(horizontal = 12.dp), size = 15.sp, weight = FontWeight.Medium, color = if (on) Ink.text else Ink.dim)
    handle()
}
