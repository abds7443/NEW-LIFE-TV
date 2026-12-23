package com.newlife.tv.player

import android.content.Context
import com.newlife.tv.net.Http
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Pause live TV (timeshift).
 *
 * When a live channel is paused, the channel keeps arriving and is written to a file on the box.
 * The player then plays that file through a tiny local web address (127.0.0.1), so pressing Play
 * continues exactly where it was paused, and it can jump back / forward or return to live.
 *
 * One connection to the server only: the normal player connection is closed before recording,
 * so subscriptions allowing a single connection keep working.
 */
object Timeshift {
    @Volatile var active = false; private set
    /** Bytes saved so far. */
    @Volatile var downloaded = 0L; private set
    /** The recording stopped (size limit reached or the server closed the stream). */
    @Volatile var ended = false; private set
    @Volatile var limitReached = false; private set
    private var startMs = 0L
    private var file: File? = null
    private var server: ServerSocket? = null
    private var port = 0
    @Volatile private var stopFlag = false
    private var call: okhttp3.Call? = null

    /** Starts saving [url] now. Returns false when it could not start. */
    fun start(ctx: Context, url: String, userAgent: String, headers: Map<String, String>, maxMinutes: Int): Boolean {
        stop()
        val f = File(ctx.cacheDir, "timeshift.ts")
        runCatching { f.delete() }
        // space check: keep at least 500 MB free on the box
        val free = runCatching { ctx.cacheDir.usableSpace }.getOrDefault(0L)
        if (free < 700L * 1024 * 1024) return false
        val maxBytes = minOf(free - 500L * 1024 * 1024, maxMinutes * 60L * 2_000_000L) // ~16 Mbps budget per minute
        file = f
        downloaded = 0; ended = false; limitReached = false; stopFlag = false
        startMs = System.currentTimeMillis()
        val ss = runCatching { ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) }.getOrNull() ?: return false
        server = ss
        port = ss.localPort
        active = true

        thread(name = "timeshift-rec", isDaemon = true) {
            runCatching {
                val b = Request.Builder().url(url).header("User-Agent", userAgent)
                headers.forEach { (k, v) -> b.header(k, v) }
                val c = Http.streamClient.newCall(b.build())
                call = c
                c.execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val inp = r.body?.byteStream() ?: return@use
                    FileOutputStream(f).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (!stopFlag) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            out.flush()
                            downloaded += n
                            if (downloaded >= maxBytes) { limitReached = true; break }
                        }
                    }
                }
            }
            ended = true
        }
        thread(name = "timeshift-srv", isDaemon = true) {
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { serve(c) }; runCatching { c.close() } }
            }
        }
        return true
    }

    /** Address the player opens: the saved stream from byte [offset] (kept on a TS packet border). */
    fun localUrl(offset: Long): String = "http://127.0.0.1:$port/ts?o=${(offset.coerceAtLeast(0) / 188) * 188}"

    /** Measured stream speed (bytes per second); 0 until a few seconds were saved. */
    fun bytesPerSec(): Double {
        val sec = (System.currentTimeMillis() - startMs) / 1000.0
        return if (sec < 2 || downloaded <= 0) 0.0 else downloaded / sec
    }

    /** Seconds saved so far. */
    fun savedSeconds(): Long = ((System.currentTimeMillis() - startMs) / 1000)

    fun stop() {
        stopFlag = true
        runCatching { call?.cancel() }
        call = null
        runCatching { server?.close() }
        server = null
        active = false
        file?.let { f -> thread(isDaemon = true) { Thread.sleep(1500); runCatching { f.delete() } } }
        file = null
    }

    private fun serve(c: Socket) {
        c.soTimeout = 30_000
        val head = StringBuilder()
        val inp = c.getInputStream()
        while (!head.endsWith("\r\n\r\n") && head.length < 8000) {
            val b = inp.read(); if (b < 0) break
            head.append(b.toChar())
        }
        val path = head.lineSequence().firstOrNull().orEmpty().split(" ").getOrNull(1).orEmpty()
        var pos = Regex("[?&]o=(\\d+)").find(path)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        // a player may also ask "Range: bytes=N-"
        Regex("(?i)range:\\s*bytes=(\\d+)-").find(head)?.groupValues?.get(1)?.toLongOrNull()?.let { pos += it }
        val f = file ?: return
        val out = c.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(pos)
            val buf = ByteArray(64 * 1024)
            while (active) {
                val avail = downloaded - pos
                if (avail <= 0) {
                    if (ended) break
                    Thread.sleep(60)
                    continue
                }
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), avail).toInt())
                if (n <= 0) { Thread.sleep(60); continue }
                out.write(buf, 0, n)
                pos += n
            }
            out.flush()
        }
    }
}
