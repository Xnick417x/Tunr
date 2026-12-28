package io.github.xnick417x.tunr

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.runtime.snapshotFlow
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Likes
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.PlayerService
import io.github.xnick417x.tunr.ui.Art
import io.github.xnick417x.tunr.ui.ui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// The wide home screen widget: the playing song over its blurred cover, with the main buttons.
open class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val wait = goAsync()
        // Android closes an app that takes long over this, so the cover may come after it.
        val drawn = ui.launch { draw(context.applicationContext) }
        ui.launch {
            withTimeoutOrNull(4_000) { drawn.join() }
            wait.finish()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val what = intent.action?.takeIf { it.startsWith(ACT) }?.removePrefix(ACT) ?: return super.onReceive(context, intent)
        val app = context.applicationContext
        val wait = goAsync()
        ui.launch {
            // Connected while it acts, so Android runs the player as a service.
            val link = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlayerService::class.java))).buildAsync()
            withTimeoutOrNull(3_000) { while (!link.isDone) delay(20) }
            when (what) {
                "play" -> Playback.toggle()
                "next" -> Playback.next()
                "back" -> Playback.previous()
                "like" -> Playback.like()
            }
            withTimeoutOrNull(5_000) { snapshotFlow { Playback.playing || !Playback.exo.playWhenReady }.first { it } }
            delay(300)
            MediaController.releaseFuture(link)
            wait.finish()
        }
    }

    companion object {
        private const val ACT = "io.github.xnick417x.tunr.widget."
        private var shown: Triple<String, Bitmap?, Bitmap>? = null

        private data class Now(val track: Track?, val playing: Boolean, val liked: Boolean)

        private fun now() = Playback.track.let { Now(it, Playback.playing || Playback.loading, it != null && Likes.liked(it)) }

        fun press(context: Context, what: String): Intent = Intent(context, PlayerWidget::class.java).setAction(ACT + what)

        fun follow(context: Context, scope: CoroutineScope) = scope.launch {
            snapshotFlow(::now).collectLatest {
                delay(120)
                draw(context)
            }
        }

        private suspend fun draw(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val wide = ComponentName(context, PlayerWidget::class.java).takeIf { manager.getAppWidgetIds(it).isNotEmpty() }
            val square = ComponentName(context, SquareWidget::class.java).takeIf { manager.getAppWidgetIds(it).isNotEmpty() }
            if (wide == null && square == null) return
            val n = now()
            // A cover that takes its time is added once it's there.
            val quick = n.track?.let { withTimeoutOrNull(1_500) { pictures(context, it) } }
            show(context, manager, wide, square, n, quick)
            if (n.track != null && quick?.first == null) pictures(context, n.track).let { if (it.first != null && now().track?.id == n.track.id) show(context, manager, wide, square, now(), it) }
        }

        private fun show(context: Context, manager: AppWidgetManager, wide: ComponentName?, square: ComponentName?, n: Now, art: Pair<Bitmap?, Bitmap>?) {
            fun made(layout: Int) = RemoteViews(context.packageName, layout).apply { fill(context, n, art) }
            if (square != null) manager.updateAppWidget(square, made(R.layout.widget_square))
            if (wide == null) return
            // The narrowest has no room for words next to the buttons.
            val narrow = made(R.layout.widget_small).apply { for (id in listOf(R.id.title, R.id.artist)) setViewVisibility(id, View.GONE) }
            manager.updateAppWidget(wide, RemoteViews(mapOf(SizeF(120f, 40f) to narrow, SizeF(230f, 40f) to made(R.layout.widget_small), SizeF(220f, 110f) to made(R.layout.widget_large))))
        }

        private suspend fun pictures(context: Context, t: Track): Pair<Bitmap?, Bitmap> {
            shown?.takeIf { it.first == t.id }?.let { return it.second to it.third }
            val from = Downloads.cover(t.id) ?: t.thumbs.at(480)
            val got = from?.let { SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(it).size(480).allowHardware(false).build()) }
            val cover = (got as? SuccessResult)?.image?.toBitmap() ?: return null to Art.idle.backdrop
            val behind = withContext(Dispatchers.Default) { Art.of(cover).backdrop }
            shown = Triple(t.id, cover, behind)
            return cover to behind
        }

        private fun RemoteViews.fill(context: Context, n: Now, art: Pair<Bitmap?, Bitmap>?) {
            val t = n.track
            setTextViewText(R.id.title, t?.title ?: context.getString(R.string.player_nothing_playing))
            setTextViewText(R.id.artist, t?.artist ?: context.getString(R.string.app_name))
            setImageViewBitmap(R.id.behind, art?.second ?: Art.idle.backdrop)
            if (art?.first != null) setImageViewBitmap(R.id.cover, art.first) else setImageViewResource(R.id.cover, R.drawable.ic_logo)
            if (art?.first != null) setImageViewBitmap(R.id.photo, art.first)
            setViewVisibility(R.id.photo, if (art?.first != null) View.VISIBLE else View.GONE)
            setImageViewResource(R.id.play, if (n.playing) R.drawable.ic_pause else R.drawable.ic_play)
            setContentDescription(R.id.play, context.getString(if (n.playing) R.string.ui_pause else R.string.ui_play))
            setImageViewResource(R.id.like, if (n.liked) R.drawable.ic_heart_full else R.drawable.ic_heart)
            setContentDescription(R.id.like, context.getString(if (n.liked) R.string.ui_unlike else R.string.ui_like_song))
            setContentDescription(R.id.next, context.getString(R.string.ui_next))
            setContentDescription(R.id.back, context.getString(R.string.ui_previous))
            setViewVisibility(R.id.buttons, if (t == null) View.GONE else View.VISIBLE)
            val open = Intent(context, MainActivity::class.java).putExtra(MainActivity.PLAYER, true)
            setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            for ((id, what) in listOf(R.id.play to "play", R.id.next to "next", R.id.back to "back", R.id.like to "like")) {
                setOnClickPendingIntent(id, PendingIntent.getBroadcast(context, 0, press(context, what), PendingIntent.FLAG_IMMUTABLE))
            }
        }
    }
}

// The small square one: the cover itself, with the buttons over its lower edge.
class SquareWidget : PlayerWidget()
