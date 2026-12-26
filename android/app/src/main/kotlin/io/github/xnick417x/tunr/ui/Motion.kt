package io.github.xnick417x.tunr.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.sign

// How everything moves: quick off the finger, then settling softly.
object Motion {
    private val ease = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    fun <T> page(): FiniteAnimationSpec<T> = tween(480, easing = ease)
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

// Gives under the finger and springs back.
@Composable
fun Modifier.squeeze(touch: InteractionSource, to: Float = 0.94f): Modifier {
    val down by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) to else 1f, if (down) spring(1f, 1_400f) else Motion.bounce(), label = "squeeze")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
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
