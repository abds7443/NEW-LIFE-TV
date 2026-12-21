package com.newlife.tv.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.newlife.tv.data.DeviceIdentity
import com.newlife.tv.data.L
import com.newlife.tv.data.PlayRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Internet / server / stream speed measurements. */
object SpeedTest {
    private val client by lazy {
        Http.client.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    val INTERNET_PING_URLS = listOf("https://www.google.com/generate_204", "https://1.1.1.1/", "https://www.cloudflare.com/")
    val INTERNET_DOWNLOAD_URLS = listOf(
        "https://speed.cloudflare.com/__down?bytes=200000000",
        "https://proof.ovh.net/files/100Mb.dat",
        "http://speedtest.tele2.net/100MB.zip",
    )

    fun mbps(bytes: Long, ms: Long): Double = bytes * 8.0 / ms.coerceAtLeast(1) / 1000.0

    /** Best (lowest) response time in ms, or null if unreachable. */
    suspend fun latency(url: String, headers: Map<String, String> = emptyMap(), tries: Int = 3): Long? = withContext(Dispatchers.IO) {
        val times = ArrayList<Long>()
        repeat(tries) {
            runCatching {
                val t0 = System.nanoTime()
                client.newCall(Http.request(url, headers + ("Range" to "bytes=0-0"))).execute().use { it.body?.close() }
                times += (System.nanoTime() - t0) / 1_000_000
            }
        }
        times.minOrNull()
    }

    /** Downloads from [url] for up to [maxMs] and returns the speed in Mbps. */
    suspend fun download(url: String, headers: Map<String, String>, maxMs: Long, onProgress: (Double) -> Unit): Double =
        withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            var bytes = 0L
            var last = t0
            val buf = ByteArray(64 * 1024)
            client.newCall(Http.request(url, headers)).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val input = r.body?.byteStream() ?: throw IOException("empty")
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    bytes += n
                    val now = System.currentTimeMillis()
                    if (now - last > 300) { onProgress(mbps(bytes, now - t0)); last = now }
                    if (now - t0 > maxMs) break
                }
            }
            if (bytes == 0L) throw IOException("No data")
            mbps(bytes, System.currentTimeMillis() - t0)
        }

    suspend fun internetDownload(maxMs: Long, onProgress: (Double) -> Unit): Double {
        var last: Exception? = null
        for (u in INTERNET_DOWNLOAD_URLS) {
            try { return download(u, mapOf("User-Agent" to DeviceIdentity.DEFAULT_PLAYER_UA), maxMs, onProgress) }
            catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; last = e }
        }
        throw last ?: IOException("unreachable")
    }

    suspend fun internetLatency(): Long? {
        for (u in INTERNET_PING_URLS) latency(u)?.let { return it }
        return null
    }

    /**
     * Measures how fast the server delivers a real channel stream. For HLS the playlist is followed
     * down to its media segments, which are then downloaded back-to-back.
     */
    suspend fun streamSpeed(req: PlayRequest, maxMs: Long, onProgress: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        val headers = req.headers + ("User-Agent" to req.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA })
        if (!req.url.contains("m3u8", true)) return@withContext download(req.url, headers, maxMs, onProgress)
        var url = req.url
        var text = Http.getString(url, headers, client)
        if (text.contains("#EXT-X-STREAM-INF")) {
            val lines = text.lines()
            val variant = lines.lastOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim() ?: throw IOException("empty playlist")
            url = Http.resolve(url, variant)
            text = Http.getString(url, headers, client)
        }
        val segments = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { Http.resolve(url, it.trim()) }
        if (segments.isEmpty()) throw IOException("no segments")
        val t0 = System.currentTimeMillis()
        var bytes = 0L
        for (s in segments) {
            coroutineContext.ensureActive()
            bytes += Http.getBytes(s, headers, client).size
            val el = System.currentTimeMillis() - t0
            onProgress(mbps(bytes, el))
            if (el > maxMs) break
        }
        mbps(bytes, System.currentTimeMillis() - t0)
    }

    fun networkType(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 23) return ""
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return L.t("غير متصل", "Offline")
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> L.t("كابل إيثرنت", "Ethernet")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> L.t("بيانات الجوال", "Mobile data")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> L.t("شبكة أخرى", "Other")
        }
    }
}

