package io.github.xnick417x.tunr.ui

import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.BlendMode
import android.graphics.RenderEffect
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.play.Downloads
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val N = 64

// A cover as the app's look: its accent color and its blurred, tinted backdrop.
class Art(val accent: Color, val backdrop: Bitmap, val brightness: Float) {
    companion object {
        val idle: Art by lazy {
            val px = IntArray(N * N) { i ->
                val (fx, fy) = i % N / N.toFloat() to i / N / N.toFloat()
                argb(40 + 70 * (1 - fy) * fx, 18 + 10 * fy, 46 + 60 * fy * (1 - fx))
            }
            Art(Ink.red, bitmap(px), 0.1f)
        }

        fun of(cover: Bitmap): Art {
            val square = minOf(cover.width, cover.height)
            val cut = Bitmap.createBitmap(cover, (cover.width - square) / 2, (cover.height - square) / 2, square, square)
            val px = IntArray(N * N)
            Bitmap.createScaledBitmap(cut, N, N, true).getPixels(px, 0, N, 0, 0, N, N)
            return make(px.map { floatArrayOf((it shr 16 and 255).toFloat(), (it shr 8 and 255).toFloat(), (it and 255).toFloat()) })
        }

        private fun argb(r: Float, g: Float, b: Float) = 0xFF shl 24 or (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)

        private fun bitmap(px: IntArray) = Bitmap.createBitmap(px, N, N, Bitmap.Config.ARGB_8888)

        private fun luma(c: FloatArray) = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]

        private fun smooth(a: Float, b: Float, x: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

        private fun lift(c: List<Float>, cap: Float): FloatArray {
            val k = (220f / c.max().coerceAtLeast(1f)).coerceIn(1f, cap)
            return FloatArray(3) { (c[it] * k).coerceAtMost(255f) }
        }

        // The strongest color that is really seen on the cover, as the desktop app picks it.
        private fun make(px: List<FloatArray>): Art {
            val bins = Array(12) { FloatArray(5) }
            val sum = FloatArray(3)
            var chroma = 0f
            var vividCount = 0f
            for (p in px) {
                val c = FloatArray(3) { p[it] / 255 }
                for (i in 0..2) sum[i] += c[i]
                val (max, min) = c.max() to c.min()
                chroma += max - min
                if (max <= 0.45f) continue
                val sat = (max - min) / max
                val score = sat * sat * (1 - abs(max - 0.75f)) * smooth(0.45f, 0.6f, max)
                if (score <= 0.05f) continue
                val d = max - min
                val h = when (max) {
                    c[0] -> ((c[1] - c[2]) / d).mod(6f)
                    c[1] -> (c[2] - c[0]) / d + 2
                    else -> (c[0] - c[1]) / d + 4
                }
                val bin = bins[(h / 6 * 12).toInt().coerceIn(0, 11)]
                for (i in 0..2) bin[i] += c[i] * score
                bin[3] += score
                bin[4]++
                vividCount++
            }
            val n = px.size.toFloat()
            val mean = List(3) { sum[it] / n }
            val color = smooth(0.05f, 0.26f, (chroma / n + vividCount / n * 0.35f).coerceIn(0f, 1f))
            val neutral = if (luma(mean.toFloatArray()) > 0.6f) 140f else 210f
            fun group(i: Int) = FloatArray(5).also { g -> for (d in intArrayOf(11, 0, 1)) for (c in 0..4) g[c] += bins[(i + d) % 12][c] }
            val vivid = (0..11).filter { bins[it][3] * 4 >= group(it)[3] }.map(::group).filter { it[4] / n >= 0.015f }.maxByOrNull { it[3] }
            val accent = when {
                vivid != null -> lift(List(3) { vivid[it] / vivid[3] * 255 }, 3.5f)
                color <= 0 -> FloatArray(3) { neutral }
                else -> {
                    val keep = (color * 2).coerceAtMost(1f)
                    lift(mean.map { it * 255 }, 3f).let { c -> FloatArray(3) { neutral + (c[it] - neutral) * keep } }
                }
            }
            return Art(readable(accent), backdrop(px, accent, color), px.sumOf { luma(it) / 255.0 }.toFloat() / n)
        }

        // Too dark to read on a dark page is washed toward white.
        private fun readable(c: FloatArray): Color {
            val l = luma(c)
            val t = ((105f - l) / (255 - l)).coerceIn(0f, 1f)
            return Color(argb(c[0] + (255 - c[0]) * t, c[1] + (255 - c[1]) * t, c[2] + (255 - c[2]) * t))
        }

        private fun linear(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

        private fun encoded(v: Float) = v.coerceIn(0f, 1f).let { if (it <= 0.0031308f) 12.92f * it else 1.055f * it.pow(1 / 2.4f) - 0.055f } * 255

        private fun backdrop(px: List<FloatArray>, accent: FloatArray, color: Float): Bitmap {
            val level = px.sumOf { it.max().toDouble() }.toFloat() / px.size
            val k = minOf(110f / luma(accent).coerceAtLeast(1f), level / accent.max().coerceAtLeast(1f), 1f)
            var out = px.map { p ->
                val pull = (1 - smooth(0f, 0.5f, luma(p) / 255)) * 0.45f * color
                FloatArray(3) { linear((p[it] + (accent[it] * k - p[it]) * pull) / 255) }
            }
            repeat(3) { out = blur(blur(out, 1), N) }
            return bitmap(IntArray(N * N) { i -> argb(encoded(out[i][0]), encoded(out[i][1]), encoded(out[i][2])) })
        }

        private fun blur(src: List<FloatArray>, step: Int) = List(N * N) { i ->
            val at = if (step == 1) i % N else i / N
            val base = i - at * step
            FloatArray(3).also { o ->
                for (d in -6..6) {
                    val p = src[base + (at + d).coerceIn(0, N - 1) * step]
                    for (c in 0..2) o[c] += p[c] / 13
                }
            }
        }
    }
}

// The playing cover's look, with the one before it while they cross over.
object Look {
    var art by mutableStateOf(Art.idle)
        private set
    var before by mutableStateOf(Art.idle)
        private set
    val blend = Animatable(1f)
    private var id: String? = null

