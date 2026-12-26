package io.github.xnick417x.tunr.ui

import android.content.res.AssetManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Playback
import kotlinx.serialization.Serializable

// How the whole app looks. What a theme leaves out is Tunr's own look.
@Serializable
data class Theme(
    val id: String = "tunr",
    val name: String = "Tunr",
    val by: String = "",
    val about: String = "",
    val link: String? = null,
    val bg: String = "#0c0a0e",
    val text: String = "#f2f0f5",
    val dim: String = "#b2acba",
    val light: Boolean = false,
    // "cover" follows the song, "system" the phone.
    val accent: String = "cover",
    val menu: String? = null,
    val bar: String = "#16131a",
    val barAlpha: Float = 0.55f,
    val edge: Float = 0.2f,
    val wash: String? = null,
    val lights: List<String> = emptyList(),
    val font: String = "inter",
    // Behind pages and the player: moving, still, accent, solid, or the cover itself.
    val page: String = "moving",
    val back: String = "moving",
    val backDim: Float = 0.8f,
    val pageDim: Float = 0.42f,
    val vivid: Float = 1.5f,
    val speed: Float = 1f,
    val cardRadius: Float = 8f,
    val thumbRadius: Float = 5f,
    val panelRadius: Float = 14f,
    val barRadius: Float = 18f,
    val sheetRadius: Float = 22f,
    val pillRadius: Float = 100f,
    // The player's cover: plain, wide, full, or a turning record.
    val cover: String = "plain",
    val coverRadius: Float = 12f,
    val coverEdge: Float = 0f,
    val vinyl: Int = 0,
    val title: String = "left",
    val titleWeight: Int = 800,
    val headWeight: Int = 800,
    val play: String = "disc",
    val seek: String = "#ffffff",
    val seekPx: Float = 4f,
    val seekThumb: Boolean = true,
    val seekBand: List<String> = emptyList(),
    val lyricFont: String = "inter",
    val lyricSize: Float = 1f,
    val lyricWeight: Int = 800,
    val lyricHeight: Float = 1.25f,
    val lyricGap: Float = 11f,
    val lyricSpacing: Float = 0f,
    val unsung: Float = 0.36f,
    // Opacity and blur of the lines around the sung one, nearest first.
    val past: List<List<Float>> = emptyList(),
    val upcoming: List<List<Float>> = emptyList(),
    val restScale: Float = 0.95f,
    val fill: String = "sweep",
    val oneSide: Boolean = false,
    val singers: List<String> = emptyList(),
    // The color of words not sung yet: sung, singer (white without one) or white.
    val waiting: String = "sung",
    val sung: String = "#ffffff",
    val band: List<String> = emptyList(),
    val stroke: String? = null,
    // How far a word jumps as it's sung, in its own size, and how much it grows.
    val bounce: List<Float> = emptyList(),
    val rise: Float = 0f,
    val glow: Float = 0f,
    // Sung lines leave to their side, this far.
    val exit: Boolean = false,
    val exitBy: Float = 80f,
) {
    val bgColor by lazy { color(bg) }
    val textColor by lazy { color(text) }
    val dimColor by lazy { color(dim) }
    val faintColor by lazy { if (id == "tunr") Color(0xFF827C8C) else lerp(dimColor, bgColor, 0.32f) }
    val menuColor by lazy { menu?.let(::color) ?: Color(0xFF26222A) }
    val barColor by lazy { color(bar).copy(alpha = barAlpha) }
    // The player is dimmed already, so its sheets need less tint to stay readable.
    val sheetColor by lazy { if (menu == null) Color(0x9E2A2630) else lerp(menuColor, Color.White, 0.05f).copy(alpha = 0.72f) }
    val sheetOnPlayer by lazy { if (menu == null) Color(0x6B3A3642) else lerp(menuColor, Color.White, 0.09f).copy(alpha = 0.55f) }
    val edgeBrush by lazy { (if (light) Color.Black else Color.White).let { Brush.verticalGradient(listOf(it.copy(alpha = edge), it.copy(alpha = edge * 0.3f))) } }
    val washColor by lazy { wash?.let(::color) }
    val lightColors by lazy { lights.map(::color) }
    val seekColor by lazy { if (seek == "accent") null else color(seek) }
    val seekColors by lazy { seekBand.map(::color) }
    val singerColors by lazy { singers.map(::color) }
    // A line without a singer is the first one's; one for everyone (v1000) has no color.
    fun singer(agent: String?) = singerColors.getOrNull((agent?.removePrefix("v")?.toIntOrNull() ?: 1) - 1)
    val sungColor by lazy { color(sung) }
    val bandColors by lazy { band.map(::color) }
    val strokeColor by lazy { stroke?.let(::color) }
    val card by lazy { RoundedCornerShape(cardRadius.dp) }
    val thumb by lazy { RoundedCornerShape(thumbRadius.dp) }
    val panel by lazy { RoundedCornerShape(panelRadius.dp) }
    val barShape by lazy { RoundedCornerShape(barRadius.dp) }
    val sheet by lazy { RoundedCornerShape(sheetRadius.dp) }
    val pill by lazy { RoundedCornerShape(pillRadius.dp) }
    val big by lazy { if (cover == "record") CircleShape else RoundedCornerShape(coverRadius.dp) }

    private fun color(hex: String) = Color(0xFF000000 or hex.removePrefix("#").toLong(16))
}

