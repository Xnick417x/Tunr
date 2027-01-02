package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import io.github.xnick417x.tunr.BuildConfig
import io.github.xnick417x.tunr.Crash
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.Updates
import io.github.xnick417x.tunr.data.Account
import io.github.xnick417x.tunr.data.Channel
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Loudness
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.SCRIPTS
import io.github.xnick417x.tunr.data.sized
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.play.BANDS
import io.github.xnick417x.tunr.play.CROSSFEEDS
import io.github.xnick417x.tunr.play.Curves
import io.github.xnick417x.tunr.play.EqMath
import io.github.xnick417x.tunr.play.Headphones
import io.github.xnick417x.tunr.play.Listen
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Preset
import io.github.xnick417x.tunr.play.Streams
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object Session {
    suspend fun refresh() {
        if (!Prefs.signedIn) return
        try {
            val a = Engine.ask<Account>("account")
            Prefs.accountName = a.name
            Prefs.accountPhoto = a.photo.orEmpty()
            Prefs.premium = a.premium
        } catch (e: EngineError) {
            if (e.signIn) signedOut()
        }
    }

    suspend fun signIn(cookie: String) {
        tell("sign_in", "cookie" to cookie)
        Prefs.signedIn = true
        Local.ratings.clear()
        Loads.clear()
        refresh()
    }

    fun signedOut() {
        Prefs.signedIn = false
        Prefs.accountName = ""
        Prefs.accountPhoto = ""
        Prefs.premium = false
        Local.ratings.clear()
        Loads.clear()
    }
}

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val resources = LocalResources.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    var find by rememberSaveable { mutableStateOf("") }
    val words = find.trim()
    androidx.activity.compose.BackHandler(find.isNotEmpty()) { find = "" }
    val parts = buildList {
        section(R.string.settings_account) {
            if (Prefs.signedIn) {
                LaunchedEffect(Unit) { Session.refresh() }
                if (finds(Prefs.accountName, "YouTube Premium".takeIf { Prefs.premium })) Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (Prefs.accountPhoto.isNotEmpty()) AsyncImage(sized(Prefs.accountPhoto, 144), null, Modifier.size(46.dp).clip(CircleShape)) else Icon(Glyph.CircleUser, size = 40.dp, color = Ink.dim)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        T(Prefs.accountName.ifEmpty { stringResource(R.string.settings_account) }, size = 16.sp, weight = FontWeight.SemiBold)
                        if (Prefs.premium) T("YouTube Premium", Modifier.padding(top = 2.dp), size = 12.5.sp, color = LocalAccent.current)
                    }
                }
                Action(Glyph.Users, stringResource(R.string.switch_channel)) { Sheets.show { ChannelSheet() } }
                Toggle(stringResource(R.string.report_plays), stringResource(R.string.report_plays_desc), Prefs.reportPlays) { Prefs.reportPlays = it }
                val ask = stringResource(R.string.sign_out_ask)
                val yes = stringResource(R.string.sign_out)
                Action(Glyph.LogOut, yes) {
                    Sheets.show {
                        Confirm(ask, yes) {
                            act {
                                tell("sign_out")
                                android.webkit.CookieManager.getInstance().removeAllCookies(null)
                                Session.signedOut()
                            }
                        }
                    }
                }
            } else {
                Action(Glyph.CircleUser, stringResource(R.string.login_youtube), stringResource(R.string.nav_library_sign_in)) { Nav.open(Page.SignIn) }
                phoneAccount { SignInAs.email = it; Nav.open(Page.SignIn) }?.let { pick -> Action(null, stringResource(R.string.phone_account), stringResource(R.string.phone_account_desc)) { pick() } }
            }
            Action(Glyph.ListPlus, stringResource(R.string.import_title), stringResource(R.string.import_desc)) { Nav.open(Page.Import) }
            Action(Glyph.TrendingUp, stringResource(R.string.stats_title), stringResource(R.string.stats_desc)) { Nav.open(Page.Stats) }
            ScrobbleRows()
            ComputerRows()
        }
        section(R.string.appearance) {
            Action(null, stringResource(R.string.themes), Themes.now.name) { Nav.open(Page.Themes) }
            Action(Glyph.House, stringResource(R.string.home_sections), stringResource(R.string.home_sections_desc)) { Nav.open(Page.HomeSections) }
            Toggle(stringResource(R.string.moving_background), stringResource(R.string.moving_background_desc), Prefs.movingBackground) { Prefs.movingBackground = it }
            Toggle(stringResource(R.string.playlist_numbers), stringResource(R.string.playlist_numbers_desc), Prefs.playlistNumbers) { Prefs.playlistNumbers = it }
            Toggle(stringResource(R.string.lyrics_alone), stringResource(R.string.lyrics_alone_desc), Prefs.lyricsAlone) { Prefs.lyricsAlone = it }
        }
        section(R.string.settings_playback) {
            Toggle(stringResource(R.string.settings_autoplay), stringResource(R.string.settings_autoplay_desc), Prefs.autoplay) { Prefs.autoplay = it }
            if (Prefs.autoplay) Choice(stringResource(R.string.autoplay_from), listOf(stringResource(R.string.ui_radio), stringResource(R.string.player_related)), if (Prefs.autoplayRelated) 1 else 0, stringResource(R.string.autoplay_from_desc)) { Prefs.autoplayRelated = it == 1 }
            Toggle(stringResource(R.string.queue_next), stringResource(R.string.queue_next_desc), Prefs.queueNext) { Prefs.queueNext = it }
            Toggle(stringResource(R.string.keep_queue), stringResource(R.string.keep_queue_desc), Prefs.keepQueued) { Prefs.keepQueued = it }
            Toggle(stringResource(R.string.settings_skip_non_music_parts), stringResource(R.string.settings_skip_non_music_parts_desc), Prefs.skipNonMusic) { Prefs.skipNonMusic = it }
            Toggle(stringResource(R.string.settings_hide_explicit_songs), stringResource(R.string.settings_hide_explicit_songs_desc), Prefs.hideExplicit) { Prefs.hideExplicit = it }
            Toggle(stringResource(R.string.settings_hide_videos_in_search), stringResource(R.string.settings_hide_videos_in_search_desc), Prefs.hideVideos) { Prefs.hideVideos = it }
            if (Prefs.signedIn) Toggle(stringResource(R.string.personal_search), stringResource(R.string.personal_search_desc), Prefs.personalSearch) {
                Prefs.personalSearch = it
                act {
                    tell("settings", "personal_search" to it)
                    Loads.drop("search/")
                }
            }
            Action("", stringResource(R.string.hidden_title), Hidden.list.run { songs.size + artists.size }.takeIf { it > 0 }?.toString()) { Nav.open(Page.Hidden) }
            Toggle(stringResource(R.string.settings_show_podcasts), stringResource(R.string.settings_show_podcasts_desc), Prefs.podcasts) {
                Prefs.podcasts = it
                act {
                    tell("settings", "podcasts" to it)
                    Loads.drop("home/")
                }
            }
            Toggle(stringResource(R.string.stop_with_app), stringResource(R.string.stop_with_app_desc), Prefs.stopWithApp) { Prefs.stopWithApp = it }
        }
        section(R.string.settings_sound) {
            Toggle(stringResource(R.string.settings_high_quality_audio), stringResource(R.string.settings_high_quality_audio_desc), Prefs.highQuality) { Prefs.highQuality = it }
            Toggle(stringResource(R.string.data_saver), stringResource(R.string.data_saver_desc), Prefs.dataSaver) { Prefs.dataSaver = it }
            Choice(
                stringResource(R.string.volume_leveling),
                Loudness.entries.map { stringResource(mapOf(Loudness.Off to R.string.level_off, Loudness.Quiet to R.string.level_quiet, Loudness.Normal to R.string.level_normal, Loudness.Loud to R.string.level_loud).getValue(it)) },
                Prefs.loudnessMode.ordinal,
            ) {
                Playback.setLeveling(Loudness.entries[it])
            }
            Action(Glyph.SlidersVertical, stringResource(R.string.settings_equalizer), stringResource(R.string.settings_equalizer_desc), words = stringResource(R.string.headphones)) { Nav.open(Page.Equalizer) }
            Action(Glyph.Gauge, stringResource(R.string.settings_playback_speed), stringResource(R.string.speed_desc)) { Sheets.show { SpeedSheet() } }
            val lengths = listOf(0, 3, 6, 9, 12)
            Choice(stringResource(R.string.settings_crossfade_songs), lengths.map { if (it == 0) stringResource(R.string.ui_off) else stringResource(R.string.ui_duration_seconds, "$it") }, lengths.indexOf(Prefs.crossfade), stringResource(R.string.settings_crossfade_songs_desc)) { Playback.setCrossfade(lengths[it]) }
            Choice(stringResource(R.string.settings_headphone_crossfeed), listOf(R.string.ui_off, R.string.ui_crossfeed_light, R.string.ui_crossfeed_medium, R.string.ui_crossfeed_strong).map { stringResource(it) }, CROSSFEEDS.indexOf(Prefs.crossfeed), stringResource(R.string.settings_headphone_crossfeed_desc)) {
                Prefs.crossfeed = CROSSFEEDS[it]
                Playback.applySound()
            }
            Toggle(stringResource(R.string.settings_mono_audio), stringResource(R.string.settings_mono_audio_desc), Prefs.mono) {
                Prefs.mono = it
                Playback.applySound()
            }
            if (finds(stringResource(R.string.settings_balance), stringResource(R.string.settings_balance_desc))) Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                Row {
                    T(stringResource(R.string.settings_balance), Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
                    T("%+d%%".format(Prefs.balance).replace("+0%", "0%"), size = 13.sp, color = Ink.dim)
                }
                T(stringResource(R.string.settings_balance_desc), Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim, lines = 5, height = 16.5.sp)
                Slider(Prefs.balance.toFloat(), -100f..100f, stringResource(R.string.settings_balance), step = 5f) {
                    Prefs.balance = it.roundToInt()
                    Playback.applySound()
                }
            }
            Action(Glyph.Music, stringResource(R.string.settings_sources), stringResource(R.string.settings_sources_empty)) { Sheets.show { SourcesSheet() } }
            if (Playback.sounds.songs.isNotEmpty()) Action(Glyph.Music, stringResource(R.string.settings_remembered_songs)) { Sheets.show { RememberedSongs() } }
            Toggle(stringResource(R.string.skip_silence), stringResource(R.string.skip_silence_desc), Prefs.skipSilence) {
                Prefs.skipSilence = it
                Playback.applySound()
            }
        }
        section(R.string.settings_lyrics_and_now_playing) {
            Action(Glyph.MicVocal, stringResource(R.string.settings_lyrics), stringResource(R.string.lyrics_options_desc), words = LYRIC_WORDS.map { stringResource(it) }.joinToString(" ")) { Nav.open(Page.Lyrics) }
            Choice(stringResource(R.string.ui_shuffle), listOf(R.string.shuffle_balanced, R.string.shuffle_random).map { stringResource(it) }, if (Prefs.randomShuffle) 1 else 0, stringResource(R.string.shuffle_desc)) { Prefs.randomShuffle = it == 1 }
            val every = listOf(1, 2, 3, 4, 5, 7, 10)
            Choice(stringResource(R.string.settings_smart_shuffle), every.map { "$it" }, every.indexOf(Prefs.smartEvery), stringResource(R.string.smart_every_desc)) { Playback.mixEvery(every[it]) }
        }
        section(R.string.settings_storage) {
            BackupRows()
            Toggle(stringResource(R.string.download_mobile), null, Prefs.downloadMobile) {
                Prefs.downloadMobile = it
                if (io.github.xnick417x.tunr.play.Downloads.waiting.isNotEmpty()) io.github.xnick417x.tunr.play.Downloads.start()
            }
            val sizes = listOf(256, 512, 1024, 2048, 4096)
            Choice(stringResource(R.string.cache_limit), sizes.map { if (it < 1024) "$it MB" else "${it / 1024} GB" }, sizes.indexOf(Prefs.cacheMb).coerceAtLeast(0), stringResource(R.string.cache_limit_desc)) { Prefs.cacheMb = sizes[it] }
            var used by remember { mutableLongStateOf(-1L) }
            suspend fun measure() = withContext(Dispatchers.IO) { Streams.cache.cacheSpace + (SingletonImageLoader.get(context).diskCache?.size ?: 0) + runCatching { Engine.ask<Long>("cache_size") }.getOrDefault(0) }
            LaunchedEffect(Unit) { used = measure() }
            Action(Glyph.Trash2, stringResource(R.string.clear_cache), if (used >= 0) android.text.format.Formatter.formatShortFileSize(context, used) else null) {
                act {
                    val before = used
                    withContext(Dispatchers.IO) {
                        // The playing song keeps what it has loaded.
                        Streams.clear(Playback.track?.id)
                        Listen.clear()
                        Lyric.clear()
                        SingletonImageLoader.get(context).diskCache?.clear()
                    }
                    tell("clear_cache")
                    used = measure()
                    Toasts.show(resources.getString(R.string.settings_cache_cleared, android.text.format.Formatter.formatShortFileSize(context, (before - used).coerceAtLeast(0))))
                }
            }
        }
        section(R.string.settings_about) {
            Action(Glyph.Info, "${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME}", stringResource(R.string.about_app)) { open("https://github.com/Xnick417x/Tunr") }
            Updates.ready?.let { v -> Action(Glyph.Download, stringResource(R.string.window_update_available), v) { open(Updates.PAGE) } }
            Toggle(stringResource(R.string.check_updates), stringResource(R.string.check_updates_desc), Prefs.checkUpdates) { Prefs.checkUpdates = it }
            Action(Glyph.CircleAlert, stringResource(R.string.report_problem), stringResource(R.string.report_problem_desc)) {
                if (Crash.read() == null) open(Crash.issue(null).toString()) else Sheets.show { CrashSheet() }
            }
            Action(Glyph.Heart, stringResource(R.string.open_source), stringResource(R.string.open_source_desc)) { Nav.open(Page.Credits) }
            Action(Glyph.MicVocal, stringResource(R.string.settings_lyrics), stringResource(R.string.settings_about_lyrics_sources)) { open("https://better-lyrics.boidu.dev") }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item { TopLine(stringResource(R.string.settings_title)) }
        item { Box(Modifier.padding(horizontal = 12.dp)) { Field(find, stringResource(R.string.settings_find), Glyph.Search) { find = it } } }
        if (words.isEmpty()) parts.forEach { (title, content) -> item(key = title) { Group(title, content) } }
        else item(key = "found") {
            Found(words, parts)
            // Room for the keyboard.
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime))
        }
    }
}