/** Quick check of a stream link: HTTP status, response time and detected format. */
object StreamProbe {
    private val client by lazy {
        Http.client.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    }

    suspend fun probe(r: PlayRequest): String = withContext(Dispatchers.IO) {
        if (!r.url.startsWith("http")) return@withContext L.t("رابط غير HTTP: ", "Non-HTTP link: ") + r.url.substringBefore(':')
        val headers = r.headers + ("User-Agent" to r.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA })
        val t0 = System.currentTimeMillis()
        try {
            client.newCall(Http.request(r.url, headers)).execute().use { resp ->
                val ms = System.currentTimeMillis() - t0
                val buf = ByteArray(4096)
                var n = 0
                resp.body?.byteStream()?.let { input ->
                    while (n < buf.size) { val k = input.read(buf, n, buf.size - n); if (k < 0) break; n += k }
                }
                val head = String(buf, 0, n.coerceAtMost(200), Charsets.ISO_8859_1)
                val format = when {
                    n == 0 -> L.t("لا توجد بيانات", "no data")
                    head.startsWith("#EXTM3U") -> "HLS (m3u8)"
                    buf[0] == 0x47.toByte() -> "MPEG-TS"
                    head.contains("ftyp") -> "MP4"
                    head.startsWith("FLV") -> "FLV"
                    head.contains("<MPD", true) -> "DASH"
                    head.contains("<html", true) -> "HTML (" + L.t("ليس فيديو", "not a video") + ")"
                    else -> resp.header("Content-Type") ?: "?"
                }
                val hint = when (resp.code) {
                    in 200..299 -> L.t("الرابط يعمل ويرسل بيانات.", "The link works and sends data.")
                    460, 461, 462, 401, 403, 405, 406 -> L.t("الخادم رفض الطلب: غالباً الـUser-Agent غير مقبول (جرّب خيارات أخرى ← User-Agent) أو الاشتراك منتهٍ أو تجاوز عدد الاتصالات.",
                        "Server refused: usually the User-Agent is not accepted (try More options → User-Agent), or the subscription expired / connection limit reached.")
                    404 -> L.t("القناة غير موجودة على الخادم حالياً.", "Channel not found on the server.")
                    458, 509, 429 -> L.t("تم تجاوز عدد الاتصالات المسموح به في الاشتراك.", "Connection limit of the subscription reached.")
                    in 500..599 -> L.t("مشكلة في الخادم نفسه، حاول لاحقاً.", "Server-side problem, try later.")
                    else -> ""
                }
                val redirected = if (resp.request.url.toString() != r.url) "\n→ " + resp.request.url.host else ""
                "HTTP ${resp.code} • $ms ms • $format$redirected\n$hint"
            }
        } catch (e: Exception) {
            L.t("فشل الاتصال بخادم البث: ", "Could not reach the stream server: ") + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** Tries well-known player User-Agents and returns the first one the server accepts. */
    suspend fun findWorkingUa(r: PlayRequest, gapMs: Long = 0L): String? = withContext(Dispatchers.IO) {
        if (!r.url.startsWith("http")) return@withContext null
        var first = true
        for (ua in DeviceIdentity.playerUaCandidates()) {
            if (ua == r.userAgent) continue
            if (!first && gapMs > 0) kotlinx.coroutines.delay(gapMs)
            first = false
            val ok = runCatching {
                client.newCall(Http.request(r.url, r.headers + ("User-Agent" to ua))).execute().use { resp ->
                    resp.isSuccessful && (resp.body?.byteStream()?.read() ?: -1) >= 0
                }
            }.getOrDefault(false)
            if (ok) return@withContext ua
        }
        null
    }

    /** Fast "does this stream answer with video data?" check used by the channel scanner. */
    suspend fun isAlive(r: PlayRequest): Boolean = withContext(Dispatchers.IO) {
        if (!r.url.startsWith("http")) return@withContext true
        val headers = r.headers + ("User-Agent" to r.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA })
        runCatching {
            quick.newCall(Http.request(r.url, headers)).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val ct = (resp.header("Content-Type") ?: "").lowercase()
                val buf = ByteArray(512)
                val n = resp.body?.byteStream()?.read(buf) ?: -1
                if (n <= 0) return@use false
                val head = String(buf, 0, n, Charsets.ISO_8859_1)
                !(ct.contains("text/html") || head.contains("<html", true))
            }
        }.getOrDefault(false)
    }

    private val quick by lazy {
        Http.client.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    }
}

