package io.github.xnick417x.tunr.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.json
import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.serialization.Serializable

// How wide a computer's window is beside its height. Small lights are drawn as in one that's as high as the screen's short side.
const val DESK = 16f / 9

// A soft light behind the player, placed and sized in parts of the screen. A small one keeps its shape: dx, dy and its size are in parts of that window's width. It floats around its place when drift and secs say so.
@Serializable
data class Light(val color: String, val alpha: Float, val x: Float, val y: Float, val rx: Float, val ry: Float, val driftX: Float = 0f, val driftY: Float = 0f, val secs: Float = 0f, val small: Boolean = false, val dx: Float = 0f, val dy: Float = 0f) {
    val floats get() = secs > 0f && (driftX != 0f || driftY != 0f)

    // "accent" is the song's color, "accent+45" one that far around the color wheel from it.
    fun tint(accent: Color): Color {
        if (!color.startsWith("accent")) return Color(0xFF000000 or color.removePrefix("#").toLong(16))
        val turn = color.removePrefix("accent").toFloatOrNull() ?: return accent
        val (max, min) = maxOf(accent.red, accent.green, accent.blue) to minOf(accent.red, accent.green, accent.blue)
        val d = max - min
        if (d < 0.01f) return accent
        val hue = when (max) {
            accent.red -> (accent.green - accent.blue) / d
            accent.green -> (accent.blue - accent.red) / d + 2
            else -> (accent.red - accent.green) / d + 4
        }
        return Color.hsv((hue * 60 + turn).mod(360f), d / max, max)
    }

    // How far it is from its place. Each starts elsewhere on its way, and goes sideways at half the pace, so it wanders.
    fun away(i: Int, time: Double): Offset {
        if (!floats) return Offset.Zero
        val turn = time / secs + i * 0.61803398875
        fun wave(turns: Double) = sin(turns % 1.0 * 2 * PI).toFloat()
        return Offset(driftX * wave(turn / 2), driftY * wave(turn))
    }
}

// How the whole app looks. What a theme leaves out is Tunr's own look.
@Serializable
data class Theme(
    val id: String = "tunr",
    val name: String = "Tunr",
    val by: String = "",
    val about: String = "",
    val link: String? = null,
    // Which version on Aeri's theme site this look was made from. 0 is one of Tunr's own.
    val version: Int = 0,
    // Its own icons by Aeri's names for them. The others stay Tunr's.
    val icons: Map<String, Drawn> = emptyMap(),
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
    val floating: List<Light> = emptyList(),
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
    // The colors of a line's words, sung and still to come.
    fun sung(agent: String?) = singer(agent) ?: sungColor
    fun unsung(agent: String?) = when (waiting) {
        "white" -> Color.White
        "singer" -> singer(agent) ?: Color.White
        else -> singer(agent) ?: if (bandColors.isEmpty()) sungColor else Color.White
    }.copy(alpha = unsung)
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
    // Every look that comes with Tunr, also of themes that have to be downloaded.
    var made by mutableStateOf(listOf(own))
        private set
    // Tunr's own and the downloaded ones.
    val all by derivedStateOf { made.filter { it.version == 0 } + ThemeSite.here }
    // The Themes page: Tunr's own first, then the others in the order they come with, then the site's newest.
    val listed by derivedStateOf {
        val best = (made + ThemeSite.offered + ThemeSite.here).associateBy { it.id }
        val (ours, theirs) = made.partition { it.by.isEmpty() || it.by == "Tunr" }
        (ours + theirs + ThemeSite.offered + ThemeSite.here).map { it.id }.distinct().mapNotNull { best[it] }
    }
    val now get() = all.find { it.id == Prefs.theme } ?: own

    fun init(context: Context) {
        if (made.size > 1) return
        made = listOf(own) + json.decodeFromString<List<Theme>>(context.assets.open("themes.json").bufferedReader().readText())
        ThemeSite.init(context.filesDir)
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
    val at = remember { Themes.listed.indexOfFirst { it.id == Themes.now.id } }
    var latest by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ThemeSite.look() }
    LaunchedEffect(latest, ThemeSite.newest) { if (latest && ThemeSite.newest.isNotEmpty()) Prefs.themesSeen = System.currentTimeMillis() }
    val all = rememberLazyGridState(if (at > 5) at else 0)
    val new = rememberLazyGridState()
    // The tabs stay in view, however far down the theme in use is.
    Column(Modifier.fillMaxSize().padding(top = room.calculateTopPadding()).padding(horizontal = 12.dp)) {
        TopLine(stringResource(R.string.themes))
        val many = ThemeSite.fresh()
        val name = stringResource(R.string.themes_new)
        Segments(listOf(stringResource(R.string.all), if (many > 0) "$name · ${count(many.toLong())}" else name), if (latest) 1 else 0, Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 10.dp)) { latest = it == 1 }
        LazyVerticalGrid(
            GridCells.Adaptive(140.dp),
            Modifier.fillMaxSize(),
            if (latest) new else all,
            room.below(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val wide: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            if (latest && ThemeSite.newest.isEmpty()) item(span = wide) {
                Box(Modifier.fillMaxWidth().height(180.dp), Alignment.Center) { if (ThemeSite.silent) T(stringResource(R.string.nav_offline), color = Ink.dim, lines = 3) else Spinner() }
            }
            items(if (latest) ThemeSite.newest else Themes.listed, key = { it.id }) { ThemeCard(it, it.version == 0 || ThemeSite.has(it), latest) }
            item(span = wide) { T(stringResource(R.string.themes_credit), Modifier.padding(6.dp), size = 12.5.sp, color = Ink.dim, lines = 6, height = 17.sp) }
        }
    }
}