object Themes {
    val own = Theme(about = "Tunr's own look: blurred glass in the colors of the song that's playing.")
    lateinit var all: List<Theme>
        private set
    val now get() = if (::all.isInitialized) all.find { it.id == Prefs.theme } ?: own else own

    fun init(assets: AssetManager) {
        if (!::all.isInitialized) all = listOf(own) + json.decodeFromString<List<Theme>>(assets.open("themes.json").bufferedReader().readText())
    }

    // The cover's color, dark enough to read on a light page.
    private fun onLight(c: Color): Color {
        val by = (0.36f / (0.299f * c.red + 0.587f * c.green + 0.114f * c.blue).coerceAtLeast(0.01f)).coerceAtMost(1f)
        return Color(c.red * by, c.green * by, c.blue * by)
    }

    @Composable
    fun accent(t: Theme = now): Color = when (t.accent) {
        "cover" -> if (t.light) onLight(Look.art.accent) else Look.art.accent
        "system" -> colorResource(android.R.color.system_accent1_300)
        else -> remember(t.accent) { Color(0xFF000000 or t.accent.removePrefix("#").toLong(16)) }
    }
}

@Composable
fun ThemesScreen() {
    val room = LocalRoom.current
    val at = remember { Themes.all.indexOf(Themes.now) }
    LazyVerticalGrid(
        GridCells.Adaptive(140.dp),
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        rememberLazyGridState(if (at > 5) at else 0),
        room,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { TopLine(stringResource(R.string.themes)) }
        items(Themes.all, key = { it.id }) { ThemeCard(it) }
        item(span = { GridItemSpan(maxLineSpan) }) { T(stringResource(R.string.themes_credit), Modifier.padding(6.dp), size = 12.5.sp, color = Ink.dim, lines = 6, height = 17.sp) }
    }
}

