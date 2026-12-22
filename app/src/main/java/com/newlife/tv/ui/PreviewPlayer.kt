package com.newlife.tv.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.newlife.tv.data.DeviceIdentity
import com.newlife.tv.data.L
import com.newlife.tv.data.PlayRequest
import com.newlife.tv.net.Http

/**
 * Small live preview in the right panel (first OK on a channel); OK again opens full screen.
 * Paused when the app goes to the background, released when the panel closes.
 */
@OptIn(UnstableApi::class)
@Composable
fun PreviewPlayer(req: PlayRequest, title: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var failed by remember(req.url) { mutableStateOf(false) }
    val player = remember(req.url) {
        val ua = req.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA }
        val http = OkHttpDataSource.Factory(Http.streamClient).setUserAgent(ua).setDefaultRequestProperties(req.headers)
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http)))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(2500, 10_000, 1000, 2000).build())
            .build().apply {
                val u = req.url.lowercase()
                val item = MediaItem.Builder().setUri(Uri.parse(req.url))
                if (u.substringBefore('?').endsWith(".m3u8") || u.contains("m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8)
                setMediaItem(item.build())
                volume = 1f
                playWhenReady = true
                prepare()
            }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        player.addListener(l)
        PreviewRegistry.add(player)
        onDispose { PreviewRegistry.remove(player); player.removeListener(l); player.release() }
    }
    // in the background the preview is STOPPED (not only paused): a paused player keeps the
    // hardware video decoder, and many boxes have only one 4K decoder -> the full-screen player
    // then gets sound but a black picture.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, player) {
        val obs = LifecycleEventObserver { _, ev ->
            when (ev) {
                Lifecycle.Event.ON_STOP -> player.stop()
                Lifecycle.Event.ON_START -> if (player.playbackState == Player.STATE_IDLE) { player.prepare(); player.play() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    isFocusable = false
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        if (failed) Text(
            L.t("المعاينة غير متاحة لهذه القناة — اضغط OK مرة أخرى للتشغيل بملء الشاشة", "Preview not available — press OK again for full screen"),
            color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(10.dp),
        )
        Text("▶ " + title + "   •   " + L.t("OK = ملء الشاشة", "OK = full screen"), color = Color.White, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 3.dp))
    }
}


/** Live previews on screen: stopped at once (decoder freed) before the full-screen player starts. */
object PreviewRegistry {
    private val players = java.util.Collections.synchronizedSet(LinkedHashSet<ExoPlayer>())
    fun add(p: ExoPlayer) { players += p }
    fun remove(p: ExoPlayer) { players -= p }
    /** Must run on the main thread. */
    fun stopAll() { synchronized(players) { players.toList() }.forEach { runCatching { it.stop() } } }
}
