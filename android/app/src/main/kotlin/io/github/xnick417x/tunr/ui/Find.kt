package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import java.text.Normalizer

// What is looked for in Settings. Every row leaves by itself when it has none of it, so there's no list to keep up to date.
val LocalFind = compositionLocalOf { "" }

private val MARKS = Regex("\\p{Mn}+")

private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase()

fun matches(find: String, vararg texts: String?): Boolean {
    val all = plain(texts.filterNotNull().joinToString(" "))
    return plain(find).split(' ').all { it in all }
}

@Composable
fun finds(vararg texts: String?): Boolean = LocalFind.current.let { it.isEmpty() || matches(it, *texts) }

// A section while something is looked for: open, and gone when nothing in it fits.
@Composable
private fun FoundGroup(title: Int, content: @Composable () -> Unit) {
    val name = stringResource(title)
    val whole = finds(name)
    Layout({
        T(name, Modifier.padding(start = 28.dp, end = 16.dp, top = 14.dp, bottom = 6.dp), size = 13.sp, weight = FontWeight.SemiBold, color = Ink.dim)
        Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill)) {
            CompositionLocalProvider(LocalFind provides if (whole) "" else LocalFind.current) { content() }
        }
    }) { parts, room ->
        val (head, rows) = parts.map { it.measure(room.copy(minWidth = 0, minHeight = 0)) }
        if (rows.height == 0) layout(room.maxWidth, 0) {} else layout(room.maxWidth, head.height + rows.height) {
            head.placeRelative(0, 0)
            rows.placeRelative(0, head.height)
        }
    }
}

// All sections, or a word about it when every one of them is gone.
@Composable
fun Found(find: String, parts: List<Pair<Int, @Composable () -> Unit>>) = Layout({
    CompositionLocalProvider(LocalFind provides find) { Column { parts.forEach { (title, content) -> FoundGroup(title, content) } } }
    Note(stringResource(R.string.settings_find_none), glyph = Glyph.Search)
}) { all, room ->
    val rows = all[0].measure(room)
    val shown = if (rows.height > 0) rows else all[1].measure(room)
    layout(room.maxWidth, shown.height) { shown.placeRelative(0, 0) }
}
