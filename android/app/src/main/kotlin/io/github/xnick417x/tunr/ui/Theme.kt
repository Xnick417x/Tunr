package io.github.xnick417x.tunr.ui

import android.content.res.AssetManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.play.Now
import kotlinx.coroutines.launch

// The theme's colors.
object Ink {
    val bg get() = Themes.now.bgColor
    val text get() = Themes.now.textColor
    val dim get() = Themes.now.dimColor
    // The light on a glass edge, also for the words beside it.
    val soft get() = text.copy(alpha = 0.78f)
    val faint get() = Themes.now.faintColor
    val red = Color(0xFFFF3048)
    val menu get() = Themes.now.menuColor
    val fill get() = veil(0.08f)
    val fillStrong get() = veil(0.14f)
    val line get() = veil(0.10f)

    // The strongest color of the page: what buttons and full lines are drawn in.
    val bright get() = if (Themes.now.light) text else Color.White

    // A thin layer that stands out from the page: white on dark ones, black on light ones.
    fun veil(alpha: Float) = if (Themes.now.light) Color.Black.copy(alpha = alpha * 0.8f) else Color.White.copy(alpha = alpha)
}

object Fonts {
    private lateinit var families: Map<String, FontFamily>
    val text get() = of(Themes.now.font)
    lateinit var icons: FontFamily
        private set

    fun init(assets: AssetManager) {
        fun family(file: String, vararg faces: Pair<String, FontWeight>) = FontFamily(faces.map { (n, w) -> Font("$file-$n.ttf", assets, w) })
        val (regular, medium, semi) = Triple("Regular" to FontWeight.Normal, "Medium" to FontWeight.Medium, "SemiBold" to FontWeight.SemiBold)
        val (bold, extra) = ("Bold" to FontWeight.Bold) to ("ExtraBold" to FontWeight.ExtraBold)
        families = mapOf(
            "inter" to family("Inter", regular, medium, semi, extra),
            "google" to family("GoogleSansFlex", regular, medium, semi, bold),
            "figtree" to family("Figtree", regular, medium, semi, extra),
            "dm" to family("DMSans", regular, medium, semi, bold),
            "instrument" to family("InstrumentSans", regular, medium, semi),
        )
        icons = FontFamily(Font("icons.ttf", assets))
    }

    fun of(name: String) = families[name] ?: families.getValue("inter")
}

val LocalAccent = staticCompositionLocalOf { Ink.red }

@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 14.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Ink.text,
    lines: Int = 1,
    align: TextAlign = TextAlign.Start,
    height: TextUnit = TextUnit.Unspecified,
) = BasicText(
    text,
    modifier,
    TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = Fonts.text, textAlign = align, lineHeight = height),
    overflow = TextOverflow.Ellipsis,
    maxLines = lines,
)

@Composable
fun Icon(glyph: String, modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Ink.text, shadow: Shadow? = null, fill: Color? = null) {
    drawnFor(glyph)?.let { return DrawnIcon(it, modifier, size, color, shadow, fill) }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        // Icons keep their size whatever the phone's font size is.
        val px = with(LocalDensity.current) { size.toSp() }
        BasicText(glyph, Modifier.clearAndSetSemantics {}, TextStyle(color = color, fontSize = px, fontFamily = Fonts.icons, lineHeight = px, shadow = shadow))
    }
}

// A pressed control lights up a little.
object Press : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 7

    private class Node(private val source: InteractionSource) : androidx.compose.ui.Modifier.Node(), DrawModifierNode {
        private val lit = Animatable(0f)

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    if (it is PressInteraction.Press) launch { lit.animateTo(1f, tween(70)) }
                    else launch {
                        // Seen after a quick tap too.
                        if (lit.value < 1f) lit.animateTo(1f, tween(70))
                        lit.animateTo(0f, tween(320))
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (lit.value > 0f) drawRect(Ink.veil(0.10f * lit.value))
        }
    }
}

@Composable
fun Modifier.tap(label: String? = null, enabled: Boolean = true, role: Role? = Role.Button, hold: (() -> Unit)? = null, touch: MutableInteractionSource? = null, onTap: () -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    return combinedClickable(
        interactionSource = touch,
        indication = Press,
        enabled = enabled,
        onClickLabel = label,
        role = role,
        onLongClick = hold?.let {
            {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                it()
            }
        },
        onClick = onTap,
    )
}

@Composable
fun IconButton(glyph: String, label: String, modifier: Modifier = Modifier, size: Dp = 44.dp, icon: Dp = 21.dp, color: Color = Ink.text, enabled: Boolean = true, shadow: Shadow? = null, fill: Color? = null, hold: (() -> Unit)? = null, onTap: () -> Unit) {
    val touch = rememberTouch()
    var taps by remember { mutableIntStateOf(0) }
    val ink by animateColorAsState(if (enabled) color else color.copy(alpha = 0.35f), label = "ink")
    // Pops when it comes to mean something else, such as shuffle being on.
    Box(modifier.squeeze(touch, 0.78f, label).size(size).clip(CircleShape).semantics { contentDescription = label }.tap(enabled = enabled, hold = hold, touch = touch) {
        taps++
        onTap()
    }, Alignment.Center) {
        CompositionLocalProvider(LocalTaps provides taps) { Icon(glyph, size = icon, color = ink, shadow = shadow, fill = fill) }
    }
}

// Keeps a white button readable on any picture.
val OnPicture = Shadow(Color.Black.copy(alpha = 0.6f), Offset.Zero, 14f)

// Skipping throws its arrow the way the songs go.
@Composable
fun SkipButton(ahead: Boolean, size: Dp, icon: Dp, color: Color = Ink.text) {
    val shift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val label = stringResource(if (ahead) R.string.ui_next else R.string.ui_previous)
    IconButton(if (ahead) Glyph.SkipForward else Glyph.SkipBack, label, Modifier.graphicsLayer { translationX = shift.value * size.toPx() }, size, icon, color) {
        scope.launch {
            shift.animateTo(if (ahead) 0.24f else -0.24f, tween(100))
            shift.animateTo(0f, spring(0.36f, 380f))
        }
        if (ahead) Now.next() else Now.previous()
    }
}

val CardShape get() = Themes.now.card
val ThumbShape get() = Themes.now.thumb
val PanelShape get() = Themes.now.panel
val BarShape get() = Themes.now.barShape
