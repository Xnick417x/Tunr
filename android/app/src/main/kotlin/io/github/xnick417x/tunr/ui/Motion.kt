package io.github.xnick417x.tunr.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import io.github.xnick417x.tunr.data.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// How everything moves: quick off the finger, then settling softly.
object Motion {
    private val ease = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    fun <T> page(): FiniteAnimationSpec<T> = tween(480, easing = ease)

    // The cover on its way back from the lyrics, slow enough to follow.
    fun <T> back(): FiniteAnimationSpec<T> = tween(560, easing = CubicBezierEasing(0.4f, 0f, 0.15f, 1f))
    fun <T> settle(): FiniteAnimationSpec<T> = spring(0.86f, 340f)
    fun <T> bounce(): FiniteAnimationSpec<T> = spring(0.5f, 420f)

    // The point in time at which a page has come this far, so it can follow a finger.
    fun timeAt(part: Float): Float {
        var (low, high) = 0f to 1f
        repeat(14) { ((low + high) / 2).let { if (ease.transform(it) < part) low = it else high = it } }
        return high
    }
}

@Composable
fun rememberTouch() = remember { MutableInteractionSource() }

// Gives under the finger and springs back, and pops when its key changes. It only gets a layer while it moves.
fun Modifier.squeeze(touch: InteractionSource, to: Float = 0.92f, pop: Any? = null): Modifier = this then Squeeze(touch, to, pop)

private data class Squeeze(val touch: InteractionSource, val to: Float, val pop: Any?) : ModifierNodeElement<SqueezeNode>() {
    override fun create() = SqueezeNode(touch, to, pop)
    override fun update(node: SqueezeNode) = node.change(this)
}

private class SqueezeNode(private var touch: InteractionSource, private var to: Float, private var pop: Any?) : Modifier.Node(), LayoutModifierNode {
    private val scale = Animatable(1f)
    private var job: Job? = null

    override fun onAttach() = listen()

    fun change(e: Squeeze) {
        to = e.to
        if (e.touch !== touch) {
            touch = e.touch
            listen()
        }
        if (e.pop != pop) {
            pop = e.pop
            coroutineScope.launch {
                scale.snapTo(0.5f)
                scale.animateTo(1f, spring(0.38f, 420f))
            }
        }
    }

    private fun listen() {
        job?.cancel()
        job = coroutineScope.launch {
            var down: Job? = null
            var up: Job? = null
            touch.interactions.collect {
                // A quick tap is over before a frame is drawn, so the way down is always finished first.
                if (it is PressInteraction.Press) {
                    up?.cancel()
                    down = launch { scale.animateTo(to, tween(90)) }
                } else if (it is PressInteraction.Release || it is PressInteraction.Cancel) up = launch {
                    down?.join()
                    scale.animateTo(1f, Motion.bounce())
                }
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val it = measurable.measure(constraints)
        return layout(it.width, it.height) {
            if (scale.value == 1f) it.place(0, 0) else it.placeWithLayer(0, 0) {
                scaleX = scale.value
                scaleY = scale.value
            }
        }
    }
}

// Whose turn it is while a page fills up. What comes later, by scrolling, is just there.
class Arrivals(private var filled: Boolean = false) {
    private var began = 0L
    private var count = 0

    fun turn(): Long {
        val now = SystemClock.uptimeMillis()
        if (began == 0L) began = now
        if (now - began > 400) filled = true
        return if (filled) -1L else minOf(count++, 12) * 40L
    }

    companion object {
        // A page gone back to doesn't fill up again.
        val Kept = Saver<Arrivals, Boolean>({ it.began > 0L || it.filled }, { Arrivals(it) })
    }
}

val LocalArrivals = staticCompositionLocalOf<Arrivals?> { null }

// Comes up into its place while its page fills up.
@Composable
fun Modifier.arrive(): Modifier {
    val all = LocalArrivals.current ?: return this
    val wait = remember { all.turn() }
    return if (wait < 0) this else this then Arrive(wait)
}

private data class Arrive(val wait: Long) : ModifierNodeElement<ArriveNode>() {
    override fun create() = ArriveNode(wait)
    override fun update(node: ArriveNode) {}
}

private class ArriveNode(private val wait: Long) : Modifier.Node(), LayoutModifierNode {
    private val come = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            delay(wait)
            come.animateTo(1f, spring(0.78f, 240f))
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val it = measurable.measure(constraints)
        return layout(it.width, it.height) {
            if (come.value == 1f) it.place(0, 0) else it.placeWithLayer(0, 0) {
                alpha = (come.value * 1.4f).coerceIn(0f, 1f)
                translationY = (1f - come.value) * 40.dp.toPx()
                scaleX = 0.93f + 0.07f * come.value
                scaleY = scaleX
            }
        }
    }
}

// A fade without a visible beginning or end, from whole to nothing. Solid keeps it whole.
fun melt(from: Float, to: Float = 1f, solid: Float = 0f): Brush = Brush.verticalGradient(*melting(from, to, solid))

// The same towards the side a line of text ends on.
fun Modifier.meltsAcross(from: Float) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val steps = melting(from, 1f, 0f)
    val left = layoutDirection == LayoutDirection.Rtl
    val brush = Brush.horizontalGradient(*steps, startX = if (left) size.width else 0f, endX = if (left) 0f else size.width)
    onDrawWithContent {
        drawContent()
        drawRect(brush, blendMode = BlendMode.DstIn)
    }
}

private fun melting(from: Float, to: Float, solid: Float): Array<Pair<Float, Color>> {
    val steps = Array(33) {
        val x = it / 32f
        from + (to - from) * x to Color.Black.copy(alpha = lerp(1f - x * x * x * (x * (x * 6f - 15f) + 10f), 1f, solid))
    }
    return steps
}

