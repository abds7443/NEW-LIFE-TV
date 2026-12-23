package com.newlife.tv.player

import android.content.Context
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.newlife.tv.data.L
import com.newlife.tv.data.PlayRequest
import com.newlife.tv.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * "Channel test" of the Doctor: looks inside a channel that shows a black picture here and
 * explains why. 1) what the server really sends (stream / codec types inside the MPEG-TS),
 * 2) a real playback on a small visible picture with the app's player: decoder used, frames
 * drawn, frames dropped, errors, 3) a verdict in plain words.
 */
object ChannelTest {
    data class Line(val ok: Boolean?, val text: String)   // ok: true green, false red, null neutral

    /** Kinds of streams in an MPEG-TS program (stream_type of the PMT). */
    private fun streamName(t: Int, desc: Set<Int>): String = when (t) {
        0x01 -> "MPEG-1 video"; 0x02 -> "MPEG-2 video"; 0x10 -> "MPEG-4 Part 2 video"
        0x1B -> "H.264 / AVC"; 0x24 -> "H.265 / HEVC"; 0x33 -> "H.266 / VVC"
        0x42 -> "AVS (Chinese)"; 0xD2 -> "AVS2"; 0xD4 -> "AVS3"; 0xEA -> "VC-1"
        0x03, 0x04 -> "MPEG audio (MP2/MP3)"; 0x0F -> "AAC"; 0x11 -> "AAC-LATM"
        0x81 -> "AC-3 (Dolby)"; 0x87 -> "E-AC-3 (Dolby+)"; 0x82, 0x85, 0x8A -> "DTS"
        0x06 -> when {
            0x6A in desc -> "AC-3 (Dolby)"; 0x7A in desc -> "E-AC-3 (Dolby+)"; 0x7B in desc -> "DTS"
            0x7F in desc -> "AC-4 / extension"; 0x59 in desc -> "DVB subtitles"; 0x56 in desc -> "Teletext"
            else -> "private data"
        }
        0x15 -> "ID3 metadata"; 0x86 -> "SCTE-35 ads"
        else -> "type 0x%02X".format(t)
    }

    private fun isVideo(t: Int) = t in listOf(0x01, 0x02, 0x10, 0x1B, 0x24, 0x33, 0x42, 0xD2, 0xD4, 0xEA)

    /** What the device's video chip says about a TS video stream type. */
    private fun chipSupports(t: Int): Boolean? = when (t) {
        0x1B -> DeviceCaps.decoders().any { it.hw && it.mime == "video/avc" }
        0x24 -> DeviceCaps.decoders().any { it.hw && it.mime == "video/hevc" }
        0x02, 0x01 -> DeviceCaps.decoders().any { it.mime == "video/mpeg2" }
        0x33, 0x42, 0xD2, 0xD4, 0xEA -> false
        else -> null
    }

