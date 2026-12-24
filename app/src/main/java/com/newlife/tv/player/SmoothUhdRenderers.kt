package com.newlife.tv.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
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
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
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