// What the lyrics' own page has, so it's found by it.
private val LYRIC_WORDS = listOf(
    R.string.lyrics_size, R.string.settings_line_weight, R.string.lyrics_align, R.string.line_spacing, R.string.movement, R.string.keep_screen_on, R.string.settings_timing_offset,
    R.string.settings_word_synced_trim, R.string.settings_line_synced_trim, R.string.show_translation, R.string.translate_all, R.string.settings_translate_into, R.string.settings_sources,
)

// What a crash left, to read before anything is sent.
@Composable
fun CrashSheet() = Sheet(stringResource(R.string.report_problem)) {
    val context = LocalContext.current
    val text = remember { Crash.read().orEmpty() }
    T(stringResource(R.string.crash_about), Modifier.padding(horizontal = 20.dp, vertical = 4.dp), size = 13.5.sp, color = Ink.dim, lines = 6, height = 18.sp)
    MenuRow(Glyph.Globe, stringResource(R.string.open_github)) {
        Sheets.close()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Crash.issue(text))) }
    }
    MenuRow(Glyph.Trash2, stringResource(R.string.ui_delete)) {
        Crash.delete()
        Sheets.close()
    }
    T(text, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), size = 11.sp, color = Ink.dim, lines = 200, height = 15.sp)
}

private fun MutableList<Pair<Int, @Composable () -> Unit>>.section(title: Int, content: @Composable () -> Unit) = add(title to content)

