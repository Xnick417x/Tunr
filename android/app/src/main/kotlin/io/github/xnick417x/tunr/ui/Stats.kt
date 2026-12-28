package io.github.xnick417x.tunr.ui

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.listens.Insight
import io.github.xnick417x.tunr.listens.ListenStats
import io.github.xnick417x.tunr.listens.Play
import io.github.xnick417x.tunr.listens.Recaps
import io.github.xnick417x.tunr.listens.StatsMath
import io.github.xnick417x.tunr.listens.StatsPeriod
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Plays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// Times and dates as the phone's language writes them.
private object Said {
    private val here get() = Locale.getDefault()
    private fun day(skeleton: String, d: LocalDate) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(here, skeleton), here).format(d)

    fun time(ms: Long): String {
        val min = (ms + 30_000) / 60_000
        val parts = listOfNotNull(Measure(min / 60, MeasureUnit.HOUR).takeIf { min >= 60 }, Measure(min % 60, MeasureUnit.MINUTE).takeIf { min % 60 > 0 || min < 60 })
        return MeasureFormat.getInstance(here, MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.toTypedArray())
    }

    fun date(d: Long) = LocalDate.ofEpochDay(d).let { day(if (it.year == LocalDate.now().year) "MMMMd" else "MMMMdyyyy", it) }

    fun short(d: Long) = day("MMMd", LocalDate.ofEpochDay(d))

    fun month(d: Long) = day("LLLLyyyy", LocalDate.ofEpochDay(d))

    fun monthShort(d: Long): String = LocalDate.ofEpochDay(d).month.getDisplayName(TextStyle.NARROW_STANDALONE, here)

    fun weekday(i: Int, style: TextStyle): String = DayOfWeek.of(i + 1).getDisplayName(style, here)

    fun hour(minute: Int, exact: Boolean = false): String = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(here, if (DateFormat.is24HourFormat(App.context())) "Hm" else if (exact) "hma" else "ha"), here).format(LocalTime.of(minute / 60, minute % 60))

    fun percent(x: Double): String = java.text.NumberFormat.getPercentInstance(here).format(x)

    fun many(n: Int, ms: Long) = "$n× • ${time(ms)}"
}

private class Bar(val ms: Long, val name: String, val label: String)

private val PERIODS = listOf(StatsPeriod.Week to R.string.stats_week, StatsPeriod.Month to R.string.stats_month, StatsPeriod.Year to R.string.stats_year, StatsPeriod.All to R.string.stats_all_time)

