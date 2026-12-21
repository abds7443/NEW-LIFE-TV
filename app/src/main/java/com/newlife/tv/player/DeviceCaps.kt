package com.newlife.tv.player

import android.media.MediaCodecList

/** What picture sizes the device's video decoders can really show. */
object DeviceCaps {
    private val cache = HashMap<String, Boolean>()

    /** true when a decoder of this device handles [mime] at [w]x[h] (unknown -> true). */
    fun canDecode(mime: String?, w: Int, h: Int): Boolean {
        if (mime.isNullOrBlank() || w <= 0 || h <= 0) return true
        val key = "$mime|$w|$h"
        synchronized(cache) { cache[key] }?.let { return it }
        val ok = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder }.any { info ->
                info.supportedTypes.any { it.equals(mime, true) } && runCatching {
                    val v = info.getCapabilitiesForType(mime).videoCapabilities
                    v == null || v.isSizeSupported(w, h) || v.isSizeSupported(h, w)
                }.getOrDefault(false)
            }
        }.getOrDefault(true)
        synchronized(cache) { cache[key] = ok }
        return ok
    }

    /** Largest picture height the device decodes for HEVC / H.264 (for messages). */
    fun maxHeight(mime: String): Int = listOf(4320, 2160, 1440, 1080, 720).firstOrNull { h ->
        canDecode(mime, h * 16 / 9, h)
    } ?: 720
}
