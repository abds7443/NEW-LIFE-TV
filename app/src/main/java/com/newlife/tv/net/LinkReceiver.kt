package com.newlife.tv.net

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * "Send from phone": a tiny web page served by the TV box on the home network (Wi-Fi / cable).
 * The phone opens it (scan the QR code or type the address), pastes links or picks a TXT / M3U
 * file, and the text arrives here directly. It runs only while the receive window is open, and
 * every address carries a random code so other devices on the network cannot send by chance.
 */
object LinkReceiver {
    private var server: ServerSocket? = null
    @Volatile private var token = ""
    @Volatile private var onText: ((String) -> String)? = null

    /**
     * Starts listening; returns the address to open on the phone (null when there is no network).
     * [onReceived] gets the text and returns what happened (shown on the phone too).
     */
    fun start(onReceived: (String) -> String): String? {
        stop()
        val ip = localIp() ?: return null
        onText = onReceived
        // one code for the whole session: closing and reopening the window keeps the phone page working
        if (token.isEmpty()) token = (1..6).map { "abcdefghjkmnpqrstuvwxyz23456789"[SecureRandom().nextInt(31)] }.joinToString("")
        // fixed ports first (easy to type), any free port otherwise
        val ss = listOf(8095, 8096, 8097, 0).firstNotNullOfOrNull { p ->
            runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p)) } }.getOrNull()
        } ?: return null
        val port = ss.localPort
        server = ss
        thread(name = "link-receiver", isDaemon = true) {
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(c) }; runCatching { c.close() } }
            }
        }
        return "http://$ip:$port/$token"
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        onText = null
    }

    private fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    private fun handle(c: Socket) {
        c.soTimeout = 20_000
        val inp = BufferedInputStream(c.getInputStream())
        // request line + headers
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n") && head.length < 16_000) {
            val b = inp.read(); if (b < 0) break
            head.append(b.toChar())
        }
        val lines = head.lines()
        val first = lines.firstOrNull().orEmpty().split(" ")
        val method = first.getOrNull(0).orEmpty()
        val path = first.getOrNull(1).orEmpty()
        val okPath = path.trimStart('/').substringBefore('?').substringBefore('/') == token
        val out = c.getOutputStream()
        fun reply(code: String, type: String, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            out.write(("HTTP/1.1 $code\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                "Connection: close\r\nCache-Control: no-store\r\n\r\n").toByteArray())
            out.write(bytes); out.flush()
        }
        if (!okPath) { reply("404 Not Found", "text/plain", "Not found"); return }
        if (onText == null) { reply("503 Service Unavailable", "text/plain", "closed"); return }
        when (method) {
            "GET" -> reply("200 OK", "text/html", PAGE)
            "POST" -> {
                val len = lines.firstOrNull { it.startsWith("Content-Length:", true) }
                    ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                if (len <= 0 || len > 30_000_000) { reply("413 Payload Too Large", "text/plain", "too large"); return }
                val buf = ByteArrayOutputStream(len)
                val tmp = ByteArray(16 * 1024)
                var left = len
                while (left > 0) {
                    val n = inp.read(tmp, 0, minOf(tmp.size, left)); if (n < 0) break
                    buf.write(tmp, 0, n); left -= n
                }
                val text = buf.toString("UTF-8")
                if (text.isBlank()) { reply("400 Bad Request", "text/plain", "empty"); return }
                val result = runCatching { onText?.invoke(text) }.getOrNull().orEmpty()
                reply("200 OK", "text/plain", result.ifBlank { "OK" })
            }
            else -> reply("405 Method Not Allowed", "text/plain", "")
        }
    }

    private val PAGE = """<!DOCTYPE html><html dir="rtl" lang="ar"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>NEW LIFE TV</title>
<style>body{font-family:system-ui,sans-serif;background:#070b16;color:#fff;margin:0;padding:18px}
h1{font-size:20px;color:#00d1b2}textarea{width:100%;min-height:180px;border-radius:10px;border:1px solid #334;
background:#101828;color:#fff;padding:10px;font-size:15px;box-sizing:border-box;direction:ltr}
button,label.b{display:block;width:100%;margin-top:12px;padding:14px;border:0;border-radius:10px;font-size:17px;
font-weight:bold;text-align:center;box-sizing:border-box}button{background:#00d1b2;color:#000}
label.b{background:#1c2638;color:#fff}#s{margin-top:14px;font-size:16px;text-align:center}
small{color:#9aa}</style></head><body>
<h1>📲 إرسال إلى NEW LIFE TV</h1>
<small>الصق روابط الاشتراك (Xtream / بورتال + MAC / M3U) أو اختر ملف TXT / M3U — تصل مباشرة إلى الجهاز.<br>
Paste subscription links or choose a TXT / M3U file — they go straight to the TV box.</small>
<textarea id="t" placeholder="http://host:port/get.php?username=…&password=…"></textarea>
<button onclick="send(document.getElementById('t').value)">إرسال ⇢ Send</button>
<label class="b">📄 اختيار ملف TXT / M3U<input type="file" id="f" accept=".txt,.m3u,.m3u8,text/plain" hidden></label>
<div id="s"></div>
<script>
const s=document.getElementById('s');
function send(x){ if(!x||!x.trim()){s.textContent='⚠ لا يوجد شيء للإرسال';return;}
 s.textContent='… جارٍ الإرسال';
 fetch(location.pathname,{method:'POST',headers:{'Content-Type':'text/plain;charset=utf-8'},body:x})
 .then(r=>r.text().then(m=>({r,m}))).then(({r,m})=>{s.textContent=r.ok?('✅ وصل إلى الجهاز: '+m):(r.status==404||r.status==503?'❌ نافذة الاستقبال مغلقة أو تغيّر الرمز — افتح «استقبال من الموبايل» في الجهاز وامسح الرمز من جديد':'❌ خطأ '+r.status)})
 .catch(()=>{s.textContent='❌ تعذر الاتصال — تأكد أن الهاتف على نفس شبكة الواي فاي وأن نافذة الاستقبال مفتوحة'});}
document.getElementById('f').onchange=e=>{const f=e.target.files[0];if(!f)return;
 const r=new FileReader();r.onload=()=>send(r.result);r.readAsText(f);};
</script></body></html>"""
}
