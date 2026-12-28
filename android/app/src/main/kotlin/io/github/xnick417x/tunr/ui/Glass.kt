package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// What lies behind the glass: drawn once for itself, and again, blurred, in each pane.
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

// The player's own background, for what moves over its lists.
val LocalStage = staticCompositionLocalOf<Backdrop?> { null }

// Light glass, as the lists' own panels.
@Composable
fun Modifier.veiled(shape: Shape) = glass(shape, Ink.fillStrong.compositeOver(Ink.bg.copy(alpha = 0.35f)))

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

fun Modifier.behindGlass(b: Backdrop) = onGloballyPositioned { b.origin = it.positionInRoot() }.drawWithContent {
    b.layer.record { this@drawWithContent.drawContent() }
    drawLayer(b.layer)
}

@Composable
fun Modifier.glass(shape: Shape, tint: Color = Themes.now.barColor, blur: Dp = 28.dp): Modifier {
    val behind = LocalBackdrop.current ?: return clip(shape).drawBehind { drawRect(Ink.menu) }
    val pane = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { at = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            pane.renderEffect = BlurEffect(blur.toPx(), blur.toPx(), TileMode.Clamp)
            val from = behind.origin - at
            pane.record { translate(from.x, from.y) { drawLayer(behind.layer) } }
            drawRect(Ink.bg)
            drawLayer(pane)
            drawRect(tint)
        }
        .border(0.8.dp, Themes.now.edgeBrush, shape)
}
