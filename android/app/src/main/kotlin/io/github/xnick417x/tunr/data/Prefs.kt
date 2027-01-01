package io.github.xnick417x.tunr.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class Loudness(val offset: Float) { Off(0f), Quiet(-5f), Normal(0f), Loud(3f) }

// The volume leveling once crossfade goes from "was" to "now" seconds, and whether crossfade turned it on. Only one that's off is changed.
internal fun leveled(was: Int, now: Int, mode: Loudness, byFade: Boolean): Pair<Loudness, Boolean> = when {
    was == 0 && now > 0 && mode == Loudness.Off -> Loudness.Normal to true
    now == 0 && byFade -> Loudness.Off to false
    else -> mode to byFade
}

// Lyrics are shown 200 ms sooner than they were. Timing set by hand before that stays as it looked.
internal const val SOONER = 200

// The timing for all songs, for lyrics by word and by line, and each song's own.
internal fun keptTiming(all: List<Int>, songs: Map<String, Int>): Pair<List<Int>, Map<String, Int>> = when {
    all[0] != 0 -> listOf(all[0] + SOONER, all[1], all[2]) to songs
    all.any { it != 0 } -> all.map { if (it == 0) 0 else it + SOONER } to songs
    else -> all to songs.mapValues { it.value + SOONER }
}

// Settings as Compose state, written through to the phone at once.
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    var signedIn by pref(false)
    var accountName by pref("")
    var accountPhoto by pref("")
    var premium by pref(false)

    var autoplay by pref(true)

    // Autoplay takes its songs from "You might also like" instead of a radio.
    var autoplayRelated by pref(false)
    var personalSearch by pref(false)
    var queueNext by pref(false)
    var highQuality by pref(true)
    var skipSilence by pref(false)
    var skipNonMusic by pref(true)
    var hideExplicit by pref(false)
    var hideVideos by pref(false)
    var reportPlays by pref(true)
    var loudness by pref(Loudness.Off.name)
    var speed by pref(1f)
    var pitch by pref(0f)
    var bass by pref(0)
    var crossfade by pref(0)

    // Volume leveling is only on because crossfade is.
    var fadeLevels by pref(false)
    var reverb by pref(0)
    var room by pref("room")
    var mono by pref(false)
    var balance by pref(0)
    var crossfeed by pref("off")
    var repeat by pref(0)
    var shuffle by pref(false)
    var smart by pref(false)

    // How many of the listener's songs play before a similar one.
    var smartEvery by pref(3)
    var randomShuffle by pref(false)
    var keepQueued by pref(false)
    var dataSaver by pref(false)
    var stopWithApp by pref(false)

    var eqOn by pref(false)
    var eq by pref(List(10) { "0" }.joinToString(","))
    var presets by pref("[]")
    var sourcesMobile by pref(false)
    var sourcesDownload by pref(false)

    var theme by pref("tunr")
    var movingBackground by pref(true)
    var playlistNumbers by pref(false)

    // The lists that are sorted by how often their songs were played here.
    var playedFirst by pref("")
    var translate by pref(true)
    var romanize by pref(true)
    var keepScript by pref("")
    var lyricSize by pref(1f)
    var keepScreenOn by pref(true)
    var lyricsAlone by pref(false)

    // The lyrics page. These defaults leave the lyrics as the theme and their sources have them.
    var lyricShift by pref(0)
    var wordShift by pref(0)
    var lineShift by pref(0)
    var lyricsSooner by pref(false)
    var lyricOrder by pref("")
    var lyricOff by pref("")
    var lyricWeight by pref(0)
    var lyricAlign by pref("")
    var lyricRoom by pref(1)
    var lyricMove by pref("glide")
    var lyricPace by pref(1)
    var romanOnly by pref(false)
    var translateAll by pref(false)
    var translateTo by pref("")
    var translateBack by pref("")
    var translateSkip by pref("")

    var podcasts by pref(true)
    var homeOrder by pref("")
    var homeHidden by pref("")
    var pictures by pref(false)

    var checkUpdates by pref(true)
    var updatesAt by pref(0L)
    var newest by pref("")
    var toldUpdate by pref("")
    // What's wrong with sending plays there: nothing, "lost" or "held", and the last that was told.
    var lastFmTrouble by pref("")
    var listenBrainzTrouble by pref("")
    var toldTrouble by pref("")

    // When the newest themes were looked at last.
    var themesSeen by pref(0L)
    var fixes by pref("")
    var fixesAt by pref(0L)

    var cacheMb by pref(1024)
    var downloadMobile by pref(true)
    var chartCountry by pref("ZZ")

    fun lyricsBack() {
        lyricShift = 0
        wordShift = 0
        lineShift = 0
        lyricOrder = ""
        lyricOff = ""
        lyricSize = 1f
        lyricWeight = 0
        lyricAlign = ""
        lyricRoom = 1
        lyricMove = "glide"
        lyricPace = 1
        keepScreenOn = true
        lyricsAlone = false
        translate = true
        translateAll = false
        translateTo = ""
        translateBack = ""
        translateSkip = ""
        romanize = true
        romanOnly = false
        keepScript = ""
    }

    val gains get() = eq.split(',').map { it.toFloatOrNull() ?: 0f }.let { g -> FloatArray(10) { g.getOrElse(it) { 0f } } }
    val scripts get() = set(keepScript)
    val untranslated get() = set(translateSkip)
    val sourcesOff get() = set(lyricOff)
    val byPlays get() = set(playedFirst)

    // All sources, the preferred ones first. Those an older version didn't know come last.
    val sources get() = (set(lyricOrder).filter { it in LYRIC_SOURCES } + LYRIC_SOURCES).distinct()

    private fun set(s: String) = s.split(',').filterTo(LinkedHashSet()) { it.isNotEmpty() }
    val loudnessMode get() = Loudness.entries.find { it.name == loudness } ?: Loudness.Off

    private fun <T : Any> pref(default: T) = object : ReadWriteProperty<Prefs, T> {
        private var loaded = false
        private var state by mutableStateOf(default)

        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Prefs, property: KProperty<*>): T {
            if (!loaded) {
                loaded = true
                (sp.all[property.name] as? T)?.let { if (it != state) state = it }
            }
            return state
        }

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: T) {
            loaded = true
            state = value
            sp.edit().apply {
                when (value) {
                    is Boolean -> putBoolean(property.name, value)
                    is Int -> putInt(property.name, value)
                    is Float -> putFloat(property.name, value)
                    is Long -> putLong(property.name, value)
                    else -> putString(property.name, value.toString())
                }
            }.apply()
        }
    }
}