    suspend fun follow(app: App, t: Track?) {
        if (t?.id == id) return
        val made = t?.let { load(app, it) }
        if (t != null && made == null) return
        id = t?.id
        before = art
        blend.snapTo(0f)
        art = made ?: Art.idle
        blend.animateTo(1f, tween(1400, easing = LinearOutSlowInEasing))
    }

    private suspend fun load(app: App, t: Track): Art? {
        val from = Downloads.cover(t.id) ?: t.thumbs.at(226) ?: return Art.idle
        val got = SingletonImageLoader.get(app).execute(ImageRequest.Builder(app).data(from).size(226).allowHardware(false).build())
        val image = (got as? SuccessResult)?.image ?: return null
        return withContext(Dispatchers.Default) { Art.of(image.toBitmap()) }
    }
}

// Which part of a cover has the most to see when its sides are cut off: -1 is left, 1 right.
object Focus {
    private val found = mutableStateMapOf<String, Float>()

    @Composable
    fun of(thumbs: List<Thumb>, ratio: Float): Float {
        val url = thumbs.at(226)
        if (url == null || ratio >= 1f) return 0f
        val key = "$ratio $url"
        val context = LocalContext.current
        LaunchedEffect(key) {
            if (key in found) return@LaunchedEffect
            val got = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(226).allowHardware(false).build())
            val image = (got as? SuccessResult)?.image ?: return@LaunchedEffect
            found[key] = withContext(Dispatchers.Default) { find(image.toBitmap(), ratio) }
        }
        return animateFloatAsState(found[key] ?: 0f, Motion.settle(), label = "focus").value
    }

    private fun find(cover: Bitmap, ratio: Float): Float {
        val square = minOf(cover.width, cover.height)
        val cut = Bitmap.createBitmap(cover, (cover.width - square) / 2, (cover.height - square) / 2, square, square)
        val px = IntArray(N * N)
        Bitmap.createScaledBitmap(cut, N, N, true).getPixels(px, 0, N, 0, 0, N, N)
        return best(px.map { (0.299f * (it shr 16 and 255) + 0.587f * (it shr 8 and 255) + 0.114f * (it and 255)) }, N, ratio)
    }

