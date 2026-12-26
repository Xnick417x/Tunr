package io.github.xnick417x.tunr.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import kotlin.math.roundToInt

// Follows the finger from wherever it lands. "onEnd" runs once it's lifted.
@Composable
fun Slider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    label: String,
    modifier: Modifier = Modifier,
    step: Float = 0f,
    color: Color = Ink.bright,
    thick: Dp = 4.dp,
    thumb: Boolean = true,
    band: List<Color> = emptyList(),
    onEnd: (Float) -> Unit = {},
    onChange: (Float) -> Unit,
) {
    val long = range.endInclusive - range.start
    var held by remember { mutableStateOf(false) }
    val grip by animateFloatAsState(if (held) 1f else 0f, Motion.settle(), label = "grip")
    val change by rememberUpdatedState(onChange)
    val end by rememberUpdatedState(onEnd)
    fun at(x: Float, width: Int): Float {
        val v = range.start + (x / width).coerceIn(0f, 1f) * long
        return if (step > 0) (range.start + ((v - range.start) / step).roundToInt() * step).coerceIn(range) else v
    }
    Canvas(
        modifier.fillMaxWidth().height(36.dp).progressSemantics(value, range).semantics {
            contentDescription = label
            setProgress { v ->
                change(v.coerceIn(range))
                end(v.coerceIn(range))
                true
            }
        }.pointerInput(range, step) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var last = at(down.position.x, size.width)
                held = true
                change(last)
                horizontalDrag(down.id) {
                    last = at(it.position.x, size.width)
                    change(last)
                    it.consume()
                }
                held = false
                end(last)
            }
        },
    ) {
        val part = if (long > 0) ((value - range.start) / long).coerceIn(0f, 1f) else 0f
        val w = lerp(thick, maxOf(7.dp, thick + 2.dp), grip).toPx()
        val y = size.height / 2
        val x = w / 2 + (size.width - w) * part
        drawLine(Ink.veil(0.2f), Offset(w / 2, y), Offset(size.width - w / 2, y), w, StrokeCap.Round)
        val paint = if (band.size > 1) Brush.horizontalGradient(band, 0f, size.width) else SolidColor(color)
        drawLine(paint, Offset(w / 2, y), Offset(x, y), w, StrokeCap.Round)
        if (thumb || grip > 0f) drawCircle(paint, lerp(if (thumb) 6.dp else 0.dp, 9.dp, grip).toPx(), Offset(x.coerceIn(6.dp.toPx(), size.width - 6.dp.toPx()), y))
    }
}