@Composable
fun StatsScreen() {
    var part by rememberSaveable { mutableStateOf(0) }
    var plays by remember { mutableStateOf<List<Play>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { plays = Plays.read() }
    val period = PERIODS[part].first
    val today = LocalDate.now().toEpochDay()
    val all = plays
    val stats by produceState<ListenStats?>(null, all, part) { value = all?.let { withContext(Dispatchers.Default) { StatsMath.of(it, period, today) } } }
    val years by produceState(emptyList<Int>(), all) { value = all?.let { withContext(Dispatchers.Default) { Recaps.years(it, today) } }.orEmpty() }
    fun change(run: io.github.xnick417x.tunr.listens.ListenLog.() -> Unit) = scope.launch {
        Plays.change(run)
        plays = Plays.read()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item(key = "top") {
            TopLine(stringResource(R.string.stats_title)) {
                if (!all.isNullOrEmpty()) IconButton(Glyph.Trash2, stringResource(R.string.clear_history), icon = 19.dp) {
                    Sheets.show {
                        Confirm(stringResource(R.string.stats_clear_ask), stringResource(R.string.clear)) {
                            Plays.forgetOpen()
                            change { clear() }
                        }
                    }
                }
            }
        }
        if (all == null) item(key = "wait") { Waiting() }
        else if (all.none { it.heardMs > 0 }) item(key = "none") { Note(stringResource(R.string.stats_none), glyph = Glyph.TrendingUp) }
        else {
            item(key = "periods") { Segments(PERIODS.map { stringResource(it.second) }, part, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { part = it } }
            years.forEach { y -> item(key = "recap $y") { Panel { Action(Glyph.Sparkles, stringResource(R.string.stats_recap, "$y"), stringResource(R.string.stats_recap_desc)) { Nav.open(Page.Recap(y)) } } } }
            stats?.let { shown(it, period == StatsPeriod.Year) } ?: item(key = "quiet") { Note(stringResource(R.string.stats_quiet)) }
            item(key = "played") { Heading(stringResource(R.string.stats_played)) }
            items(all.asReversed().take(100), key = { "${it.startedMs} ${it.song.id}" }) { p ->
                val back = stringResource(R.string.undo)
                val gone = stringResource(R.string.stats_removed)
                TrackRow(p.song, Modifier.animateItem().padding(horizontal = 8.dp), trailing = {
                    T(DateUtils.getRelativeTimeSpanString(p.startedMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString(), size = 12.sp, color = Ink.dim)
                    IconButton(Glyph.X, stringResource(R.string.ui_remove), icon = 15.dp, color = Ink.faint) {
                        Plays.forgetOpen()
                        change { remove(setOf(p.key)) }
                        Toasts.show(gone, back) { change { restore(p) } }
                    }
                }) { Playback.playSong(p.song) }
            }
        }
    }
}

@Composable
fun RecapScreen(year: Int) {
    val title = stringResource(R.string.stats_recap, "$year")
    val recap by produceState<ListenStats?>(null) { value = Plays.read().let { withContext(Dispatchers.Default) { Recaps.of(it, year, LocalDate.now().toEpochDay())?.stats } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item(key = "top") { TopLine(title) }
        recap?.let { s ->
            item(key = "play") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { Pill(stringResource(R.string.stats_play_top), glyph = Glyph.Play, bright = true) { Playback.play(s.topSongs.map { it.item }, 0, title) } }
            }
            shown(s, true)
        } ?: item(key = "wait") { Waiting() }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) = Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).padding(vertical = 4.dp)) { content() }

private fun LazyListScope.shown(s: ListenStats, months: Boolean) {
    item(key = "sum") {
        Panel {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                T(Said.time(s.heardMs), size = 30.sp, weight = FontWeight.ExtraBold)
                val more = s.change?.let { it - 1 }?.takeIf { kotlin.math.abs(it) >= 0.01 }
                T(
                    if (more == null) stringResource(R.string.stats_per_day, Said.time(s.perDayMs)) else stringResource(if (more > 0) R.string.stats_more else R.string.stats_less, Said.percent(kotlin.math.abs(more))),
                    Modifier.padding(top = 2.dp), size = 13.sp, color = Ink.dim,
                )
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                    Tile("${s.plays}", stringResource(R.string.stats_plays), Modifier.weight(1f))
                    Tile("${s.songs}", stringResource(R.string.nav_songs), Modifier.weight(1f))
                    Tile("${s.artists}", stringResource(R.string.nav_artists), Modifier.weight(1f))
                    Tile("${s.longest?.days ?: 0}", stringResource(R.string.stats_streak), Modifier.weight(1f))
                }
            }
        }
    }
    item(key = "bars") {
        val days = s.bars.all { it.from == it.to }
        Chart(stringResource(R.string.stats_time), s.bars.mapIndexed { i, b ->
            val label = when {
                !days -> if (months || s.bars.size <= 12) Said.monthShort(b.from) else ""
                s.bars.size <= 7 -> Said.weekday(StatsMath.weekday(b.from), TextStyle.SHORT_STANDALONE)
                (s.bars.size - 1 - i) % 7 == 0 -> Said.short(b.from)
                else -> ""
            }
            Bar(b.heardMs, if (days) Said.date(b.from) else Said.month(b.from), label)
        })
    }
    item(key = "hours") { Chart(stringResource(R.string.stats_hours), s.byHour.mapIndexed { h, v -> Bar(v, Said.hour(h * 60), if (h % 6 == 0) Said.hour(h * 60) else "") }) }
    item(key = "weekdays") { Chart(stringResource(R.string.stats_weekdays), s.byWeekday.mapIndexed { i, v -> Bar(v, Said.weekday(i, TextStyle.FULL_STANDALONE), Said.weekday(i, TextStyle.SHORT_STANDALONE)) }) }
    if (s.insights.isNotEmpty()) item(key = "insights") {
        Heading(stringResource(R.string.stats_stood_out))
        Panel { s.insights.take(8).forEach { Found(it) } }
    }
    top(R.string.nav_top_songs, s.topSongs.take(10)) { i, r -> TrackRow(r.item, Modifier.padding(horizontal = 8.dp), number = i + 1, trailing = { T(Said.many(r.plays, r.heardMs), size = 12.sp, color = Ink.dim) }) { Playback.playSong(r.item) } }
    top(R.string.nav_artists, s.topArtists.take(10)) { i, r -> Place(i, r.item.link.name, null, Said.many(r.plays, r.heardMs), r.item.thumbs, true) { r.item.link.id?.let { Nav.open(Page.Artist(it)) } } }
    top(R.string.nav_albums, s.topAlbums.take(10)) { i, r -> Place(i, r.item.link.name, r.item.artist?.name, Said.many(r.plays, r.heardMs), r.item.thumbs, false) { r.item.link.id?.let { Nav.open(Page.Album(it)) } } }
}

private fun <T> LazyListScope.top(title: Int, all: List<T>, row: @Composable (Int, T) -> Unit) {
    if (all.isEmpty()) return
    item(key = "head $title") { Heading(stringResource(title)) }
    itemsIndexed(all, key = { i, _ -> "$title $i" }) { i, r -> row(i, r) }
}

@Composable
private fun Tile(value: String, name: String, modifier: Modifier) = Column(modifier) {
    T(value, size = 18.sp, weight = FontWeight.Bold)
    T(name, Modifier.padding(top = 1.dp), size = 11.5.sp, color = Ink.dim, lines = 2, height = 14.sp)
}