@Composable
fun Group(title: Int, content: @Composable () -> Unit) {
    // Closed until it's tapped, so all of them fit on the screen.
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 1f else 0f, Motion.settle(), label = "turn")
    Column(Modifier.padding(horizontal = 12.dp).padding(top = 10.dp)) {
        Column(Modifier.fillMaxWidth().clip(PanelShape).background(Ink.fill)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).tap { open = !open }.semantics { if (open) collapse { open = false; true } else expand { open = true; true } }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                T(stringResource(title), Modifier.weight(1f), size = 16.sp, weight = FontWeight.SemiBold)
                Icon(Glyph.ChevronDown, Modifier.graphicsLayer { rotationZ = 180f * turn }, size = 19.dp, color = Ink.dim)
            }
            AnimatedVisibility(open, enter = expandVertically(Motion.settle()) + fadeIn(), exit = shrinkVertically(Motion.settle()) + fadeOut()) { Column(Modifier.padding(bottom = 4.dp)) { content() } }
        }
    }
}

@Composable
fun Switch(on: Boolean) {
    val at by animateFloatAsState(if (on) 1f else 0f, spring(0.72f, 520f), label = "switch")
    val (accent, bg) = LocalAccent.current to Ink.bg
    Canvas(Modifier.size(44.dp, 26.dp)) {
        val r = size.height / 2
        drawRoundRect(androidx.compose.ui.graphics.lerp(Ink.veil(0.18f), accent, at), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
        // A bright accent would hide a white knob.
        val knob = if (accent.luminance() > 0.6f) androidx.compose.ui.graphics.lerp(Color.White, bg, at) else Color.White
        drawCircle(knob, r * 0.76f, Offset(r + (size.width - 2 * r) * at, r))
    }
}

@Composable
fun Toggle(title: String, about: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    if (!finds(title, about)) return
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(on, null, Press, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            T(title, size = 15.sp, weight = FontWeight.Medium, lines = 2, height = 19.sp)
            if (about != null) T(about, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim, lines = 6, height = 16.5.sp)
        }
        Switch(on)
    }
}

