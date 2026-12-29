package io.github.xnick417x.tunr.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Mood
import io.github.xnick417x.tunr.data.MoodArt
import io.github.xnick417x.tunr.data.MoodGroup
import io.github.xnick417x.tunr.data.MoodPage
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.play.Streams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val SHOWN = 8
private const val WEEK = 7 * 24 * 3600_000L

// Two covers for each mood, out of its own page.
object MoodCovers {
    private val art = mutableStateMapOf<String, MoodArt>()
    private val few = Semaphore(2)
    private var read = false

    fun of(m: Mood): List<Thumb> {
        if (!read) {
            read = true
            art.putAll(Local.loadMoods())
        }
        return art[m.params]?.covers.orEmpty()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val asked = HashSet<String>()

    // These pages are large. One goes on loading when its card is scrolled away, and is asked for again if it fails.
    fun find(m: Mood) {
        if (fresh(m) || Streams.saving || !asked.add(m.params)) return
        scope.launch {
            for (wait in listOf(0L, 5_000L, 20_000L)) {
                delay(wait)
                val got = few.withPermit { runCatching { learn(m.params, Engine.ask<MoodPage>("mood", "params" to m.params)) } }
                got.exceptionOrNull()?.let { if (it !is EngineError) throw it }
                if (got.isSuccess) break
            }
            asked.remove(m.params)
        }
    }

    private fun fresh(m: Mood) = art[m.params]?.let { System.currentTimeMillis() - it.at in 0..WEEK } == true

    fun learn(params: String, page: MoodPage) {
        val others = art.filterKeys { it != params }.values.flatMap { a -> a.covers.map { it.url } }.toSet()
        val two = pickCovers(page.shelves.flatMap { it.kind.cards.orEmpty() }.filterNot(Hidden::hides), others)
        if (two.size < 2) return
        art[params] = MoodArt(two, System.currentTimeMillis())
        Local.saveMoods(art.toMap())
    }
}

// Covers that no other card shows go first.
fun pickCovers(cards: List<Card>, taken: Set<String>): List<Thumb> =
    cards.filterNot { it.round }.mapNotNull { c -> c.thumbs.maxByOrNull { it.width } }.distinctBy { it.url }.sortedBy { it.url in taken }.take(2)

fun LazyListScope.moods(groups: List<MoodGroup>) = groups.forEach { g ->
    item {
        val all = stringResource(R.string.see_all).takeIf { g.moods.size > SHOWN }
        Heading(g.title, action = all) { Nav.open(Page.Moods(g.title, g.moods)) }
    }
    items(g.moods.take(SHOWN).chunked(2)) { pair ->
        Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), Arrangement.spacedBy(10.dp)) {
            pair.forEach { MoodCard(it, Modifier.weight(1f)) }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
}

@Composable
fun MoodsScreen(p: Page.Moods) = LazyVerticalGrid(
    GridCells.Adaptive(140.dp),
    Modifier.fillMaxSize(),
    contentPadding = LocalRoom.current.plusSides(16.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    item(span = { GridItemSpan(maxLineSpan) }) { TopLine(p.title, Modifier.padding(start = 0.dp)) }
    items(p.moods) { MoodCard(it) }
}

@Composable
private fun MoodCard(m: Mood, modifier: Modifier = Modifier) {
    val covers = MoodCovers.of(m)
    LaunchedEffect(m.params) { MoodCovers.find(m) }
    // Covers found while the card is on the screen fade in.
    val come by animateFloatAsState(if (covers.size == 2) 1f else 0f, tween(260), label = "covers")
    val touch = rememberTouch()
    val place = remember { Place() }
    val (page, ink) = Ink.bg to Ink.text
    val color = Color((m.color ?: 0x777777) or 0xFF000000)
    val strong = remember(color, page, ink) { colorShare(color, page, ink) }
    Box(
        modifier.arrive().squeeze(touch).at(place).height(92.dp).clip(CardShape)
            .background(Brush.linearGradient(listOf(lerp(page, color, strong), lerp(page, color, strong * 0.45f))))
            .tap(touch = touch) { Nav.from(place.rect?.let { Nav.Origin(it, emptyList(), false, row = true) }) { Nav.open(Page.Mood(m.params, m.title)) } },
    ) {
        if (covers.size == 2) {
            Tilted(covers[1], 50.dp, -22f, { come }, Modifier.offset((-40).dp, 6.dp))
            Tilted(covers[0], 58.dp, 10f, { come }, Modifier.offset(6.dp, 8.dp))
        }
        T(m.title, Modifier.padding(start = 13.dp, end = 10.dp, top = 11.dp), size = 15.5.sp, weight = FontWeight.Bold, lines = 2, height = 19.sp)
    }
}

// As much of the color as the title can still be read on.
fun colorShare(color: Color, page: Color, ink: Color): Float {
    val contrast = { share: Float ->
        val (a, b) = lerp(page, color, share).luminance() to ink.luminance()
        (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }
    return generateSequence(0.8f) { it - 0.05f }.takeWhile { it > 0.2f }.firstOrNull { contrast(it) >= 4.5f } ?: 0.2f
}

@Composable
private fun BoxScope.Tilted(cover: Thumb, size: Dp, tilt: Float, come: () -> Float, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Cover(listOf(cover), size, Modifier.align(Alignment.BottomEnd).then(modifier).graphicsLayer { rotationZ = tilt; alpha = come() }.shadow(8.dp, shape).size(size), shape)
}
