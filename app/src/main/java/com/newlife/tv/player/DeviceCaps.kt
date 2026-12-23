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

    data class Dec(val name: String, val mime: String, val hw: Boolean, val maxW: Int, val maxH: Int,
                   val fps4k: Int, val tenBit: Boolean)

    private val VIDEO = listOf("video/avc" to "H.264", "video/hevc" to "H.265/HEVC", "video/x-vnd.on2.vp9" to "VP9",
        "video/av01" to "AV1", "video/dolby-vision" to "Dolby Vision", "video/mpeg2" to "MPEG-2")

    /** Video decoders of this device with their real limits (hardware first). */
    fun decoders(): List<Dec> = runCatching {
        val out = ArrayList<Dec>()
        for (info in MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos) {
            if (info.isEncoder) continue
            for (t in info.supportedTypes) {
                if (VIDEO.none { it.first.equals(t, true) }) continue
                val caps = runCatching { info.getCapabilitiesForType(t) }.getOrNull() ?: continue
                val v = caps.videoCapabilities ?: continue
                val n = info.name.lowercase()
                val hw = if (android.os.Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                         else !(n.startsWith("omx.google") || n.startsWith("c2.android"))
                val maxW = v.supportedWidths.upper
                val maxH = v.supportedHeights.upper
                val fps4k = if (v.isSizeSupported(3840, 2160)) runCatching { v.getSupportedFrameRatesFor(3840, 2160).upper.toInt() }.getOrDefault(0) else 0
                val ten = caps.profileLevels.any { pl ->
                    (t.equals("video/hevc", true) && pl.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10) ||
                    (t.equals("video/x-vnd.on2.vp9", true) && pl.profile == android.media.MediaCodecInfo.CodecProfileLevel.VP9Profile2)
                }
                out += Dec(info.name, t.lowercase(), hw, maxW, maxH, fps4k, ten)
            }
        }
        out.sortedWith(compareBy({ VIDEO.indexOfFirst { v -> v.first.equals(it.mime, true) } }, { !it.hw }))
    }.getOrDefault(emptyList())

    fun label(mime: String) = VIDEO.firstOrNull { it.first.equals(mime, true) }?.second ?: mime

    /** Text for the Doctor / stream info: what the device can really decode. */
    fun report(): String = buildString {
        val list = decoders()
        if (list.isEmpty()) { append("-"); return@buildString }
        for ((mime, name) in VIDEO) {
            val ds = list.filter { it.mime.equals(mime, true) }
            if (ds.isEmpty()) { append("✖ $name: ").append(if (mime == "video/dolby-vision") "غير مدعوم / not supported" else "-").append("\n"); continue }
            val best = ds.firstOrNull { it.hw } ?: ds.first()
            append(if (best.hw) "✅ " else "⚠ ").append(name).append(": ")
                .append(if (best.hw) "HW " else "SW ").append("${best.maxW}×${best.maxH}")
                .append(if (best.fps4k > 0) " • 4K≤${best.fps4k}fps" else " • 4K ✖")
                .append(if (mime == "video/hevc" || mime == "video/x-vnd.on2.vp9") (if (best.tenBit) " • 10bit ✓" else " • 10bit ? (not listed)") else "")
                .append("  (${best.name})\n")
        }
    }.trimEnd()

    /**
     * Why this stream may show no picture here: "" when it fits the device, otherwise a short
     * reason (picture too big, frame rate too high for 4K, 10-bit not supported, Dolby Vision).
     */
    fun whyNot(mime: String?, w: Int, h: Int, fps: Float, tenBit: Boolean): String {
        if (mime.isNullOrBlank() || w <= 0) return ""
        val m = if (mime.equals("video/dolby-vision", true)) "video/hevc" else mime
        val ds = decoders().filter { it.mime.equals(m, true) && it.hw }
        if (mime.equals("video/dolby-vision", true) && decoders().none { it.mime == "video/dolby-vision" })
            return "Dolby Vision ✖"
        if (ds.isEmpty()) return label(mime) + ": " + "no hardware decoder"
        // Only the picture size is trusted. Boxes like Allwinner H618 do NOT list 10-bit (Main10)
        // or 50/60 fps 4K in their capabilities but decode them fine (channel test: HEVC Main10 4K
        // HDR10 drawn on screen). Judging by those lists made the app refuse channels that MyTV plays.
        if (ds.none { it.maxW >= w && it.maxH >= h || it.maxW >= h && it.maxH >= w }) return "${w}×${h} > ${ds.maxOf { it.maxW }}×${ds.maxOf { it.maxH }}"
        return ""
    }

    /** Biggest picture the TV can show: from the settings, else the box's HDMI modes. */
    fun tvMaxHeight(ctx: android.content.Context): Int {
        val set = com.newlife.tv.data.ProfileStore.settings.value.tvMaxHeight
        if (set > 0) return set
        return runCatching {
            @Suppress("DEPRECATION")
            val d = (ctx.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
            d.supportedModes.maxOf { minOf(it.physicalWidth, it.physicalHeight) }
        }.getOrDefault(2160)
    }

    fun tvHdr(ctx: android.content.Context): Boolean = when (com.newlife.tv.data.ProfileStore.settings.value.tvHdr) {
        "yes" -> true
        "no" -> false
        else -> runCatching {
            @Suppress("DEPRECATION")
            val d = (ctx.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
            (d.hdrCapabilities?.supportedHdrTypes?.isNotEmpty()) == true
        }.getOrDefault(false)
    }

    /** Largest picture worth asking for: the smaller of the video chip limit and the TV. */
    fun bestHeight(ctx: android.content.Context): Int {
        val chip = decoders().filter { it.hw && (it.mime == "video/hevc" || it.mime == "video/avc") }.maxOfOrNull { minOf(it.maxW, it.maxH) } ?: 2160
        return minOf(chip, tvMaxHeight(ctx))
    }

    fun profileText(ctx: android.content.Context): String =
        "TV: ≤${tvMaxHeight(ctx)}p • HDR ${if (tvHdr(ctx)) "✓" else "✖"}  •  " +
            "Box: ≤${decoders().filter { it.hw }.maxOfOrNull { minOf(it.maxW, it.maxH) } ?: 0}p  →  " +
            "best: ${bestHeight(ctx)}p"
}
