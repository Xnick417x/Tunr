package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.xnick417x.tunr.play.Now

// A theme in small: its player and lyrics side by side on its page, over its bar.
@Composable
fun ThemePreview(t: Theme, modifier: Modifier) = CompositionLocalProvider(LocalIcons provides t.icons) { Preview(t, modifier) }

@Composable
private fun Preview(t: Theme, modifier: Modifier) = Box(modifier.background(t.bgColor).clearAndSetSemantics {}) {
    val accent = Themes.accent(t)
    Backdrop(t, t.page, t.pageDim, 0.2f, accent)
    Column(Modifier.fillMaxSize().padding(8.dp), Arrangement.spacedBy(7.dp)) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(7.dp)) {
            Phone(t, accent) { SmallPlayer(t, accent) }
            Phone(t, accent) { SmallLyrics(t) }
        }
        SmallBar(t, accent)
    }
}

// What the theme has behind a page or the player.
@Composable
private fun BoxScope.Backdrop(t: Theme, kind: String, dim: Float, glow: Float, accent: Color) {
    val song = Now.track
    val art = Look.art
    when (kind) {
        "moving", "still" -> {
            val vivid = remember(t.vivid) { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(t.vivid) }) }
            Box(Modifier.matchParentSize().background(Color.Black))
            Image(remember(art) { art.backdrop.asImageBitmap() }, null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, alpha = art.dimmed(dim), colorFilter = vivid)
        }
        "accent" -> Box(Modifier.matchParentSize()) { Glow(accent, glow) }
        "cover" -> {
            if (song != null) Cover(song.thumbs, 180.dp, Modifier.matchParentSize(), RectangleShape, song.id)
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.66f)))
        }
        else -> t.washColor?.let { Box(Modifier.matchParentSize()) { Glow(it, 0.34f) } }
    }
}

@Composable
private fun RowScope.Phone(t: Theme, accent: Color, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val edge = (if (t.light) Color.Black else Color.White).copy(alpha = 0.12f)
    Box(Modifier.weight(1f).fillMaxHeight().clip(shape).background(t.bgColor).border(0.7.dp, edge, shape)) {
        Backdrop(t, t.back, t.backDim, 0.34f, accent)
        if (t.lightColors.isNotEmpty()) Canvas(Modifier.matchParentSize()) {
            t.lightColors.forEachIndexed { i, c ->
                val at = Offset(size.width * if (i % 2 == 0) 0.1f else 0.95f, size.height * if (i % 2 == 0) 0.3f else 0.62f)
                drawRect(Brush.radialGradient(listOf(c.copy(alpha = 0.22f), Color.Transparent), at, size.width * 0.85f))
            }
        }
        if (t.floating.isNotEmpty()) Canvas(Modifier.matchParentSize()) { lights(t, accent, 0.0) }
        Column(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
private fun ColumnScope.SmallPlayer(t: Theme, accent: Color) {
    val song = Now.track
    val record = t.cover == "record"
    // The cover runs into the background, or turns as a record.
    val melts = Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(melt(0.5f), blendMode = BlendMode.DstIn)
    }
    Box(Modifier.fillMaxWidth().weight(1f).then(if (record) Modifier.padding(top = 9.dp) else melts), Alignment.Center) {
        val fit = if (record) Modifier.fillMaxHeight().aspectRatio(1f, true) else Modifier.fillMaxSize()
        val shape = if (record) CircleShape else RectangleShape
        if (song != null) Cover(song.thumbs, 110.dp, fit, shape, song.id)
        else Box(fit.clip(shape).background(Brush.linearGradient(listOf(accent, t.menuColor))))
        if (record) Grooves(fit)
    }
    val left = t.title == "left"
    Column(Modifier.fillMaxWidth().padding(start = 7.dp, end = 7.dp, top = 4.dp, bottom = 8.dp), horizontalAlignment = if (left) Alignment.Start else Alignment.CenterHorizontally) {
        val font = Fonts.of(t.font)
        Small(song?.title ?: "Tunr", TextStyle(t.textColor, small(8.5f), FontWeight(t.titleWeight), fontFamily = font))
        Small(song?.artist?.ifEmpty { null } ?: "YouTube Music", TextStyle(t.dimColor, small(7f), fontFamily = font))
        Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(6.dp), Alignment.CenterStart) {
            val thick = (t.seekPx * 0.5f).dp
            val color = t.seekColor ?: accent
            val line = if (t.seekColors.size > 1) Brush.horizontalGradient(t.seekColors) else Brush.horizontalGradient(listOf(color, color))
            Box(Modifier.fillMaxWidth().height(thick).clip(CircleShape).background((if (t.light) Color.Black else Color.White).copy(alpha = 0.22f)))
            Row(Modifier.fillMaxWidth(0.55f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(thick).clip(CircleShape).background(line))
                if (t.seekThumb) Box(Modifier.size(5.dp).clip(CircleShape).background(t.seekColors.lastOrNull() ?: color))
            }
        }
        Row(Modifier.padding(top = 5.dp).align(Alignment.CenterHorizontally), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Icon(Glyph.SkipBack, size = 10.dp, color = t.textColor)
            val white = if (t.light) t.textColor else Color.White
            val back = if (t.play == "disc") white else if (t.play == "ghost") white.copy(alpha = 0.2f) else Color.Transparent
            Box(Modifier.size(20.dp).clip(CircleShape).background(back), Alignment.Center) {
                PlayShape(true, Modifier.size(if (t.play == "bare") 11.dp else 8.dp), if (t.play == "disc") t.bgColor else t.textColor)
            }
            Icon(Glyph.SkipForward, size = 10.dp, color = t.textColor)
        }
    }
}

// Lines on their way past: one sung, one being sung, two to come.
@Composable
private fun ColumnScope.SmallLyrics(t: Theme) {
    val two = t.singerColors.size > 1
    val font = TextStyle(fontFamily = Fonts.of(t.lyricFont), fontWeight = FontWeight(t.lyricWeight), fontSize = small(9.5f * t.lyricSize.coerceAtMost(1.1f)), letterSpacing = t.lyricSpacing.em)
    Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 7.dp), Arrangement.spacedBy((t.lyricGap * 0.75f).dp, Alignment.CenterVertically)) {
        val one = if (two) "v1" else null
        val other = if (two) "v2" else null
        val sung = t.sung(one)
        val rest = t.unsung(one)
        val shadow = if (t.glow > 0) Shadow(sung.copy(alpha = t.glow), Offset.Zero, 9f) else null
        val burn = if (t.bandColors.isEmpty()) listOf(sung) else listOf(sung) + t.bandColors.asReversed()
        val edge = 0.62f / burn.size
        // The colors run as far as the words are sung, and what's left waits.
        val stops = burn.mapIndexed { i, c -> (if (i == 0) 0.3f else 0.3f + edge * i * 0.7f) to c } + (0.72f to rest)
        Lyric("Turn it up", font.copy(color = if (t.bandColors.isEmpty()) rest else sung), t.past.firstOrNull())
        BasicText("Sing now", style = if (t.fill == "sweep") font.copy(Brush.horizontalGradient(*stops.toTypedArray()), shadow = shadow) else font.copy(color = sung, shadow = shadow), maxLines = 1, softWrap = false)
        Lyric("One more", font.copy(color = t.unsung(other)), t.upcoming.firstOrNull(), two && !t.oneSide)
        Lyric("All night", font.copy(color = rest), t.upcoming.getOrNull(1) ?: t.upcoming.firstOrNull())
    }
}