@Composable
fun Action(glyph: String?, title: String, about: String? = null, place: Place = remember { Place() }, words: String? = null, onTap: () -> Unit) {
    if (!finds(title, about, words)) return
    Row(
        // A page grows out of the row that opens it.
        Modifier.at(place).fillMaxWidth().heightIn(min = 54.dp).tap { Nav.from(place.rect?.let { Nav.Origin(it, emptyList(), false, row = true) }, onTap) }.padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The themes' row shows the theme's own colors.
        if (glyph == "") Unit else if (glyph != null) Icon(glyph, size = 19.dp, color = Ink.dim)
        else Box(Modifier.size(19.dp).clip(CircleShape).background(LocalAccent.current).border(1.5.dp, Ink.text, CircleShape))
        Column(Modifier.weight(1f).padding(start = if (glyph == "") 0.dp else 14.dp)) {
            T(title, size = 15.sp, weight = FontWeight.Medium, lines = 2, height = 19.sp)
            if (about != null) T(about, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim, lines = 6, height = 16.5.sp)
        }
    }
}

@Composable
fun Choice(title: String, names: List<String>, now: Int, about: String? = null, onPick: (Int) -> Unit) {
    if (!finds(title, about, *names.toTypedArray())) return
    Column(Modifier.padding(vertical = 11.dp)) {
        T(title, Modifier.padding(horizontal = 16.dp), size = 15.sp, weight = FontWeight.Medium)
        if (about != null) T(about, Modifier.padding(horizontal = 16.dp).padding(top = 3.dp), size = 12.5.sp, color = Ink.dim, lines = 5, height = 16.5.sp)
        Chips(names.mapIndexed { i, n -> n to (i == now) }, Modifier.padding(top = 9.dp), onPick)
    }
}

