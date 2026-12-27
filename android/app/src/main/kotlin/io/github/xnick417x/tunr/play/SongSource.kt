package io.github.xnick417x.tunr.play

import android.os.Handler
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.common.C
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.engine.EngineError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

// The engine's reason a song can't be opened, passed through the player.
class Unplayable(val why: EngineError) : IOException(why.message, why)

// A queue entry that finds out where its sound is only when it's about to play.
class SongSource(private var item: MediaItem, private val scope: CoroutineScope) : CompositeMediaSource<Unit>() {
    private var child: MediaSource? = null
    private var failed: IOException? = null
    private var job: Job? = null

    override fun getMediaItem() = item

    override fun canUpdateMediaItem(mediaItem: MediaItem) = mediaItem.mediaId == item.mediaId && child == null

    override fun updateMediaItem(mediaItem: MediaItem) {
        item = mediaItem
    }

    override fun prepareSourceInternal(listener: TransferListener?) {
        super.prepareSourceInternal(listener)
        val handler: Handler = Util.createHandlerForCurrentLooper()
        failed = null
        job = scope.launch {
            val found = runCatching { Streams.open(item.mediaId, (item.localConfiguration?.tag as? Entry)?.track) }
            handler.post {
                if (job == null) return@post
                found.fold({ s ->
                    // Stored first: a source may be ready before "prepare" returns.
                    val made = make(s)
                    child = made
                    prepareChildSource(Unit, made)
                }) {
                    failed = if (it is EngineError) Unplayable(it) else IOException(it)
                }
            }
        }
    }

    private fun make(s: Stream): MediaSource {
        val data = Streams.source(item.mediaId, s)
        val hls = s.live || s.segments.isNotEmpty()
        val at = item.buildUpon().setUri(if (s.live) s.url else "tunr://${item.mediaId}/" + if (hls) "song.m3u8" else "").build()
        return if (hls) HlsMediaSource.Factory(data).setAllowChunklessPreparation(false).setLoadErrorHandlingPolicy(Patience).createMediaSource(at)
        else ProgressiveMediaSource.Factory(data).setLoadErrorHandlingPolicy(Patience).createMediaSource(at)
    }

    override fun onChildSourceInfoRefreshed(id: Unit, source: MediaSource, timeline: Timeline) = refreshSourceInfo(timeline)

    override fun maybeThrowSourceInfoRefreshError() {
        failed?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, start: Long): MediaPeriod = child!!.createPeriod(id, allocator, start)

    override fun releasePeriod(period: MediaPeriod) {
        child?.releasePeriod(period)
    }

    override fun releaseSourceInternal() {
        job?.cancel()
        job = null
        super.releaseSourceInternal()
        child = null
    }

    class Factory(private val scope: CoroutineScope) : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy) = this
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(item: MediaItem) = SongSource(item, scope)
    }
}

// Short drops are retried; a refused stream isn't, it needs a new address.
private object Patience : DefaultLoadErrorHandlingPolicy(6) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val refused = generateSequence<Throwable>(info.exception) { it.cause }.any { (it is Refused && it.status in 400..499) || it is Unreached }
        return if (refused) C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }

    override fun getFallbackSelectionFor(options: LoadErrorHandlingPolicy.FallbackOptions, info: LoadErrorHandlingPolicy.LoadErrorInfo) = null
}
