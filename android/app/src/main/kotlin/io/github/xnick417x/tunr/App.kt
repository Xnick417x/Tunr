package io.github.xnick417x.tunr

import android.app.Application
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.request.crossfade
import io.github.xnick417x.tunr.data.Backups
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Safe
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.Host
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.link.Computers
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Sources
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.ui.Toasts
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath

class App : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        app = this
        Crash.init(this)
        val back = Backups(this).apply()
        Prefs.init(this)
        if (back) Toasts.show(getString(R.string.backup_back))
        Lyric.keepTiming()
        Local.init(this)
        Downloads.init(this)
        Streams.init(this)
        Sources.init()
        val host = object : Host {
            override fun turnstile() = LyricsCheck.token()
            override fun seal(secret: ByteArray) = Safe.seal(secret)
            override fun unseal(sealed: ByteArray) = Safe.unseal(sealed)
        }
        scope.launch {
            val here = Locale.getDefault()
            val tag = "${here.language}-${here.country}".takeIf { it in REGIONAL } ?: here.language
            runCatching { Engine.start(this@App, host, "hl" to tag, "gl" to here.country, "podcasts" to Prefs.podcasts, "personal_search" to Prefs.personalSearch) }
                .onSuccess { Prefs.signedIn = it }
                .onFailure { Log.e("Tunr", "the engine didn't start", it) }
            runCatching { Fixes.start() }
            launch { runCatching { Fixes.look() } }
            runCatching { Engine.call("warm") }
            // Google signs a session out unless its cookies are renewed.
            while (true) {
                if (Prefs.signedIn) runCatching { Engine.call("keep_session") }
                delay(20 * 60_000L)
            }
        }
        Playback.init(this)
        Computers.init(this)
        Now.init(this)
        PlayerWidget.follow(this, scope)
    }

    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers").toOkioPath()).maxSizeBytes(200L shl 20).build() }
        .crossfade(180)
        .build()

    companion object {
        private lateinit var app: App

        fun text(id: Int, vararg values: Any): String = if (values.isEmpty()) app.getString(id) else app.getString(id, *values)

        fun <T : Any> system(kind: Class<T>): T = app.getSystemService(kind)

        fun files(): android.content.ContentResolver = app.contentResolver

        fun files(name: String) = app.filesDir.resolve(name)

        fun context(): android.content.Context = app

        fun folder(name: String) = app.noBackupFilesDir.resolve(name)

        fun store(name: String): android.content.SharedPreferences = app.getSharedPreferences(name, MODE_PRIVATE)

        // Languages YouTube Music has by region; the rest go by their two letters.
        private val REGIONAL = setOf("zh-CN", "zh-TW", "zh-HK", "en-GB", "en-IN", "es-US", "fr-CA", "pt-PT")
    }
}