@Composable
private fun ColumnScope.Lyric(text: String, style: TextStyle, step: List<Float>?, right: Boolean = false) {
    val soft = ((step?.get(1) ?: 0f) * 0.4f).dp
    // A line the theme hides altogether is only hinted at.
    val shown = Modifier.align(if (right) Alignment.End else Alignment.Start).alpha((step?.get(0) ?: 0.65f).coerceAtLeast(0.08f))
    BasicText(text, if (soft > 0.dp) shown.blur(soft, BlurredEdgeTreatment.Unbounded) else shown, style, maxLines = 1, softWrap = false)
}

@Composable
private fun SmallBar(t: Theme, accent: Color) {
    val shape = RoundedCornerShape((t.barRadius * 0.55f).dp)
    val song = Now.track
    Row(
        Modifier.fillMaxWidth().height(28.dp).clip(shape).background(t.barColor.copy(alpha = t.barAlpha.coerceAtLeast(0.6f))).border(0.7.dp, t.edgeBrush, shape).padding(horizontal = 7.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        val corner = RoundedCornerShape((t.thumbRadius * 0.45f).dp)
        if (song != null) Cover(song.thumbs, 18.dp, Modifier.size(18.dp), corner, song.id) else Box(Modifier.size(18.dp).clip(corner).background(accent))
        Column(Modifier.weight(1f)) {
            val font = Fonts.of(t.font)
            Small(song?.title ?: "Tunr", TextStyle(t.textColor, small(7.5f), FontWeight.SemiBold, fontFamily = font))
            Small(song?.artist?.ifEmpty { null } ?: "YouTube Music", TextStyle(t.dimColor, small(6.5f), fontFamily = font))
        }
        Icon(Glyph.House, size = 11.dp, color = accent)
        Icon(Glyph.Search, size = 11.dp, color = t.dimColor)
        Icon(Glyph.Library, size = 11.dp, color = t.dimColor)
        Spacer(Modifier.size(1.dp))
    }
}

// Text as large as the rest of the picture, whatever the phone's font size is.
@Composable
private fun small(size: Float) = with(LocalDensity.current) { size.dp.toSp() }

@Composable
private fun Small(text: String, style: TextStyle) = BasicText(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