fun languageName(code: String) = java.util.Locale.forLanguageTag(code).run { (if (country.isEmpty()) getDisplayLanguage(java.util.Locale.getDefault()) else getDisplayName(java.util.Locale.getDefault())).replaceFirstChar { it.titlecase() } }

@Composable
fun ScriptsSheet() = Languages(stringResource(R.string.keep_script), SCRIPTS, Prefs.scripts) { code -> Prefs.keepScript = Prefs.scripts.flip(code) }

fun Set<String>.flip(one: String) = (if (one in this) this - one else this + one).joinToString(",")

// "first" is what stands above the languages, for none of them.
@Composable
fun Languages(title: String, codes: List<String>, on: Set<String>, first: String? = null, onPick: (String) -> Unit) = Sheet(title, scroll = false) {
    val names = remember { codes.map { it to languageName(it) }.sortedBy { it.second } }
    LazyColumn(Modifier.heightIn(max = sheetRoom())) {
        if (first != null) item { MenuRow(if (on.isEmpty()) Glyph.Check else null, first) { onPick("") } }
        items(names) { (code, name) -> MenuRow(if (code in on) Glyph.Check else null, name) { onPick(code) } }
    }
}

@Composable
private fun ChannelSheet() = Sheet(stringResource(R.string.switch_channel)) {
    val load = rememberLoad("channels") { Engine.ask<List<Channel>>("channels") }
    val problem = load.problem
    load.value?.forEach { c ->
        MenuRow(Glyph.CircleUser, c.name, detail = c.handle) {
            Sheets.close()
            act {
                tell("use_channel", "page_id" to c.pageId.orEmpty())
                Local.ratings.clear()
                Loads.clear()
                Session.refresh()
            }
        }
    } ?: if (problem != null) Problem(problem) { load.refresh() } else Waiting()
}