    // Looks for edges, column by column. The middle wins unless a side really has more.
    fun best(light: List<Float>, n: Int, ratio: Float): Float {
        val busy = FloatArray(n) { x -> (1 until n).sumOf { y -> (abs(light[y * n + x] - light[(y - 1) * n + x]) + if (x > 0) abs(light[y * n + x] - light[y * n + x - 1]) else 0f).toDouble() }.toFloat() }
        val wide = (n * ratio).toInt()
        val room = n - wide
        if (room < 1) return 0f
        return (0..room).map { it * 2f / room - 1f to (it until it + wide).sumOf { x -> busy[x].toDouble() } }
            .maxByOrNull { (side, sum) -> (sum + 1) * (1 - 0.1 * abs(side)) }!!.first
    }
}

// A grain too fine to see. A screen has few dark shades, and without it a soft fade shows them as lines.
private val Grain by lazy {
    val n = 256
    val some = java.util.Random(7)
    val px = IntArray(n * n) { (some.nextInt(5) shl 24) or if (some.nextBoolean()) 0xFFFFFF else 0 }
    ShaderBrush(ImageShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

// The fade in one step. Its rounding is spread as fine noise, since rounding layer by layer leaves lines.
private const val MELT = """
uniform shader content;
uniform float2 size;
uniform float from;
uniform float solid;
uniform float deep;
uniform float3 bg;

float noise(float2 p) {
    float3 q = fract(float3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float4 main(float2 p) {
    float4 c = content.eval(p);
    float y = clamp(p.y / size.y, 0.0, 1.0);
    c.rgb = mix(c.rgb, bg * c.a, deep * (0.2 + 0.55 * y * y * (3.0 - 2.0 * y)));
    float x = clamp((y - from) / (1.0 - from), 0.0, 1.0);
    float left = mix(1.0 - x * x * x * (x * (x * 6.0 - 15.0) + 10.0), 1.0, solid);
    if (left <= 0.0) return float4(0.0);
    c *= left;
    float n = noise(p + deep * 47.0) + noise(p + 113.0 + deep * 31.0) - 1.0;
    c = clamp(c + n * (1.0 + deep) / 255.0, 0.0, 1.0);
    return float4(min(c.rgb, c.aaa), c.a);
}
"""

// Lets something fade away toward its lower edge. With a color it also gets deeper on the way there.
@Composable
fun Modifier.melts(from: Float, deep: Color?, solid: () -> Float): Modifier {
    if (Build.VERSION.SDK_INT < 33) return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (deep != null) drawRect(Brush.verticalGradient(*Array(25) { val x = it / 24f; x to deep.copy(alpha = 0.2f + 0.55f * x * x * (3f - 2f * x)) }))
        drawRect(melt(from, solid = solid()), blendMode = BlendMode.DstIn)
    }
    val shader = remember { RuntimeShader(MELT) }
    return graphicsLayer {
        if (size.width <= 0f || size.height <= 0f) return@graphicsLayer
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("from", from)
        shader.setFloatUniform("solid", solid())
        shader.setFloatUniform("deep", if (deep == null) 0f else 1f)
        shader.setFloatUniform("bg", deep?.red ?: 0f, deep?.green ?: 0f, deep?.blue ?: 0f)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

fun Modifier.grain() = drawWithContent {
    drawContent()
    drawRect(Grain)
}

// What the theme puts behind every page.
@Composable
fun PageBackground(accent: Color) {
    val t = Themes.now
    when (t.page) {
        "moving", "still" -> ArtBackground(t.pageDim, false, Modifier.fillMaxSize(), still = t.page == "still")
        "accent" -> Glow(accent, 0.20f)
        else -> t.washColor?.let { Glow(it, 0.34f) }
    }
}

// And behind the player.
@Composable
fun PlayerBackground(track: Track, moving: Boolean) {
    val t = Themes.now
    when (t.back) {
        "solid" -> {}
        "accent" -> Glow(LocalAccent.current, 0.34f)
        "cover" -> {
            Crossfade(track, Modifier.fillMaxSize(), tween(900), label = "behind") { Cover(it.thumbs, 460.dp, Modifier.fillMaxSize(), RectangleShape, it.id) }
            // A bright cover gets a darker veil, so the words over it stay readable.
            val veil by animateFloatAsState((0.56f + Look.art.brightness * 0.34f).coerceAtMost(0.84f), tween(900), label = "veil")
            Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black, alpha = veil) }
        }
        else -> ArtBackground(t.backDim, moving, Modifier.fillMaxSize(), still = t.back == "still")
    }
    if (t.lightColors.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
        t.lightColors.forEachIndexed { i, c ->
            val at = Offset(size.width * if (i % 2 == 0) 0.1f else 0.95f, size.height * if (i % 2 == 0) 0.3f else 0.62f)
            drawRect(Brush.radialGradient(listOf(c.copy(alpha = 0.22f), Color.Transparent), at, size.width * 0.85f))
        }
    }
    if (t.floating.isNotEmpty()) {
        val accent = LocalAccent.current
        var time by remember { mutableDoubleStateOf(0.0) }
        val floats = moving && Prefs.movingBackground && t.floating.any { it.floats }
        LaunchedEffect(floats) {
            while (floats) {
                delay(40)
                time += 0.04
            }
        }
        Canvas(Modifier.fillMaxSize()) { lights(t, accent, time) }
    }
}

fun DrawScope.lights(t: Theme, accent: Color, time: Double) = t.floating.forEachIndexed { i, l ->
    val c = l.tint(accent).let { c -> listOf(0f to 1f, 0.4f to 0.55f, 0.72f to 0.18f, 1f to 0f).map { (at, a) -> at to c.copy(alpha = l.alpha * a) } }
    val desk = size.minDimension * DESK
    val at = l.away(i, time).let { Offset(size.width * (l.x + it.x) + desk * l.dx, size.height * (l.y + it.y) + desk * l.dy) }
    val (r, high) = if (l.small) desk * l.rx to desk * l.ry else size.width * l.rx to size.height * l.ry
    if (r > 0) scale(1f, high / r, at) { drawCircle(Brush.radialGradient(*c.toTypedArray(), center = at, radius = r), r, at) }
}

@Composable
fun Glow(color: Color, alpha: Float) = Canvas(Modifier.fillMaxSize()) {
    drawRect(Brush.verticalGradient(listOf(color.copy(alpha = alpha), Color.Transparent), 0f, size.height * 0.62f))
}

// Bright covers are turned down so white text stays readable.
fun Art.dimmed(dim: Float): Float {
    val shown = brightness * dim
    if (shown <= 0.14f) return dim
    return dim * (0.14f + 0.09f * (1 - exp(-(shown - 0.14f) / 0.09f))) / shown
}

// The cover's colors drifting slowly (Kawarp, MIT, Better Lyrics), as on the desktop.
@Composable
fun ArtBackground(dim: Float, moving: Boolean, modifier: Modifier = Modifier, still: Boolean = false) {
    val (art, before) = Look.art to Look.before
    if (Build.VERSION.SDK_INT < 33) {
        Canvas(modifier) {
            val size = IntSize(size.width.toInt(), size.height.toInt())
            drawRect(Color.Black)
            drawImage(before.backdrop.asImageBitmap(), dstOffset = IntOffset.Zero, dstSize = size, alpha = before.dimmed(dim), filterQuality = FilterQuality.Low)
            drawImage(art.backdrop.asImageBitmap(), dstOffset = IntOffset.Zero, dstSize = size, alpha = Look.blend.value * art.dimmed(dim), filterQuality = FilterQuality.Low)
        }
        return
    }
    var time by remember { mutableFloatStateOf(0f) }
    val (vivid, speed) = Themes.now.vivid to Themes.now.speed
    LaunchedEffect(moving, still, speed, Prefs.movingBackground) {
        while (moving && !still && Prefs.movingBackground) {
            delay(40)
            time += 0.04f * speed
        }
    }
    val warp = remember { warp() }
    val (now, old) = remember(art, before) { smooth(art.backdrop) to smooth(before.backdrop) }
    val brush = remember(warp) { ShaderBrush(warp) }
    // Drawn small and stretched: it's all soft, and costs the phone next to nothing.
    BoxWithConstraints(modifier.clipToBounds(), Alignment.Center) {
        val (w, h) = maxWidth / 6 to maxHeight / 6
        Canvas(
            Modifier.requiredSize(w, h).graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                scaleX = 6.1f
                scaleY = 6.1f
            },
        ) {
            warp.set(size.width, size.height, time, Look.blend.value, art.dimmed(dim), before.dimmed(dim))
            warp.setFloatUniform("vivid", vivid)
            warp.setFloatUniform("bend", if (still) 0f else 1f)
            warp.setInputShader("a", now)
            warp.setInputShader("b", old)
            drawRect(brush)
        }
    }
}

