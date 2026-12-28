package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.play.Playback

// Where the part that repeats lies on a seek bar.
@Composable
fun PartMarks(modifier: Modifier) {
    val p = Playback.part ?: return
    val long = Playback.duration.takeIf { it > 0 } ?: return
    val accent = LocalAccent.current
    Canvas(modifier) {
        val y = size.height / 2 + 11.dp.toPx()
        val from = size.width * p.start / long
        val to = size.width * (p.end ?: p.start) / long
        drawLine(accent, Offset(from, y), Offset(to, y), 2.5.dp.toPx(), StrokeCap.Round)
        for (x in listOfNotNull(from, to.takeIf { p.end != null })) drawCircle(accent, 3.5.dp.toPx(), Offset(x, y))
    }
}

@Composable
fun PartSheet() = Sheet(stringResource(R.string.repeat_part)) {
    val part = Playback.part
    val long = Playback.duration.coerceAtLeast(1)
    var held by remember { mutableStateOf<Float?>(null) }
    val at = held ?: Playback.position.toFloat().coerceIn(0f, long.toFloat())
    Column(Modifier.padding(horizontal = 20.dp)) {
        Box {
            Slider(at, 0f..long.toFloat(), stringResource(R.string.ui_seek), color = LocalAccent.current, onEnd = {
                Playback.seek(it.toLong())
                held = null
            }) { held = it }
            PartMarks(Modifier.matchParentSize())
        }
        Row(Modifier.fillMaxWidth().offset(y = 2.dp)) {
            T(clock((at / 1000).toLong()), Modifier.weight(1f), size = 12.sp, color = Ink.dim)
            T(clock(long / 1000), size = 12.sp, color = Ink.dim)
        }
        Edge(stringResource(R.string.ui_loop_start), part?.start, { Playback.partFrom(Playback.position) }) { Playback.partFrom(it) }
        Edge(stringResource(R.string.ui_loop_end), part?.end, { Playback.partTo(Playback.position) }) { Playback.partTo(it) }
        if (part != null) Pill(stringResource(R.string.ui_loop_stop), Modifier.padding(top = 14.dp).align(Alignment.CenterHorizontally), small = true) { Playback.partOff() }
    }
}

// One end of the part: set where the song is, then moved by a second.
@Composable
private fun Edge(name: String, at: Long?, onHere: () -> Unit, onMove: (Long) -> Unit) = Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { Pill(name, small = true, onTap = onHere) }
    if (at != null) {
        Pill("−", small = true) { onMove(at - 1_000) }
        T(clock(at / 1000), Modifier.width(46.dp), size = 14.sp, weight = FontWeight.SemiBold, align = TextAlign.Center)
        Pill("+", small = true) { onMove(at + 1_000) }
    }
}