private val PRESETS = listOf(
    R.string.settings_eq_flat to "0,0,0,0,0,0,0,0,0,0",
    R.string.settings_eq_bass_boost to "6,5,4,2,0.5,0,0,0,0,0",
    R.string.settings_eq_treble_boost to "0,0,0,0,0,0.5,2,4,5,6",
    R.string.settings_eq_vocal to "-2,-2,-1,0,2,3,3,2,0,-1",
    R.string.settings_eq_rock to "4,3,2,0,-1,-1,1,2,3,4",
    R.string.settings_eq_pop to "-1,1,2,3,2,0,-1,-1,1,1",
    R.string.settings_eq_electronic to "5,4,1,0,-2,0,1,2,4,5",
    R.string.settings_eq_acoustic to "3,3,2,1,1,1,2,3,2,2",
    R.string.settings_eq_classical to "3,2,1,0,0,0,-1,1,2,3",
    R.string.settings_eq_late_night to "5,4,2,0,0,0,0,1,3,4",
)

@Composable
fun EqualizerScreen() {
    val room = LocalRoom.current
    val high = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - room.calculateTopPadding() - room.calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = room) {
        item { TopLine(stringResource(R.string.settings_equalizer)) }
        item { EqualizerSwitch(stringResource(R.string.settings_equalizer_desc)) }
        item { Bands(high - 196.dp) { Sheets.close() } }
    }
}

