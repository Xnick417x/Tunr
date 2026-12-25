package io.github.xnick417x.tunr

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.xnick417x.tunr.play.PlayerService
import io.github.xnick417x.tunr.ui.ui
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Reads the music as a car would, for tests; only a debug build has it, and only adb may call it.
class CarCheck : BroadcastReceiver() {
    private suspend fun <T> ListenableFuture<T>.wait(): T {
        while (!isDone) delay(20)
        return get()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val hold = goAsync()
        ui.launch {
            val car = MediaBrowser.Builder(app, SessionToken(app, ComponentName(app, PlayerService::class.java))).buildAsync().wait()
            suspend fun list(id: String): List<MediaItem> {
                val r = car.getChildren(id, 0, 100, null).wait()
                Log.i("TunrCar", "$id: ${r.resultCode}, ${r.value?.size} items, ${r.value?.count { it.mediaMetadata.artworkUri != null }} covers, first: ${r.value?.firstOrNull()?.mediaMetadata?.title}")
                return r.value.orEmpty()
            }
            val root = car.getLibraryRoot(null).wait().value!!
            val top = list(root.mediaId)
            top.forEach { list(it.mediaId) }
            val home = list("home")
            home.firstOrNull { it.mediaMetadata.isBrowsable == true }?.let { list(it.mediaId) }
            home.firstNotNullOfOrNull { it.mediaMetadata.artworkUri }?.let { u -> Log.i("TunrCar", "cover: ${withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(u)!!.use { it.readBytes().size } }.getOrElse { it.toString() } }} bytes") }
            car.search("queen", null).wait()
            val found = car.getSearchResult("queen", 0, 20, null).wait().value.orEmpty()
            Log.i("TunrCar", "search: ${found.size} items")
            found.getOrNull(1)?.let {
                car.setMediaItem(it)
                car.prepare()
                car.play()
                delay(3_000)
                Log.i("TunrCar", "asked for ${it.mediaMetadata.title}; plays ${car.mediaMetadata.title}, ${car.currentMediaItemIndex + 1} of ${car.mediaItemCount}")
            }
            Log.i("TunrCar", "done")
            car.release()
            hold.finish()
        }
    }
}