/**
 * "Movie test" of the Doctor: plays nothing, only asks the server for one movie (and one live
 * channel to compare) with each link and each player identity, and shows the exact answer
 * (HTTP code, type, where it was redirected, how much data arrived). One photo of it is enough
 * to see why movies do not start.
 */
object MovieTest {
    data class Line(val ok: Boolean, val text: String)

    private fun hex(b: ByteArray, n: Int) = b.take(n).joinToString("") { "%02X".format(it) }

    private fun kindOf(b: ByteArray, n: Int): String {
        if (n < 4) return "-"
        return when {
            n >= 8 && b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() && b[6] == 'y'.code.toByte() -> "MP4"
            b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() -> "MKV"
            b[0] == 0x47.toByte() -> "TS"
            b[0] == '#'.code.toByte() -> "M3U8"
            b[0] == '<'.code.toByte() || b[0] == '{'.code.toByte() -> "HTML/JSON!"
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() -> "AVI"
            else -> "? " + hex(b, 4)
        }
    }

    /** One request: answer code, type, final host, data received in up to 5 seconds. */
    suspend fun probe(url: String, ua: String): Line = withContext(Dispatchers.IO) {
        val client = Http.streamClient.newBuilder()
            .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val t0 = System.currentTimeMillis()
        runCatching {
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", ua).header("Accept", "*/*").build()
            client.newCall(req).execute().use { r ->
                var redirects = 0
                var pr = r.priorResponse
                while (pr != null) { redirects++; pr = pr.priorResponse }
                val host = r.request.url.let { "${it.host}:${it.port}" }
                val type = r.header("Content-Type").orEmpty().take(30)
                val len = r.header("Content-Length")?.toLongOrNull()?.let { " ${it / 1048576}MB" }.orEmpty()
                val buf = ByteArray(65536)
                var total = 0L
                var head = ByteArray(0)
                val src = r.body?.byteStream()
                if (src != null && r.isSuccessful) {
                    val until = System.currentTimeMillis() + 5000
                    while (System.currentTimeMillis() < until && total < 4_000_000) {
                        val n = src.read(buf); if (n <= 0) break
                        if (head.isEmpty()) head = buf.copyOf(minOf(n, 16))
                        total += n
                    }
                }
                val ms = System.currentTimeMillis() - t0
                val kb = total / 1024
                val good = r.isSuccessful && total > 50_000
                Line(good, "HTTP ${r.code}  $type$len  →$host" + (if (redirects > 0) " ($redirects redirect)" else "") +
                    "  ${kb}KB/${ms}ms  ${kindOf(head, head.size)}")
            }
        }.getOrElse { Line(false, "✖ " + (it.javaClass.simpleName + ": " + (it.message ?: "")).take(120)) }
    }

    fun shortUa(ua: String) = when {
        ua.startsWith("VLC") -> "VLC"
        ua.startsWith("Lavf") -> "Lavf"
        ua.startsWith("Mozilla") -> "Browser"
        ua.startsWith("okhttp") -> "okhttp"
        ua.contains("MAG", true) -> "MAG"
        ua.contains("Smarters", true) -> "Smarters"
        else -> ua.take(14)
    }
}
