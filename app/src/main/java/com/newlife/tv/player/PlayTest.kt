package com.newlife.tv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.newlife.tv.net.Http
import kotlinx.coroutines.delay

/**
 * Plays a link silently (no picture) with the same ExoPlayer setup as the player screen and says
 * what happened: the tracks found (codec, size, supported or not), whether time moved, or the error.
 * Must be called on the main thread.
 */
@OptIn(UnstableApi::class)
object PlayTest {
    suspend fun exo(ctx: Context, url: String, ua: String, out: (Boolean, String) -> Unit) {
        val http = OkHttpDataSource.Factory(Http.streamClient).setUserAgent(ua)
        val msf = DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http))
        val renderers = DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(ctx, renderers).setMediaSourceFactory(msf).build()
        var error: PlaybackException? = null
        var tracks: Tracks? = null
        p.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = e }
            override fun onTracksChanged(t: Tracks) { tracks = t }
        })
        try {
            p.volume = 0f
            p.setMediaItem(MediaItem.fromUri(url))
            p.prepare()
            p.playWhenReady = true
            var waited = 0
            while (waited < 30_000 && error == null && !(p.playbackState == Player.STATE_READY && p.currentPosition > 1500)) {
                delay(500); waited += 500
            }
            tracks?.groups?.forEach { g ->
                for (i in 0 until g.length) {
                    val f = g.getTrackFormat(i)
                    val kind = when (g.type) { C.TRACK_TYPE_VIDEO -> "🎞 Video"; C.TRACK_TYPE_AUDIO -> "🔊 Audio"; C.TRACK_TYPE_TEXT -> "💬 Sub"; else -> "Track" }
                    val size = if (f.width > 0) " ${f.width}x${f.height}" else ""
                    val ok = g.isTrackSupported(i)
                    if (g.type == C.TRACK_TYPE_VIDEO || g.type == C.TRACK_TYPE_AUDIO) {
                        out(ok, "    $kind: ${f.sampleMimeType ?: "?"} ${f.codecs ?: ""}$size" +
                            (if (f.channelCount > 0) " ${f.channelCount}ch" else "") + if (ok) "  ✓" else "  ✖ NOT SUPPORTED")
                    }
                }
            }
            val e = error
            when {
                e != null -> {
                    out(false, "    ✖ ExoPlayer: ${e.errorCodeName}")
                    var c: Throwable? = e.cause
                    var n = 0
                    while (c != null && n < 3) { out(false, "      ${c.javaClass.simpleName}: ${(c.message ?: "").take(110)}"); c = c.cause; n++ }
                }
                p.playbackState == Player.STATE_READY && p.currentPosition > 1500 ->
                    out(true, "    ✅ ExoPlayer: PLAYING (${p.currentPosition / 1000}s)")
                else -> out(false, "    ✖ ExoPlayer: no start in 30s (state ${p.playbackState}, pos ${p.currentPosition / 1000}s, buffered ${p.bufferedPosition / 1000}s)")
            }
        } finally {
            runCatching { p.stop(); p.release() }
        }
    }
}