// The same over the player, so the song stays in view.
@Composable
fun EqualizerSheet(): Unit = Sheet {
    EqualizerSwitch(null)
    Bands(sheetRoom() - 110.dp) { Sheets.show { EqualizerSheet() } }
}

@Composable
private fun EqualizerSwitch(about: String?) = Column {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).toggleable(Prefs.eqOn, null, Press, role = Role.Switch) {
            Prefs.eqOn = it
            Playback.applySound()
        }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(stringResource(R.string.settings_equalizer), Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
        Pill(stringResource(R.string.ui_back_normal), Modifier.padding(horizontal = 12.dp), small = true) {
            Prefs.eq = PRESETS[0].second
            Playback.applySound()
        }
        Switch(Prefs.eqOn)
    }
    if (about != null) T(about, Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp), size = 12.5.sp, color = Ink.dim, lines = 3, height = 16.5.sp)
    Playback.output?.let { (key, name) -> Flip(stringResource(R.string.keep_output, name), Playback.sounds.output(key) != null, Modifier.padding(horizontal = 16.dp)) { Playback.keepHere(it) } }
}

// All of it is seen at once: the bands share what "high" leaves them.
@Composable
private fun Bands(high: Dp, back: () -> Unit) {
    fun set(gains: String) {
        Prefs.eqOn = true
        Prefs.eq = gains
        Playback.applySound()
    }
    val gains = Prefs.gains
    val same = { p: String -> p.split(',').map { it.toFloat() } == gains.toList() }
    val row = ((high - 132.dp) / 10).coerceIn(24.dp, 36.dp)
    Column {
        // The listener's own come first, and what can be done with the bands as they are now stands before them.
        val own = Curves.saved
        val mine = own.find { it.gains == gains.toList() }
        val custom = mine == null && PRESETS.none { same(it.second) }
        val first = listOfNotNull(stringResource(R.string.headphones), if (mine != null) stringResource(R.string.ui_remove) else if (custom) stringResource(R.string.save_preset) else null)
        Chips(first.map { it to false } + own.map { it.name to (it == mine) } + PRESETS.map { (n, p) -> stringResource(n) to (mine == null && same(p)) }, Modifier.padding(top = 4.dp)) { i ->
            val n = i - first.size
            when {
                i == 0 -> Sheets.show { HeadphonesSheet(::set, back) }
                n < 0 -> if (mine != null) Curves.drop(mine) else Sheets.show { SavePreset(gains.toList(), back) }
                n < own.size -> set(own[n].gains.joinToString(","))
                else -> set(PRESETS[n - own.size].second)
            }
        }
        Curve(gains, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { i, v -> set(Prefs.gains.copyOf().also { it[i] = v }.joinToString(",")) }
        repeat(10) { i ->
            val name = if (BANDS[i] >= 1000) "${(BANDS[i] / 1000).toInt()} kHz" else "${BANDS[i].toInt()} Hz"
            Row(Modifier.height(row).padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                T(name, Modifier.size(56.dp, 18.dp), size = 13.sp, color = Ink.dim)
                Slider(gains[i], -12f..12f, name, Modifier.weight(1f), step = 0.5f, color = LocalAccent.current) { v -> set(gains.copyOf().also { it[i] = v }.joinToString(",")) }
                T("%+.1f".format(gains[i]), Modifier.size(40.dp, 18.dp), size = 13.sp)
            }
        }
    }
}

@Composable
private fun RememberedSongs() = Sheet(stringResource(R.string.settings_remembered_songs), scroll = false) {
    LazyColumn(Modifier.heightIn(max = sheetRoom())) {
        items(Playback.sounds.songs.reversed()) { s ->
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T(s.title, weight = FontWeight.Medium)
                    T(s.artist, size = 12.5.sp, color = Ink.dim)
                }
                Pill(stringResource(R.string.settings_remembered_forget), small = true) { Playback.forget(s.id) }
            }
        }
    }
}