// Part of a layer: what is between two sides, from its top to a height, with round corners.
class Cut(val left: Float, val right: Float, val height: Float, val round: Float, val top: Float = 0f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(left, top, right, top + height, round, round))
}

// Where something is on the screen, worked out only when it's asked for.
class Place {
    internal var node: Modifier.Node? = null
    val rect get() = node?.takeIf { it.isAttached }?.requireLayoutCoordinates()?.let { Rect(it.positionInRoot(), it.size.toSize()) }
}

// The page that opens grows out of this row, and folds back into it.
fun Place.opens(open: () -> Unit) = Nav.from(rect?.let { Nav.Origin(it, emptyList(), false, row = true) }, open)

fun Modifier.at(p: Place): Modifier = this then Placed(p)

private data class Placed(val place: Place) : ModifierNodeElement<PlacedNode>() {
    override fun create() = PlacedNode().also { place.node = it }
    override fun update(node: PlacedNode) {
        place.node = node
    }
}

private class PlacedNode : Modifier.Node()

// The cover of a tapped song on its way to the player.
object Fly {
    class Trip(val track: Track, val from: Rect, val at: Long = SystemClock.uptimeMillis())

    private var next: Trip? = null
    var now by mutableStateOf<Trip?>(null)
        private set

    var landed by mutableStateOf(false)

    fun ready(t: Track, from: Rect?) {
        next = from?.takeIf { it.width > 0f }?.let { Trip(t, it) }
    }

    // Only once the tapped song is really the one that plays.
    fun started(t: Track?) {
        now = next?.takeIf { it.track.id == t?.id && SystemClock.uptimeMillis() - it.at < 2_000 }
        next = null
        landed = false
    }

    fun land(t: Trip) {
        if (now === t) now = null
    }
}

@Composable
fun FlyHost() {
    val trip = Fly.now ?: return
    key(trip) {
        val way = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            withFrameNanos {}
            way.animateTo(1f, tween(740, easing = CubicBezierEasing(0.45f, 0f, 0.15f, 1f)))
            // Both are there for a moment, so nothing blinks.
            Fly.landed = true
            repeat(3) { withFrameNanos {} }
            Fly.land(trip)
        }
        val window = LocalWindowInfo.current.containerSize
        val density = LocalDensity.current
        val side = with(density) { trip.from.width.toDp() }
        Cover(trip.track.thumbs, side, Modifier.size(side).graphicsLayer {
            val p = way.value
            val goal = (if (Nav.player) Mini.head else Mini.cover).takeIf { it.width > 0f } ?: Rect(Offset(20.dp.toPx(), window.height - 170.dp.toPx()), Size(46.dp.toPx(), 46.dp.toPx()))
            val hop = sin(p * PI.toFloat())
            transformOrigin = TransformOrigin(0f, 0f)
            // Lifts off a little larger, then arcs down into place.
            val wide = lerp(trip.from.width, goal.width, p) * (1f + 0.35f * hop)
            scaleX = wide / size.width
            scaleY = scaleX
            translationX = lerp(trip.from.center.x, goal.center.x, p) - wide / 2 + hop * 36.dp.toPx()
            translationY = lerp(trip.from.center.y, goal.center.y, p) - wide / 2 - hop * 56.dp.toPx()
            shadowElevation = 18.dp.toPx() * hop
            shape = RoundedCornerShape(10.dp)
        }, CardShape, trip.track.id)
    }
}

// Lists go on a little past their end, heavier the further, and come back.
object Rubber : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = Effect()
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 11

    // How much of a pull still moves the list once it's this far out.
    fun give(out: Float, room: Float) = 0.5f * (1f - (abs(out) / (room * 0.34f).coerceAtLeast(1f))).coerceIn(0f, 1f)

    private class Effect : OverscrollEffect {
        private var out by mutableStateOf(Offset.Zero)
        private var room = IntSize(1, 1)

        override val isInProgress get() = out != Offset.Zero

        override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
            if (source != NestedScrollSource.UserInput) return performScroll(delta)
            // Going back first undoes what it was pulled out by.
            val back = Offset(undo(out.x, delta.x), undo(out.y, delta.y))
            out += back
            val rest = delta - back
            val over = rest - performScroll(rest)
            out += Offset(over.x * give(out.x, room.width.toFloat()), over.y * give(out.y, room.height.toFloat()))
            return delta
        }

        private fun undo(out: Float, by: Float) = if (out == 0f || out.sign == by.sign) 0f else by.sign * minOf(abs(by), abs(out))

        override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
            val left = if (out == Offset.Zero) velocity - performFling(velocity) else Velocity.Zero
            if (out == Offset.Zero && abs(left.x) + abs(left.y) < 200f) return
            val push = Offset((left.x * 0.22f).coerceIn(-2_600f, 2_600f), (left.y * 0.22f).coerceIn(-2_600f, 2_600f))
            animate(Offset.VectorConverter, out, Offset.Zero, push, spring(1f, 190f, Offset(0.5f, 0.5f))) { at, _ -> out = at }
        }

        override val node: DelegatableNode = object : Modifier.Node(), LayoutModifierNode {
            override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
                val it = measurable.measure(constraints)
                room = IntSize(it.width, it.height)
                return layout(it.width, it.height) {
                    it.placeWithLayer(0, 0) {
                        translationX = out.x
                        translationY = out.y
                    }
                }
            }
        }
    }
}

// A list that builds what comes next in spare moments, and keeps what just went.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberPageList() = rememberLazyListState(LazyLayoutCacheWindow(aheadFraction = 1f, behindFraction = 0.5f))