@Composable
private fun ThemeCard(t: Theme) {
    val on = Themes.now.id == t.id
    val shape = RoundedCornerShape(14.dp)
    val context = LocalContext.current
    val by = if (t.by.isEmpty()) stringResource(R.string.theme_default) else stringResource(R.string.theme_by, t.by)
    val open: (() -> Unit)? = t.link?.let { url -> { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } } }
    val touch = rememberTouch()
    Column(Modifier.squeeze(touch).clip(shape).semantics { selected = on }.tap(role = Role.RadioButton, hold = open, touch = touch) { Prefs.theme = t.id }) {
        ThemePreview(t, Modifier.fillMaxWidth().aspectRatio(1.12f).clip(shape).border(if (on) 2.5.dp else 1.dp, if (on) LocalAccent.current else Ink.line, shape))
        Row(Modifier.padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            T(t.name, Modifier.weight(1f, fill = false), size = 14.sp, weight = FontWeight.SemiBold)
            if (on) Icon(Glyph.Check, Modifier.padding(start = 6.dp), 15.dp, LocalAccent.current)
        }
        T(by, Modifier.padding(start = 4.dp, top = 2.dp), size = 12.sp, color = Ink.dim)
        if (t.about.isNotEmpty()) T(t.about, Modifier.padding(start = 4.dp, top = 3.dp, bottom = 6.dp), size = 12.sp, color = Ink.faint, lines = 3, height = 15.5.sp)
    }
}

// A theme at a glance: its backdrop, cover, words and bar, with the playing song's art.
@Composable
private fun ThemePreview(t: Theme, modifier: Modifier) = Box(modifier.background(t.bgColor).clearAndSetSemantics {}) {
    val accent = Themes.accent(t)
    val song = Playback.track
    val art = Look.art
    when (t.back) {
        "solid" -> {}
        "accent" -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.32f), Color.Transparent))))
        "cover" -> if (song != null) Cover(song.thumbs, 180.dp, Modifier.fillMaxSize(), RoundedCornerShape(0.dp), song.id)
        else -> Image(remember(art) { art.backdrop.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, alpha = t.backDim * 0.85f)
    }
    if (t.back == "cover") Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.66f)))
    Column(Modifier.fillMaxSize().padding(10.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Cover(song?.thumbs.orEmpty(), 54.dp, Modifier.size(54.dp), if (t.cover == "record") CircleShape else RoundedCornerShape((t.coverRadius / 2.4f).dp), song?.id)
            Column(Modifier.padding(start = 10.dp), Arrangement.spacedBy((t.lyricGap / 2.4f).dp)) {
                val style = TextStyle(fontFamily = Fonts.of(t.lyricFont), fontWeight = FontWeight(t.lyricWeight), fontSize = (13.5f * t.lyricSize).sp, letterSpacing = t.lyricSpacing.em)
                Line("Turn it up", style, if (t.band.isEmpty()) t.sungColor.copy(alpha = (t.past.firstOrNull()?.first() ?: 0.4f).coerceIn(0.12f, 0.6f)) else t.sungColor)
                Line("sing along", style, t.singerColors.getOrNull(1) ?: if (t.band.isEmpty()) t.sungColor else Color(0xFFFFB03A))
                Line("all night", style, (if (t.light) t.textColor else Color.White).copy(alpha = if (t.unsung < 0.9f) t.unsung + 0.08f else 0.8f))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape((t.barRadius / 1.8f).dp)).background(lerp(t.barColor.copy(alpha = 1f), Color.White, 0.06f).copy(alpha = 0.85f)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background((if (t.light) Color.Black else Color.White).copy(alpha = 0.2f))) {
                val line = if (t.seekColors.size > 1) Modifier.background(Brush.horizontalGradient(t.seekColors)) else Modifier.background(accent)
                Box(Modifier.fillMaxWidth(0.55f).height(3.dp).clip(CircleShape).then(line))
            }
            Spacer(Modifier.size(9.dp))
            Box(Modifier.size(17.dp).clip(CircleShape).background(if (t.play == "disc") (if (t.light) t.textColor else Color.White) else Color.Transparent), Alignment.Center) {
                PlayShape(false, Modifier.size(if (t.play == "disc") 7.dp else 12.dp), if (t.play == "disc") t.bgColor else t.textColor)
            }
        }
    }
}

@Composable
private fun Line(text: String, style: TextStyle, color: Color) = androidx.compose.foundation.text.BasicText(text, style = style.copy(color = color), maxLines = 1)
