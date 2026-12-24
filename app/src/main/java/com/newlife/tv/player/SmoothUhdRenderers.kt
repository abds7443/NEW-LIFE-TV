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
        if (!pcmOnly) return super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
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

@OptIn(UnstableApi::class)
private class LateTolerantVideoRenderer(
    ctx: Context, factory: androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory,
    selector: MediaCodecSelector, joiningMs: Long, fallback: Boolean,
    handler: Handler, listener: VideoRendererEventListener,
) : MediaCodecVideoRenderer(ctx, factory, selector, joiningMs, fallback, handler, listener, 50) {
    /** never skip whole seconds of picture to reach the next key frame */
    override fun shouldDropBuffersToKeyframe(earlyUs: Long, elapsedRealtimeUs: Long, isLastBuffer: Boolean) = false
    /** drop a frame only when it is really late (0.3 s instead of 0.03 s) */
    override fun shouldDropOutputBuffer(earlyUs: Long, elapsedRealtimeUs: Long, isLastBuffer: Boolean) =
        earlyUs < -300_000 && !isLastBuffer
    /** a late frame is still drawn if nothing was drawn for 50 ms */
    override fun shouldForceRenderOutputBuffer(earlyUs: Long, elapsedSinceLastRenderUs: Long) =
        earlyUs < -30_000 && elapsedSinceLastRenderUs > 50_000
}
