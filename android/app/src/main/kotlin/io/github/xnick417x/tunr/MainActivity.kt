package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.ui.LocalPlain
import io.github.xnick417x.tunr.ui.roomy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import android.Manifest
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.xnick417x.tunr.play.Imports
import io.github.xnick417x.tunr.link.Computers
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.PlayerService
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.ui.Tunr
import io.github.xnick417x.tunr.ui.Fonts
import io.github.xnick417x.tunr.ui.Look
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.ui.CrashSheet
import io.github.xnick417x.tunr.ui.Nav
import io.github.xnick417x.tunr.ui.RecognizeSheet
import io.github.xnick417x.tunr.ui.Sheets
import io.github.xnick417x.tunr.ui.Toasts
import io.github.xnick417x.tunr.ui.Themes
import io.github.xnick417x.tunr.ui.act
import io.github.xnick417x.tunr.ui.openLink
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        Fonts.init(assets)
        Themes.init(this)
        LyricsCheck.activity = WeakReference(this)
        if (savedInstanceState == null) {
            opened(intent)
            news()
        }
        setContent {
            LaunchedEffect(Now.track?.id) { Look.follow(application as App, Now.track) }
            // Asked for with the first song, when it's clear what it's for.
            LaunchedEffect(Now.playing) {
                val missing = android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (Now.playing && missing) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            CompositionLocalProvider(LocalPlain provides LocalDensity.current, LocalDensity provides roomy()) { Tunr() }
        }
    }

    // A crash the last time, or a newer version, is told about once.
    private fun news() = act {
        if (Crash.fresh()) return@act Toasts.show(getString(R.string.crashed), getString(R.string.report)) { Sheets.show { CrashSheet() } }
        val v = Updates.look() ?: return@act
        Toasts.show(getString(R.string.update_ready, v), getString(R.string.settings_download)) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.PAGE))) } }
    }

    // Connecting is what makes Android run the player as a service.
    override fun onStart() {
        super.onStart()
        Imports.shown = true
        Computers.front(true)
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayerService::class.java))).buildAsync()
    }

    override fun onStop() {
        Imports.shown = false
        Computers.front(false)
        controller?.let(MediaController::releaseFuture)
        controller = null
        Playback.save()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened(intent)
    }

    private fun opened(i: Intent) {
        if (BuildConfig.DEBUG && i.hasExtra("segments")) Streams.segmentsOnly = i.getBooleanExtra("segments", false)
        // For the tests: puts a theme on, and "?" only tells which one is.
        if (BuildConfig.APPLICATION_ID.endsWith(".debug")) i.getStringExtra("theme")?.let {
            if (it != "?") Prefs.theme = it.also(io.github.xnick417x.tunr.ui.ThemeSite::lend)
            android.util.Log.i("Tunr", "theme ${io.github.xnick417x.tunr.ui.Themes.now.id}")
        }
        if (BuildConfig.DEBUG && i.hasExtra("crash")) throw IllegalStateException("a crash asked for, from https://a.test/key=1")
        if (i.getBooleanExtra(PLAYER, false)) Nav.player = true
        when (i.action) {
            RECOGNIZE -> Sheets.show { RecognizeSheet() }
            Intent.ACTION_VIEW -> i.dataString?.let(::openLink)
            Intent.ACTION_SEND -> Regex("https?://[^\\s)]+").find(i.getStringExtra(Intent.EXTRA_TEXT).orEmpty())?.let { openLink(it.value) }
            "android.media.action.MEDIA_PLAY_FROM_SEARCH" -> {
                val words = i.getStringExtra(SearchManager.QUERY).orEmpty()
                if (words.isEmpty()) Now.toggle() else act { PlayerService.find(words).firstOrNull()?.let(Now::playSong) }
            }
        }
    }

    companion object {
        const val PLAYER = "player"
        const val RECOGNIZE = "io.github.xnick417x.tunr.RECOGNIZE"
    }
}