@Composable
private fun SavePreset(gains: List<Float>, back: () -> Unit) = Sheet(stringResource(R.string.save_preset)) {
    var name by remember { mutableStateOf("") }
    fun save() {
        if (name.isBlank()) return
        Curves.keep(Preset(name.trim(), gains))
        back()
    }
    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Field(name, stringResource(R.string.dialog_name), focus = true, onDone = ::save) { name = it } }
    Pill(stringResource(R.string.settings_save), Modifier.padding(16.dp).fillMaxWidth(), bright = true, onTap = ::save)
}

// The one picked is kept as a preset with its name.
@Composable
private fun HeadphonesSheet(set: (String) -> Unit, back: () -> Unit) = Sheet(stringResource(R.string.headphones), scroll = false) {
    var asked by remember { mutableStateOf("") }
    var all by remember { mutableStateOf<List<Headphones>?>(emptyList()) }
    var tried by remember { mutableIntStateOf(0) }
    LaunchedEffect(tried) { all = Curves.all() }
    val scope = rememberCoroutineScope()
    val offline = stringResource(R.string.nav_offline)
    T(stringResource(R.string.headphones_desc), Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), size = 12.5.sp, color = Ink.dim, lines = 3, height = 16.5.sp)
    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Field(asked, stringResource(R.string.settings_search), Glyph.Search) { asked = it } }
    val list = all
    if (list == null) Problem(EngineError("offline", offline)) {
        all = emptyList()
        tried++
    } else if (list.isEmpty()) Waiting(Modifier.height(120.dp)) else {
        val found = remember(asked, list) { if (asked.isBlank()) emptyList() else Curves.find(list, asked) }
        LazyColumn(Modifier.height(sheetRoom() * 0.6f)) {
            items(found) { h ->
                MenuRow(Glyph.Headphones, h.name, detail = h.by) {
                    scope.launch {
                        val gains = Curves.of(h) ?: return@launch Toasts.show(EngineError("offline", offline))
                        Curves.keep(Preset(h.name, gains))
                        set(gains.joinToString(","))
                        back()
                    }
                }
            }
        }
    }
}

@Composable
private fun Curve(gains: FloatArray, modifier: Modifier, onBand: (Int, Float) -> Unit) {
    var held by remember { mutableIntStateOf(-1) }
    val haptic = LocalHapticFeedback.current
    // The dot nearest to the finger goes up and down with it, wherever on the curve it began.
    val drag = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val i = (down.position.x / size.width * 9).roundToInt().coerceIn(0, 9)
            val from = Prefs.gains[i]
            held = i
            var had = from
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            drag(down.id) { c ->
                c.consume()
                val to = ((from - (c.position.y - down.position.y) / size.height * 28) * 2).roundToInt() / 2f
                if (to.coerceIn(-12f, 12f) != had) onBand(i, to.coerceIn(-12f, 12f).also { had = it })
            }
            held = -1
        }
    }
    val accent = if (Prefs.eqOn) LocalAccent.current else Ink.faint
    val points = remember(Prefs.eq) {
        val coefs = EqMath.design(gains, 48_000.0)
        FloatArray(97) { EqMath.curve(coefs, 31.25 * Math.pow(2.0, it / 96.0 * 9), 48_000.0).toFloat() }
    }
    Canvas(modifier.fillMaxWidth().height(84.dp).then(drag)) {
        val y = { db: Float -> size.height / 2 - db / 14f * size.height / 2 }
        drawLine(Ink.veil(0.12f), Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx())
        val path = Path().apply { points.forEachIndexed { i, db -> (size.width * i / 96).let { x -> if (i == 0) moveTo(x, y(db)) else lineTo(x, y(db)) } } }
        drawPath(path, accent, style = Stroke(2.5.dp.toPx()))
        BANDS.forEachIndexed { i, f -> drawCircle(accent, (if (i == held) 8.dp else 5.dp).toPx(), Offset(size.width * (log2(f / 31.25f) / 9f), y(gains[i]))) }
    }
}