    /** Reads the first MBs of the stream: answer, container, programs, streams, scrambling. */
    suspend fun analyze(r: PlayRequest, out: (Line) -> Unit) = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val req = Request.Builder().url(r.url).header("User-Agent", r.userAgent.ifBlank { "Dalvik/2.1.0" })
        r.headers.forEach { (k, v) -> req.header(k, v) }
        val client = Http.streamClient.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
        runCatching {
            client.newCall(req.build()).execute().use { resp ->
                val host = resp.request.url.host
                out(Line(resp.isSuccessful, "HTTP ${resp.code} • ${resp.header("Content-Type").orEmpty()} • →$host"))
                if (!resp.isSuccessful) return@use
                val inp = resp.body?.byteStream() ?: return@use
                val buf = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(64 * 1024)
                val until = System.currentTimeMillis() + 6000
                while (buf.size() < 3_000_000 && System.currentTimeMillis() < until) {
                    val n = inp.read(tmp); if (n < 0) break
                    buf.write(tmp, 0, n)
                }
                val data = buf.toByteArray()
                val secs = (System.currentTimeMillis() - t0) / 1000.0
                out(Line(null, L.t("وصل ", "Received ") + "${data.size / 1024} KB " + L.t("خلال ", "in ") + "%.1f s".format(secs) +
                    "  (~${(data.size * 8 / 1_000_000.0 / maxOf(secs, 0.5)).toInt()} Mbps)"))
                when {
                    data.size > 4 && data[0] == '#'.code.toByte() -> {
                        out(Line(null, L.t("الحاوية: HLS (قائمة m3u8)", "Container: HLS (m3u8 playlist)")))
                        out(Line(null, String(data, 0, minOf(data.size, 600)).lines().filter { it.startsWith("#EXT-X-STREAM-INF") || it.startsWith("#EXT-X-KEY") }
                            .take(6).joinToString("\n").ifBlank { L.t("(قائمة بدون جودات متعددة)", "(no multi-quality list)") }))
                    }
                    else -> parseTs(data, out)
                }
            }
        }.onFailure { out(Line(false, "✖ " + (it.javaClass.simpleName + ": " + (it.message ?: "")).take(140))) }
    }

    private fun parseTs(d: ByteArray, out: (Line) -> Unit) {
        // find sync
        var start = -1
        for (i in 0 until minOf(d.size - 188 * 3, 4000)) {
            if (d[i] == 0x47.toByte() && d[i + 188] == 0x47.toByte() && d[i + 376] == 0x47.toByte()) { start = i; break }
        }
        if (start < 0) {
            val head = d.take(8).joinToString(" ") { "%02X".format(it) }
            out(Line(false, L.t("ليس MPEG-TS (أول البيانات: ", "Not MPEG-TS (first bytes: ") + head + ")"))
            return
        }
        out(Line(null, L.t("الحاوية: MPEG-TS", "Container: MPEG-TS")))
        var pmtPid = -1
        var scrambled = 0
        var packets = 0
        val streams = LinkedHashMap<Int, Pair<Int, Set<Int>>>()   // pid -> (type, descriptor tags)
        var i = start
        while (i + 188 <= d.size) {
            if (d[i] != 0x47.toByte()) { i++; continue }
            packets++
            val pusi = (d[i + 1].toInt() and 0x40) != 0
            val pid = ((d[i + 1].toInt() and 0x1F) shl 8) or (d[i + 2].toInt() and 0xFF)
            val sc = (d[i + 3].toInt() shr 6) and 3
            if (sc != 0 && pid != 0) scrambled++
            val afc = (d[i + 3].toInt() shr 4) and 3
            var p = i + 4
            if (afc == 2 || afc == 3) p += 1 + (d[p].toInt() and 0xFF)
            if (pusi && (afc == 1 || afc == 3) && p < i + 188) {
                p += 1 + (d[p].toInt() and 0xFF)   // pointer field
                if (pid == 0 && pmtPid < 0 && p + 12 < i + 188) {
                    // PAT: first program
                    val secLen = ((d[p + 1].toInt() and 0x0F) shl 8) or (d[p + 2].toInt() and 0xFF)
                    var q = p + 8
                    while (q + 4 <= p + 3 + secLen - 4 && q + 4 <= i + 188) {
                        val prog = ((d[q].toInt() and 0xFF) shl 8) or (d[q + 1].toInt() and 0xFF)
                        val ppid = ((d[q + 2].toInt() and 0x1F) shl 8) or (d[q + 3].toInt() and 0xFF)
                        if (prog != 0) { pmtPid = ppid; break }
                        q += 4
                    }
                } else if (pid == pmtPid && streams.isEmpty() && p + 12 < i + 188 && d[p].toInt() == 0x02) {
                    val secLen = ((d[p + 1].toInt() and 0x0F) shl 8) or (d[p + 2].toInt() and 0xFF)
                    val end = minOf(p + 3 + secLen - 4, i + 188)
                    val infoLen = ((d[p + 10].toInt() and 0x0F) shl 8) or (d[p + 11].toInt() and 0xFF)
                    var q = p + 12 + infoLen
                    while (q + 5 <= end) {
                        val type = d[q].toInt() and 0xFF
                        val epid = ((d[q + 1].toInt() and 0x1F) shl 8) or (d[q + 2].toInt() and 0xFF)
                        val esLen = ((d[q + 3].toInt() and 0x0F) shl 8) or (d[q + 4].toInt() and 0xFF)
                        val tags = HashSet<Int>()
                        var k = q + 5
                        while (k + 2 <= minOf(q + 5 + esLen, end)) { tags += d[k].toInt() and 0xFF; k += 2 + (d[k + 1].toInt() and 0xFF) }
                        streams[epid] = type to tags
                        q += 5 + esLen
                    }
                }
            }
            i += 188
        }
        if (streams.isEmpty()) out(Line(false, L.t("لم أجد جدول البرامج (PMT) في أول البيانات", "No program table (PMT) found in the first data")))
        streams.forEach { (pid, v) ->
            val (type, tags) = v
            val name = streamName(type, tags)
            if (isVideo(type)) {
                val chip = chipSupports(type)
                out(Line(chip, "🎞 " + L.t("صورة: ", "Video: ") + name + "  (PID $pid)  " +
                    when (chip) { true -> L.t("✓ معالج الجهاز يدعمه", "✓ the box chip supports it"); false -> L.t("✖ معالج الجهاز لا يدعمه", "✖ the box chip does NOT support it"); null -> "" }))
            } else {
                out(Line(null, (if (name.contains("subtitle", true) || name.contains("Teletext")) "💬 " else "🔊 ") + name + "  (PID $pid)"))
            }
        }
        if (scrambled > 0) out(Line(false, L.t("⚠ البث مشفّر جزئياً ($scrambled من $packets حزمة)", "⚠ Stream is scrambled ($scrambled of $packets packets)")))
    }

    /**
     * Real playback on [surface] (a small picture on the Doctor screen) for up to 20 s.
     * Must run on the main thread.
     */
    @OptIn(UnstableApi::class)
    suspend fun play(ctx: Context, r: PlayRequest, surface: SurfaceView?, tunneled: Boolean, out: (Line) -> Unit): Boolean {
        val http = OkHttpDataSource.Factory(Http.streamClient).setUserAgent(r.userAgent.ifBlank { "Dalvik/2.1.0" })
            .setDefaultRequestProperties(r.headers)
        val renderers = DefaultRenderersFactory(ctx).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(ctx).apply {
            setParameters(buildUponParameters().setTunnelingEnabled(tunneled))
        }
        val p = ExoPlayer.Builder(ctx, renderers).setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http))).build()
        var error: PlaybackException? = null
        var tracks: Tracks? = null
        var firstFrame = false
        var size: VideoSize? = null
        var decoder = ""
        var decoderInitFail = ""
        p.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = e }
            override fun onTracksChanged(t: Tracks) { tracks = t }
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onVideoSizeChanged(v: VideoSize) { size = v }
        })
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, name: String, a: Long, b: Long) { decoder = name }
            override fun onVideoCodecError(t: AnalyticsListener.EventTime, e: Exception) { decoderInitFail = (e.message ?: e.javaClass.simpleName).take(120) }
        })
        try {
            surface?.let { p.setVideoSurfaceView(it) }
            p.volume = 0f
            p.setMediaItem(MediaItem.fromUri(r.url))
            p.prepare(); p.playWhenReady = true
            var waited = 0
            while (waited < 20_000 && error == null && !(firstFrame && p.currentPosition > 3000)) { delay(500); waited += 500 }
            tracks?.groups?.forEach { g ->
                if (g.type != C.TRACK_TYPE_VIDEO && g.type != C.TRACK_TYPE_AUDIO) return@forEach
                for (i in 0 until g.length) {
                    val f = g.getTrackFormat(i)
                    val sup = when (g.getTrackSupport(i)) {
                        C.FORMAT_HANDLED -> "✓"
                        C.FORMAT_EXCEEDS_CAPABILITIES -> L.t("⚠ غير مُعلن في قدرات الجهاز (يُجرَّب)", "⚠ not listed by the device (tried anyway)")
                        C.FORMAT_UNSUPPORTED_SUBTYPE -> L.t("✖ نوع فرعي غير مدعوم", "✖ unsupported sub-type")
                        C.FORMAT_UNSUPPORTED_TYPE -> L.t("✖ نوع غير مدعوم", "✖ unsupported type")
                        else -> "?"
                    }
                    val color = f.colorInfo?.let { c -> " ${when (c.colorTransfer) { 6 -> "HDR10"; 7 -> "HLG"; else -> "SDR" }}" + (if (c.lumaBitdepth > 8) " ${c.lumaBitdepth}bit" else "") }.orEmpty()
                    val txt = if (g.type == C.TRACK_TYPE_VIDEO)
                        "🎞 ${f.sampleMimeType} ${f.codecs ?: ""} ${f.width}x${f.height}${if (f.frameRate > 0) " ${f.frameRate.toInt()}fps" else ""}$color  $sup"
                    else "🔊 ${f.sampleMimeType} ${f.codecs ?: ""} ${if (f.channelCount > 0) "${f.channelCount}ch" else ""}  $sup"
                    out(Line(if (g.getTrackSupport(i) == C.FORMAT_EXCEEDS_CAPABILITIES) null else g.isTrackSupported(i), "    $txt"))
                }
            }
            if (decoder.isNotBlank()) out(Line(null, L.t("    فاك الترميز: ", "    Decoder: ") + decoder))
            if (decoderInitFail.isNotBlank()) out(Line(false, L.t("    ✖ خطأ فاك الترميز: ", "    ✖ Decoder error: ") + decoderInitFail))
            val c = p.videoDecoderCounters
            if (c != null) {
                c.ensureUpdated()
                out(Line(if (c.renderedOutputBufferCount > 0) true else null,
                    L.t("    إطارات مرسومة: ", "    Frames drawn: ") + c.renderedOutputBufferCount +
                        L.t("  • مُسقطة: ", "  • dropped: ") + c.droppedBufferCount + L.t("  • متخطاة: ", "  • skipped: ") + c.skippedOutputBufferCount))
            }
            size?.let { out(Line(null, L.t("    حجم الصورة: ", "    Picture size: ") + "${it.width}x${it.height}")) }
            val e = error
            return when {
                e != null -> {
                    out(Line(false, "    ✖ ${e.errorCodeName}"))
                    var cause: Throwable? = e.cause; var n = 0
                    while (cause != null && n < 3) { out(Line(false, "      ${cause.javaClass.simpleName}: ${(cause.message ?: "").take(120)}")); cause = cause.cause; n++ }
                    false
                }
                firstFrame -> { out(Line(true, L.t("    ✅ ظهرت الصورة", "    ✅ Picture shown"))); true }
                else -> {
                    out(Line(false, L.t("    ✖ لم تُرسم أي صورة خلال 20 ثانية (الحالة ", "    ✖ No picture drawn in 20 s (state ") + p.playbackState + ")"))
                    false
                }
            }
        } finally {
            runCatching { p.stop(); p.release() }
        }
    }
}