@Composable
private fun Place(i: Int, name: String, by: String?, much: String, thumbs: List<Thumb>, round: Boolean, place: Place = remember { Place() }, onTap: () -> Unit) = Row(Modifier.at(place).fillMaxWidth().tap { place.opens(onTap) }.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
    T("${i + 1}", Modifier.padding(end = 12.dp), size = 13.sp, color = Ink.dim)
    Cover(thumbs, 46.dp, Modifier.size(46.dp), if (round) CircleShape else ThumbShape)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        T(name, size = 15.sp, weight = FontWeight.SemiBold)
        if (by != null) T(by, Modifier.padding(top = 2.dp), size = 12.5.sp, color = Ink.dim)
    }
    T(much, size = 12.sp, color = Ink.dim)
}

// One color for one kind of number. The bar that's tapped, or else the highest, says how much it is.
@Composable
private fun Chart(title: String, bars: List<Bar>) {
    val most = bars.maxOfOrNull { it.ms } ?: 0
    if (most == 0L) return
    var picked by remember(bars) { mutableStateOf<Int?>(null) }
    val on = picked ?: bars.indexOfFirst { it.ms == most }
    Panel {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(title, Modifier.weight(1f), size = 15.sp, weight = FontWeight.SemiBold)
                T("${bars[on].name} • ${Said.time(bars[on].ms)}", size = 12.5.sp, color = Ink.dim)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(96.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
                bars.forEachIndexed { i, b ->
                    val said = "${b.name}, ${Said.time(b.ms)}"
                    Box(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = said }.tap { picked = i }, Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth(if (bars.size > 14) 1f else 0.62f).fillMaxHeight(if (b.ms == 0L) 0.015f else (b.ms.toFloat() / most).coerceAtLeast(0.03f)).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).alpha(if (picked == null || picked == i) 1f else 0.4f).background(if (b.ms == 0L) Ink.fillStrong else LocalAccent.current))
                    }
                }
            }
            // A wide label runs over the empty places beside it.
            Row(Modifier.fillMaxWidth().padding(top = 5.dp).height(14.dp), Arrangement.spacedBy(2.dp)) {
                bars.forEach { b -> Box(Modifier.weight(1f), Alignment.TopCenter) { if (b.label.isNotEmpty()) T(b.label, Modifier.wrapsOver(), size = 10.5.sp, color = Ink.dim) } }
            }
        }
    }
}

private fun Modifier.wrapsOver() = layout { m, room ->
    val p = m.measure(Constraints())
    layout(room.maxWidth, p.height) { p.place((room.maxWidth - p.width) / 2, 0) }
}

// Something worth saying, told by its numbers.
@Composable
private fun Found(i: Insight) {
    @Composable
    fun row(glyph: String, title: Int, text: String, song: Track? = null, artist: String? = null) = Action(glyph, stringResource(title), text) {
        if (song != null) Playback.playSong(song) else if (artist != null) Nav.open(Page.Artist(artist))
    }
    val days = stringResource(R.string.stats_days)
    when (i) {
        is Insight.SongOfTheDay -> row(Glyph.Repeat, R.string.stats_i_day_song, "${i.song.title} • ${i.plays}× • ${Said.date(i.day)}", i.song)
        is Insight.Comeback -> row(Glyph.RotateCcw, R.string.stats_i_comeback, "${i.song.title} • ${days.format("${i.daysAway}")}", i.song)
        is Insight.TopSongFound -> row(Glyph.Heart, R.string.stats_i_found, "${i.song.title} • ${Said.date(i.firstDay)}", i.song)
        is Insight.SongStreak -> row(Glyph.Repeat1, R.string.stats_i_song_streak, "${i.song.title} • ${days.format("${i.days}")}", i.song)
        is Insight.LoveHate -> row(Glyph.SkipForward, R.string.stats_i_love_hate, "${i.song.title} • ${i.plays}× / ${i.skips}×", i.song)
        is Insight.AlwaysFinish -> row(Glyph.CircleCheck, R.string.stats_i_finish, "${i.artist.name} • ${Said.percent(i.finished)}", artist = i.artist.id)
        is Insight.Weekends -> row(Glyph.Headphones, if (i.ratio >= 1) R.string.stats_i_weekends else R.string.stats_i_weekdays, "%.1f×".format(if (i.ratio >= 1) i.ratio else 1 / i.ratio))
        is Insight.BiggestDay -> row(Glyph.TrendingUp, R.string.stats_i_big_day, "${Said.date(i.day)} • ${Said.time(i.heardMs)}")
        is Insight.LongestSession -> row(Glyph.Clock, R.string.stats_i_session, "${Said.date(i.day)} • ${Said.time(i.heardMs)}")
        is Insight.LateNights -> row(Glyph.Timer, R.string.stats_i_late, "${i.nights}× • ${Said.hour(i.latestMinute, exact = true)}")
        is Insight.NightArtist -> row(Glyph.Timer, R.string.stats_i_night, "${i.artist.name} • ${Said.percent(i.share)}", artist = i.artist.id)
        is Insight.NewToYou -> row(Glyph.Sparkles, R.string.stats_i_new, Said.percent(i.share))
        is Insight.BestFind -> row(Glyph.UserPlus, R.string.stats_i_find, "${i.artist.name} • ${i.plays}× • ${Said.date(i.firstDay)}", artist = i.artist.id)
    }
}
