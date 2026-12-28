package io.github.xnick417x.tunr

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

// Opens Tunr listening for the song around the phone.
class RecognizeTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() = unlockAndRun { open(Intent(this, MainActivity::class.java).setAction(MainActivity.RECOGNIZE), 4) }
}
