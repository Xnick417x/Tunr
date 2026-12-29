package io.github.xnick417x.tunr

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Color
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.widget.LinearLayout
import io.github.xnick417x.tunr.comments.Comment
import io.github.xnick417x.tunr.comments.CommentParse
import io.github.xnick417x.tunr.data.Backups
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.Imports
import io.github.xnick417x.tunr.play.Listen
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.ui.Nav
import io.github.xnick417x.tunr.ui.Page
import io.github.xnick417x.tunr.ui.Recognizing
import io.github.xnick417x.tunr.ui.RestoreSheet
import io.github.xnick417x.tunr.ui.Sheets
import io.github.xnick417x.tunr.ui.ui
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val SONGS = "Title,Artist,Album,Duration (ms)\nDreams - 2004 Remaster,Fleetwood Mac,Rumours,257000\nRolling in the Deep (feat. Nobody),Adele,,228000\nAfrica,TOTO,Toto IV,295000\nQzxv Wplk Nrrgh,Zzyxq Vvbnm,,200000\n"

// For tests, which need the DUMP permission to open it: things a phone rarely shows by itself.
class Checks : Activity() {
    private var host: AppWidgetHost? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        when (intent.getStringExtra("what")) {
            "widget" -> widgets()
            "update" -> {
                Prefs.toldUpdate = ""
                Prefs.newest = intent.getStringExtra("version").orEmpty()
                Prefs.updatesAt = System.currentTimeMillis()
                finish()
            }
            "pin" -> {
                val kind = if (intent.getStringExtra("version") == "2") SquareWidget::class else PlayerWidget::class
                AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, kind.java), null, null)
            }
            "page" -> page()
            "cut" -> {
                Streams.cutFiles = intent.getStringExtra("version") == "1"
                finish()
            }
            "account" -> {
                Streams.accountOnly = intent.getStringExtra("version") == "1"
                finish()
            }
            // Takes the sound for this many seconds, as a call or another player does.
            "focus" -> {
                val manager = getSystemService(AudioManager::class.java)
                val ask = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener { }.build()
                Log.i("TunrCheck", "sound taken: ${manager.requestAudioFocus(ask) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED}")
                ui.launch {
                    delay((intent.getStringExtra("version")?.toLongOrNull() ?: 5) * 1_000)
                    manager.abandonAudioFocusRequest(ask)
                    Log.i("TunrCheck", "sound given back")
                }
                finish()
            }
            "listen" -> {
                Listen.slower = (intent.getStringExtra("version")?.toLongOrNull() ?: 0) * 1_000
                finish()
            }
            "slow" -> {
                Streams.slowPicture = intent.getStringExtra("version")?.toLongOrNull() ?: 0
                finish()
            }
            "broken" -> broken(intent.getStringExtra("version") == "all")
            // "undo" deletes the playlists this import made, and nothing else.
            "import" -> {
                val made = Imports.importer.state.value.lists.flatMap { it.made }
                if (intent.getStringExtra("version") == "undo") ui.launch { made.forEach { Engine.call("delete_playlist", "id" to it) }; Imports.importer.drop(); Log.i("TunrCheck", "deleted ${made.size}") }
                else Imports.importer.readFile({ "Tunr_import_test.csv" }) { SONGS.byteInputStream() }
                finish()
            }
            // "save" makes a backup and then changes a setting, "open" offers it as if it had been picked.
            "backup" -> {
                val file = cacheDir.resolve("check-backup.zip")
                when (intent.getStringExtra("version")) {
                    "save" -> {
                        file.outputStream().use(Backups(this)::save)
                        Prefs.skipSilence = !Prefs.skipSilence
                    }
                    "open" -> Backups(this).let { b -> val found = file.inputStream().use(b::open); Sheets.show { RestoreSheet(found, b) } }
                    else -> {
                        Prefs.skipSilence = !Prefs.skipSilence
                        file.delete()
                    }
                }
                Log.i("TunrCheck", "skipSilence ${Prefs.skipSilence}")
                finish()
            }
            // The playing song's own sound stands in for the microphone, or a shop's preview of the song that's named.
            "hear" -> {
                ui.launch {
                    val id = Playback.track?.id ?: return@launch
                    val file = cacheDir.resolve("check-hear")
                    val words = intent.getStringExtra("version").orEmpty().replace('.', '+')
                    if (words.isEmpty()) withContext(Dispatchers.IO) { file.writeBytes(Streams.file(id, Streams.known[id] ?: return@withContext, 45) ?: return@withContext) }
                    else runCatching {
                        withContext(Dispatchers.IO) {
                            val found = java.net.URL("https://itunes.apple.com/search?entity=song&limit=1&term=$words").readText()
                            val url = Regex("\"previewUrl\":\"([^\"]+)\"").find(found)?.groupValues?.get(1)
                            if (url != null) file.writeBytes(java.net.URL(url).readBytes())
                            Log.i("TunrCheck", "a preview of $words: ${file.length()} bytes")
                        }
                    }.onFailure { Log.i("TunrCheck", "no preview: $it") }
                    val sound = withContext(Dispatchers.Default) { runCatching { decoded(file.path, if (words.isEmpty()) 30 else 5, 14) }.getOrNull() }
                    file.delete()
                    Log.i("TunrCheck", "to be heard: $id ${sound?.size}")
                    if (sound != null) Recognizing.ears = { flow { for (i in sound.indices step 640) { emit(sound.copyOfRange(i, minOf(i + 640, sound.size))); delay(10) } } }
                    finish()
                }
            }
            // Likes a comment, reads it again, and takes the like back. With a writer's name it only takes theirs back.
            "comment" -> {
                val who = intent.getStringExtra("version").orEmpty()
                ui.launch {
                    val id = Playback.track?.id ?: return@launch
                    suspend fun read(until: (Comment) -> Boolean): List<Comment> {
                        val first = CommentParse.page(Engine.call("comments", "id" to id))
                        val all = first.comments.toMutableList()
                        for (start in listOf(first.next, first.top, first.newest)) {
                            var next = start
                            repeat(4) {
                                if (all.any(until)) return all
                                next = next?.let { CommentParse.page(Engine.call("comments", "continuation" to it)) }?.also { p -> all += p.comments }?.next
                            }
                        }
                        return all.distinctBy { it.id }
                    }
                    suspend fun act(action: String?): Boolean = !CommentParse.refused(Engine.call("comment_action", "what" to "like", "params" to action.orEmpty()))
                    val all = read { if (who == "go") !it.liked && it.like != null else it.author.contains(who, true) }
                    Log.i("TunrCheck", "comments ${all.size}, of $who: ${all.filter { it.author.contains(who, true) }.map { it.liked }}, liked by the account: ${all.filter { it.liked }.map { it.author }}")
                    if (who != "go") all.filter { it.author.contains(who, true) && it.liked }.forEach { Log.i("TunrCheck", "taken back: ${act(it.unlike)}") }
                    else all.firstOrNull { !it.liked && it.like != null }?.let { c ->
                        val sent = act(c.like)
                        delay(1500)
                        val kept = read { it.id == c.id }.find { it.id == c.id }?.liked
                        val back = act(c.unlike)
                        delay(1500)
                        Log.i("TunrCheck", "like sent $sent, kept $kept, taken back $back, still liked ${read { it.id == c.id }.find { it.id == c.id }?.liked}")
                    }
                    finish()
                }
            }
            else -> finish()
        }
    }

    // 16,000 samples a second in one channel, as a microphone gives them.
    private fun decoded(path: String, from: Int, seconds: Int): ShortArray {
        val x = MediaExtractor().apply { setDataSource(path) }
        val n = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        x.selectTrack(n)
        x.seekTo(from * 1_000_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val f = x.getTrackFormat(n)
        val codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!).apply { configure(f, null, null, 0); start() }
        val (rate, channels) = f.getInteger(MediaFormat.KEY_SAMPLE_RATE) to f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val all = ArrayList<Short>()
        val info = MediaCodec.BufferInfo()
        while (all.size < rate * channels * seconds) {
            codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val size = x.readSampleData(codec.getInputBuffer(i)!!, 0)
                codec.queueInputBuffer(i, 0, size.coerceAtLeast(0), x.sampleTime.coerceAtLeast(0), if (size < 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                x.advance()
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o < 0) continue
            val s = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
            while (s.hasRemaining()) all += s.get()
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        codec.release()
        x.release()
        val step = rate / 16_000.0
        return ShortArray((all.size / channels / step).toInt()) { i ->
            val (a, b) = (i * step).toInt() to ((i + 1) * step).toInt()
            (a * channels until minOf(b * channels, all.size)).map { all[it].toInt() }.average().toInt().toShort()
        }
    }

    // Tunr's widget in both layouts, as a home screen would show it.
    private fun widgets() {
        val manager = AppWidgetManager.getInstance(this)
        val host = AppWidgetHost(this, 7).also { host = it }
        val dp = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(70, 90, 120))
            setPadding((16 * dp).toInt(), (80 * dp).toInt(), 0, 0)
        }
        for ((w, h, kind) in listOf(Triple(330, 150, PlayerWidget::class), Triple(330, 64, PlayerWidget::class), Triple(180, 64, PlayerWidget::class), Triple(160, 170, SquareWidget::class))) {
            val id = host.allocateAppWidgetId()
            if (!manager.bindAppWidgetIdIfAllowed(id, ComponentName(this, kind.java))) Log.w("TunrCheck", "not allowed to show widgets")
            val view = host.createView(applicationContext, id, manager.getAppWidgetInfo(id) ?: continue)
            view.setPadding(0, 0, 0, 0)
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(w.toFloat(), h.toFloat())))
            box.addView(view, LinearLayout.LayoutParams((w * dp).toInt(), (h * dp).toInt()).apply { bottomMargin = (24 * dp).toInt() })
        }
        setContentView(box)
        host.startListening()
    }

    // As if YouTube stopped answering the usual way, or every way until a fix comes.
    private fun broken(all: Boolean) {
        val names = if (all) listOf("VISIONOS", "IOS_PRODUCER") else listOf("VISIONOS")
        val clients = names.map { n ->
            JsonObject(listOf("id", "version", "ua", "make", "model", "os", "os_version").associateWith { JsonPrimitive("0") } + ("name" to JsonPrimitive(n)))
        }
        Prefs.fixes = ""
        Prefs.fixesAt = if (all) 0 else System.currentTimeMillis()
        ui.launch { Engine.call("settings", "clients" to JsonArray(clients)) }
        finish()
    }

    // The sign-in page, whose browser is then made to crash.
    private fun page() {
        Nav.player = false
        Nav.open(Page.SignIn)
        ui.launch {
            repeat(50) {
                delay(100)
                WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::web)?.let { return@launch it.loadUrl("chrome://crash") }
            }
            Log.w("TunrCheck", "no page came")
        }
        finish()
    }

    private fun web(v: View): WebView? = v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { web(g.getChildAt(it)) } }

    private var asked = false

    // The launcher's question about a widget is over.
    override fun onResume() {
        super.onResume()
        if (asked) finish()
        asked = intent.getStringExtra("what") == "pin"
    }

    override fun onDestroy() {
        host?.deleteHost()
        super.onDestroy()
    }
}
