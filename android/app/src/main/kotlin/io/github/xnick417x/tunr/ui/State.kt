package io.github.xnick417x.tunr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Rect
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

sealed interface Page {
    data object Home : Page
    data object Explore : Page
    data object Search : Page
    data object Library : Page
    data class Album(val id: String) : Page
    data class Playlist(val id: String) : Page
    data class Artist(val id: String) : Page
    data class Moods(val title: String, val moods: List<io.github.xnick417x.tunr.data.Mood>) : Page
    data class Mood(val params: String, val title: String) : Page
    data class ReleaseList(val title: String, val source: JsonElement, val cards: List<Card>) : Page
    data class Cards(val title: String, val cards: List<Card>) : Page
    data object NewReleases : Page
    data object ListenAgain : Page
    data object Liked : Page
    data object History : Page
    data object Downloaded : Page
    data object Cached : Page
    data object Settings : Page
    data object Equalizer : Page
    data object Lyrics : Page
    data object Themes : Page
    data object Credits : Page
    data object Hidden : Page
    data object SignIn : Page
    data object Import : Page
    data object HomeSections : Page
    data object Stats : Page
    data class Recap(val year: Int) : Page
    data object SpotifySignIn : Page
}

// Settings and what it opens come and go quickly.
val Page.ofSettings get() = this in setOf(Page.Settings, Page.Equalizer, Page.Lyrics, Page.Themes, Page.Credits, Page.Hidden, Page.SignIn, Page.Import, Page.SpotifySignIn, Page.HomeSections, Page.Stats)

enum class Tab(val root: Page) { Home(Page.Home), Explore(Page.Explore), Search(Page.Search), Library(Page.Library) }

// A page and how deep in its tab it is, which tells forward from back.
data class Spot(val tab: Tab, val depth: Int, val page: Page)

// Each tab keeps its own pages, so switching back finds them as they were.
object Nav {
    var tab by mutableStateOf(Tab.Home)
        private set
    private val stacks: Map<Tab, SnapshotStateList<Page>> = Tab.entries.associateWith { mutableStateListOf(it.root) }
    var player by mutableStateOf(false)

    // Counted up when a tab is tapped again at its root, which scrolls it to the top.
    var toTop by mutableStateOf(0)
        private set

    // The card a page was opened from, which it grows out of and returns to.
    class Origin(val at: Rect, val thumbs: List<Thumb>, val round: Boolean, val row: Boolean = false)

    // Opened from a menu or a link, a page has no card. It comes from the middle and goes there.
    private val middle = Origin(Rect.Zero, emptyList(), false, row = true)

    private val origins = HashMap<Spot, Origin>()
    private var card: Origin? = null

    fun origin(s: Spot) = origins[s]

    fun from(o: Origin?, open: () -> Unit) {
        card = o
        open()
        card = null
    }

    val stack get() = stacks.getValue(tab)
    val page get() = stack.last()
    val canGoBack get() = stack.size > 1 || tab != Tab.Home
    val spot get() = Spot(tab, stack.size, page)

    // While songs are picked, a finger on the page doesn't leave it.
    var picking = false
    val leaves get() = stack.size > 1 && !player && !picking

    // Where going back leads.
    val before get() = if (stack.size > 1) Spot(tab, stack.size - 1, stack[stack.size - 2]) else stacks.getValue(Tab.Home).let { Spot(Tab.Home, it.size, it.last()) }

    fun pick(t: Tab) {
        player = false
        Dock.tucked = false
        if (t == tab) {
            if (stack.size > 1) stack.removeRange(1, stack.size) else toTop++
        }
        tab = t
    }

    fun open(to: Page) {
        // An episode names its show as its artist.
        val p = if (to is Page.Artist && to.id.startsWith("MPSP")) Page.Playlist(to.id) else to
        player = false
        seek = null
        Sheets.close()
        if (page == p) return
        stack.add(p)
        origins[spot] = card ?: middle
    }

    fun open(t: Target, tracks: List<Track>? = null) = when (t) {
        is Target.Song -> if (Now.reopen(t.track)) Unit else if (tracks != null) Now.play(tracks, tracks.indexOf(t.track)) else Now.playSong(t.track)
        is Target.Album -> open(Page.Album(t.id))
        is Target.Playlist -> open(Page.Playlist(t.id))
        is Target.Artist -> open(Page.Artist(t.id))
    }

    // The list that goes to a song once it's there, as in Playback.origin, and the song.
    var seek by mutableStateOf<Pair<String, String>?>(null)

    // Where the music plays from.
    fun source(origin: String, song: String?) {
        val id = origin.substringAfter('/', "")
        val page = when (origin.substringBefore('/')) {
            "album" -> Page.Album(id)
            "playlist" -> Page.Playlist(id)
            "artist" -> Page.Artist(id)
            "liked" -> Page.Liked
            "history" -> Page.History
            "downloads" -> Page.Downloaded
            "cached" -> Page.Cached
            "search" -> return pick(Tab.Search)
            else -> return
        }
        open(page)
        if (page !is Page.Artist) seek = song?.let { origin to it }
    }

    fun back() {
        seek = null
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else tab = Tab.Home
    }

    fun replace(p: Page) {
        back()
        open(p)
    }
}

// One answer of the engine, kept so going back to a page doesn't load it again.
class Load<T>(private val get: suspend () -> T) {
    var value by mutableStateOf<T?>(null)
    var problem by mutableStateOf<EngineError?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var job: Job? = null

    // Whether its page has shown it before, so it only rises into place once.
    var seen = false

    fun refresh() {
        job?.cancel()
        loading = true
        problem = null
        job = ui.launch {
            try {
                value = get()
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineError) {
                problem = e
                if (value != null) Toasts.show(e)
            } catch (e: Exception) {
                android.util.Log.w("Tunr", "can't read an answer", e)
                problem = EngineError("other", e.message.orEmpty())
            }
            loading = false
        }
    }
}

object Loads {
    private val kept = object : LinkedHashMap<String, Load<*>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Load<*>>) = size > 60
    }
    var round by mutableStateOf(0)
        private set

    @Suppress("UNCHECKED_CAST")
    fun <T> of(key: String, get: suspend () -> T): Load<T> = kept.getOrPut(key) { Load(get).also { it.refresh() } } as Load<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> had(key: String): T? = kept[key]?.value as T?

    fun drop(prefix: String) {
        kept.keys.filter { it.startsWith(prefix) }.forEach { kept.remove(it) }
        round++
    }

    fun clear() = drop("")
}

@Composable
fun <T> rememberLoad(key: String, get: suspend () -> T): Load<T> = remember(key, Loads.round) {
    Loads.of(key, get).also { if (it.value == null && !it.loading) it.refresh() }
}

class Toast(val text: String, val action: String? = null, val run: () -> Unit = {})

object Toasts {
    var now by mutableStateOf<Toast?>(null)

    fun show(text: String, action: String? = null, run: () -> Unit = {}) {
        now = Toast(text, action, run)
    }

    fun show(e: EngineError) = show(e.message.orEmpty())
}

// The menu or dialog over everything, if one is open.
object Sheets {
    var now by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set

    fun show(content: @Composable () -> Unit) {
        now = content
    }

    fun close() {
        now = null
    }
}

// Runs something asked for by a tap, and says so if it fails.
fun act(run: suspend () -> Unit): Job = ui.launch {
    try {
        run()
    } catch (e: EngineError) {
        Toasts.show(e)
    }
}

suspend fun tell(method: String, vararg args: Pair<String, Any?>) {
    Engine.call(method, *args)
}