@Composable
private fun ThemeCard(t: Theme, here: Boolean, latest: Boolean) {
    val on = here && Themes.now.id == t.id
    val shape = RoundedCornerShape(14.dp)
    val by = if (t.by.isEmpty()) stringResource(R.string.theme_default) else stringResource(R.string.theme_by, t.by)
    val menu = { Sheets.show { ThemeMenu(t, here) } }
    val touch = rememberTouch()
    val get = !here || ThemeSite.newer(t)
    val many = ThemeSite.downloads(t)
    val downloads = stringResource(R.string.settings_downloads)
    val tap = Modifier.semantics { selected = on }.tap(role = Role.RadioButton, hold = menu.takeIf { t.link != null || t.version > 0 }, touch = touch) {
        ThemeSite.pick(t)
    }
    Column(Modifier.squeeze(touch).clip(shape).then(tap)) {
        ThemePreview(t, Modifier.fillMaxWidth().aspectRatio(0.94f).clip(shape).border(if (on) 2.5.dp else 1.dp, if (on) LocalAccent.current else Ink.line, shape))
        Row(Modifier.padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // As wide as its longest line, so the icon stays by the words of a name in two lines.
            var wide by remember(t.name) { mutableStateOf(Int.MAX_VALUE) }
            val hug = Modifier.layout { it, room ->
                val text = it.measure(room)
                val w = minOf(text.width, wide)
                layout(w, text.height) { text.placeRelative(0, 0) }
            }
            BasicText(
                t.name, Modifier.weight(1f, fill = false).then(hug), TextStyle(color = Ink.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 17.sp, fontFamily = Fonts.text),
                onTextLayout = { l -> wide = (0 until l.lineCount).maxOf { kotlin.math.ceil(l.getLineRight(it) - l.getLineLeft(it)).toInt() } }, overflow = TextOverflow.Ellipsis, maxLines = 2,
            )
            val load = stringResource(R.string.settings_download)
            if (t.id in ThemeSite.busy) Spinner(Modifier.padding(start = 7.dp).size(13.dp))
            else if (get) Icon(Glyph.Download, Modifier.padding(start = 6.dp).semantics { contentDescription = load }, 15.dp, Ink.dim)
            else if (on) Icon(Glyph.Check, Modifier.padding(start = 6.dp), 15.dp, LocalAccent.current)
            if (get && many != null) T(count(many), Modifier.padding(start = 3.dp).semantics { contentDescription = "$downloads · ${count(many)}" }, size = 12.sp, color = Ink.dim)
        }
        T(by, Modifier.padding(start = 4.dp, top = 2.dp), size = 12.sp, color = Ink.dim)
        if (latest) ThemeSite.published(t)?.let { at ->
            T(DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString(), Modifier.padding(start = 4.dp, top = 2.dp), size = 12.sp, color = Ink.dim)
        }
        if (!get && many != null) T("$downloads · ${count(many)}", Modifier.padding(start = 4.dp, top = 2.dp), size = 12.sp, color = Ink.dim)
        if (t.about.isNotEmpty()) T(t.about, Modifier.padding(start = 4.dp, top = 3.dp, bottom = 6.dp), size = 12.sp, color = Ink.faint, lines = 3, height = 15.5.sp)
    }
}

@Composable
private fun ThemeMenu(t: Theme, here: Boolean) = Sheet(t.name) {
    val context = LocalContext.current
    if (!here) MenuRow(Glyph.Download, stringResource(R.string.settings_download)) {
        Sheets.close()
        ThemeSite.pick(t)
    }
    val url = t.link ?: ThemeSite.page(t.id)
    MenuRow(Glyph.Globe, stringResource(R.string.theme_original)) {
        Sheets.close()
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }
    if (here && t.version > 0) MenuRow(Glyph.Trash2, stringResource(R.string.remove_download)) {
        Sheets.close()
        ThemeSite.remove(t)
    }
}
