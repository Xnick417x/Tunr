package io.github.xnick417x.aeri

import android.Manifest
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import io.github.xnick417x.aeri.play.Playback
import io.github.xnick417x.aeri.play.PlayerService
import io.github.xnick417x.aeri.play.Streams
import io.github.xnick417x.aeri.ui.Aeri
import io.github.xnick417x.aeri.ui.Fonts
import io.github.xnick417x.aeri.ui.Look
import io.github.xnick417x.aeri.ui.Nav
import io.github.xnick417x.aeri.ui.act
import io.github.xnick417x.aeri.ui.openLink
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        Fonts.init(assets)
        LyricsCheck.activity = WeakReference(this)
        if (savedInstanceState == null) opened(intent)
        setContent {
            LaunchedEffect(Playback.track?.id) { Look.follow(application as App, Playback.track) }
            // Asked for with the first song, when it's clear what it's for.
            LaunchedEffect(Playback.playing) {
                val missing = android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (Playback.playing && missing) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Aeri()
        }
    }

    // Connecting is what makes Android run the player as a service.
    override fun onStart() {
        super.onStart()
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayerService::class.java))).buildAsync()
    }

    override fun onStop() {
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
        if (i.getBooleanExtra(PLAYER, false)) Nav.player = true
        when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.let(::openLink)
            Intent.ACTION_SEND -> Regex("https?://\\S+").find(i.getStringExtra(Intent.EXTRA_TEXT).orEmpty())?.let { openLink(it.value) }
            "android.media.action.MEDIA_PLAY_FROM_SEARCH" -> {
                val words = i.getStringExtra(SearchManager.QUERY).orEmpty()
                if (words.isEmpty()) Playback.toggle() else act { PlayerService.find(words).firstOrNull()?.let(Playback::playSong) }
            }
        }
    }

    companion object {
        const val PLAYER = "player"
    }
}