@RequiresApi(33)
private fun smooth(b: Bitmap) = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }

@RequiresApi(33)
private fun warp() = RuntimeShader(WARP)

@RequiresApi(33)
private fun RuntimeShader.set(w: Float, h: Float, time: Float, blend: Float, dimA: Float, dimB: Float) {
    setFloatUniform("size", w, h)
    setFloatUniform("time", time)
    setFloatUniform("blend", blend)
    setFloatUniform("dims", dimA, dimB)
}

private const val WARP = """
uniform shader a;
uniform shader b;
uniform float2 size;
uniform float time;
uniform float blend;
uniform float2 dims;
uniform float vivid;
uniform float bend;

float3 mod289(float3 x) { return x - floor(x / 289.0) * 289.0; }
float2 mod289(float2 x) { return x - floor(x / 289.0) * 289.0; }
float3 permute(float3 x) { return mod289(((x * 34.0) + 1.0) * x); }
float snoise(float2 v) {
  const float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
  float2 i = floor(v + dot(v, C.yy));
  float2 x0 = v - i + dot(i, C.xx);
  float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
  float4 x12 = x0.xyxy + C.xxzz;
  x12.xy -= i1;
  i = mod289(i);
  float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
  float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
  m = m * m;
  m = m * m;
  float3 x = 2.0 * fract(p * C.www) - 1.0;
  float3 h = abs(x) - 0.5;
  float3 ox = floor(x + 0.5);
  float3 a0 = x - ox;
  m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
  float3 g;
  g.x = a0.x * x0.x + h.x * x0.y;
  g.yz = a0.yz * x12.xz + h.yz * x12.yw;
  return 130.0 * dot(m, g);
}

float3 grade(float3 color, float vignette) {
  color *= vignette;
  float gray = dot(color, float3(0.299, 0.587, 0.114));
  return mix(float3(gray), color, vivid);
}

half4 main(float2 at) {
  float2 here = at / size;
  float2 uv = (here - 0.5) / 1.2 + 0.5;
  float t = time * 0.05;
  float weight = bend - bend * smoothstep(0.0, 0.7, length(uv - 0.5));
  float n1 = snoise(uv * 0.35 + float2(t, t * 0.7));
  float n2 = snoise(uv * 0.35 + float2(-t * 0.8, t * 0.5) + float2(50.0, 50.0));
  float n3 = snoise(uv * 0.9 + float2(t * 1.2, -t) + float2(100.0, 0.0));
  float n4 = snoise(uv * 0.9 + float2(-t, t * 1.1) + float2(0.0, 100.0));
  float2 w = clamp(uv + float2(n1 * 0.65 + n3 * 0.35, n2 * 0.65 + n4 * 0.35) * weight, 0.0, 1.0) * 63.0 + 0.5;
  float2 c = here - 0.5;
  float vignette = 1.0 - dot(c, c) * 0.3;
  float3 color = mix(grade(b.eval(w).rgb, vignette) * dims.y, grade(a.eval(w).rgb, vignette) * dims.x, blend);
  return half4(half3(clamp(color, 0.0, 1.0)), 1.0);
}
"""
