package io.github.xnick417x.tunr

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.compose.runtime.snapshotFlow
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.ui.ui
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Lit while music plays. A tap pauses it, or goes on with the last queue.
class PlayTile : TileService() {
    private var watching: Job? = null

    override fun onStartListening() {
        watching?.cancel()
        watching = ui.launch { snapshotFlow { Playback.track to Playback.playing }.collect { (t, on) -> show(t?.title, on) } }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
    }

    override fun onDestroy() {
        watching?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        if (Playback.track == null) unlockAndRun { open(Intent(this, MainActivity::class.java), 3) } else sendBroadcast(PlayerWidget.press(this, "play"))
    }

    private fun show(title: String?, on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, if (on) R.drawable.ic_pause else R.drawable.ic_play)
        tile.label = getString(R.string.app_name)
        tile.subtitle = title ?: getString(R.string.player_nothing_playing)
        tile.updateTile()
    }
}

@Suppress("DEPRECATION")
@SuppressLint("StartActivityAndCollapseDeprecated")
fun TileService.open(to: Intent, code: Int) {
    to.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, code, to, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) else startActivityAndCollapse(to)
}
