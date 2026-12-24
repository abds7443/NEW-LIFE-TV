package com.newlife.tv.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * 4K 10-bit channels on small boxes: the decoder often runs a little late. ExoPlayer then throws
 * away everything up to the next key frame (several seconds on IPTV) -> frozen or black picture.
 * This video renderer never jumps to the key frame and keeps drawing late frames instead
 * (like Vimu / MyTV): the picture keeps moving and catches up by itself.
 */
@OptIn(UnstableApi::class)
class SmoothUhdRenderers(ctx: Context, private val smooth: Boolean = true, private val pcmOnly: Boolean = false) : DefaultRenderersFactory(ctx) {
    /**
     * pcmOnly: the sound is decoded by the box and sent as normal PCM, never "as is" (bitstream)
     * to the TV / soundbar. Used after ERROR_CODE_AUDIO_TRACK_INIT_FAILED (Dolby E-AC3 bitstream refused).
     */
    @Suppress("DEPRECATION")
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? {
        val base = if (!pcmOnly) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                   else pcmSink(context, enableAudioTrackPlaybackParams)
        return base?.let { AvSyncSink(it) }
    }

    @Suppress("DEPRECATION")
    private fun pcmSink(context: Context, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        return DefaultAudioSink.Builder(context)
            .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
            // 5.1 / 7.1 decoded sound -> stereo: many boxes refuse a 6-channel PCM output too
            .setAudioProcessors(arrayOf<AudioProcessor>(stereoDownmix()))
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
    }

    /** Mixes 1…8 channels to 2 (5.1 order: FL FR C LFE BL BR, 7.1 adds SL SR). */
    private fun stereoDownmix(): ChannelMixingAudioProcessor = ChannelMixingAudioProcessor().apply {
        putChannelMixingMatrix(ChannelMixingMatrix.create(1, 2))
        putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2))
        for (n in 3..8) {
            val c = FloatArray(n * 2)
            fun set(ch: Int, l: Float, r: Float) { if (ch < n) { c[ch * 2] = l; c[ch * 2 + 1] = r } }
            when (n) {
                6 -> { set(0, .41f, 0f); set(1, 0f, .41f); set(2, .29f, .29f); set(3, .1f, .1f); set(4, .29f, 0f); set(5, 0f, .29f) }
                8 -> { set(0, .35f, 0f); set(1, 0f, .35f); set(2, .25f, .25f); set(3, .08f, .08f)
                       set(4, .2f, 0f); set(5, 0f, .2f); set(6, .2f, 0f); set(7, 0f, .2f) }
                else -> for (i in 0 until n) set(i, if (i % 2 == 0) 1.6f / n else .4f / n, if (i % 2 == 1) 1.6f / n else .4f / n)
            }
            putChannelMixingMatrix(ChannelMixingMatrix(n, 2, c))
        }
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val before = out.size
        super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
        if (!smooth) return
        for (i in before until out.size) {
            if (out[i].javaClass == MediaCodecVideoRenderer::class.java) {
                out[i] = LateTolerantVideoRenderer(context, getCodecAdapterFactory(), mediaCodecSelector,
                    allowedVideoJoiningTimeMs, enableDecoderFallback, eventHandler, eventListener)
            }
        }
    }
}

/**
 * Sound / picture alignment chosen by the user (player menu → 🔊⏱). Positive = the sound comes later
 * (fixes "the voice is before the lips"), negative = the sound comes earlier. Kept for all channels.
 */
object AvSync {
    @Volatile var offsetUs = 0L
    fun load(ctx: Context) { offsetUs = ctx.getSharedPreferences("audio_out", Context.MODE_PRIVATE).getLong("av_offset_us", 0L) }
    fun save(ctx: Context, us: Long) {
        offsetUs = us.coerceIn(-2_000_000L, 2_000_000L)
        ctx.getSharedPreferences("audio_out", Context.MODE_PRIVATE).edit().putLong("av_offset_us", offsetUs).apply()
    }
}

/** The picture follows the sound clock: moving that clock moves the picture against the sound. */
@OptIn(UnstableApi::class)
private class AvSyncSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val p = super.getCurrentPositionUs(sourceEnded)
        if (p == AudioSink.CURRENT_POSITION_NOT_SET) return p
        return (p + AvSync.offsetUs).coerceAtLeast(0L)
    }
}

@OptIn(UnstableApi::class)
private class LateTolerantVideoRenderer(
    ctx: Context, factory: androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory,
    selector: MediaCodecSelector, joiningMs: Long, fallback: Boolean,
    handler: Handler, listener: VideoRendererEventListener,
) : MediaCodecVideoRenderer(ctx, factory, selector, joiningMs, fallback, handler, listener, 50) {
    /** never skip whole seconds of picture to reach the next key frame */
    override fun shouldDropBuffersToKeyframe(earlyUs: Long, elapsedRealtimeUs: Long, isLastBuffer: Boolean) = false
    // Late single frames are dropped normally (ExoPlayer default, 30 ms): drawing late frames
    // instead (fix-82) made the picture run behind the sound on some channels.
}
