package com.newlife.tv.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import com.newlife.tv.player.ChannelTest.Line as CTLine
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newlife.tv.data.ErrorLog
import com.newlife.tv.data.L
import com.newlife.tv.data.LogEntry
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.net.Http
import com.newlife.tv.net.ProviderPool
import com.newlife.tv.net.Session
import com.newlife.tv.net.Xmltv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the Doctor understood from an error, and what it can do about it. */
data class Diagnosis(val title: String, val explain: String, val fix: Doctor.Fix?)

/**
 * "Doctor report": reads the error journal, explains each problem in plain words,
 * checks the device / network / servers, and repairs what can be repaired automatically.
 */
object Doctor {
    enum class Fix(val ar: String, val en: String) {
        MEMORY("🧹 تحرير الذاكرة", "🧹 Free memory"),
        VLC("🎬 استعمال VLC تلقائياً", "🎬 Use VLC automatically"),
        RECONNECT("🔄 إعادة الاتصال بالسيرفرات", "🔄 Reconnect servers"),
        UA("🧭 إعادة ضبط هوية المشغل", "🧭 Reset player identity"),
        CACHE("🗂 تنظيف القوائم المخزنة", "🗂 Clean saved lists"),
    }

    fun diagnose(e: LogEntry): Diagnosis {
        val m = (e.message + " " + e.detail).lowercase()
        fun d(ar: String, en: String, xa: String, xe: String, f: Fix?) = Diagnosis(L.t(ar, en), L.t(xa, xe), f)
        return when {
            "outofmemory" in m -> d("امتلاء ذاكرة البرنامج", "App memory full",
                "تحميل قوائم أو أدلة برامج كبيرة جداً (خاصة مع عدة سيرفرات معاً). الإصلاح يحرر الذاكرة ويغلق السيرفرات غير المستعملة.",
                "Very large lists or TV guides were loaded (especially with several servers). The fix frees memory and closes unused servers.", Fix.MEMORY)
            Regex("http (401|403)\\b").containsMatchIn(m) || "403" in m && "http" in m -> d("السيرفر رفض الطلب (403)", "Server refused (403)",
                "الاشتراك منتهٍ أو موقوف، أو السيرفر يرفض هذا المشغل. الإصلاح يعيد ضبط هوية المشغل ويعيد الاتصال.",
                "Subscription expired/disabled, or the server rejects this player. The fix resets the player identity and reconnects.", Fix.UA)
            Regex("\\b(458|509|512|513|456)\\b").containsMatchIn(m) || "max connection" in m -> d("تجاوز عدد الاتصالات", "Too many connections",
                "الاشتراك يسمح بعدد محدود من الأجهزة وهناك مشاهدة أخرى نشطة (جهاز آخر أو معاينة). أغلق المشاهدة الأخرى ثم أعد المحاولة.",
                "The line allows few devices and another stream is active (other device or preview). Close it and retry.", Fix.RECONNECT)
            "404" in m || "not found" in m -> d("الرابط غير موجود (404)", "Link not found (404)",
                "القناة أو الفيلم حُذف من السيرفر أو تغيّر رقمه. حدّث القوائم من زر التحديث.",
                "The channel/movie was removed or renumbered on the server. Refresh the lists.", Fix.CACHE)
            "unknownhost" in m || "unable to resolve" in m || "no address" in m -> d("لا يوجد إنترنت أو اسم السيرفر خاطئ", "No internet or wrong server name",
                "تأكد من اتصال الإنترنت ومن عنوان السيرفر. قد يكون السيرفر محجوباً في بلدك — جرّب VPN.",
                "Check the internet and the server address. It may be blocked in your country — try the VPN.", Fix.RECONNECT)
            "timeout" in m || "timed out" in m || "لم تبدأ الصورة" in m || "no picture" in m -> d("السيرفر بطيء أو لا يستجيب", "Server slow / not answering",
                "الإنترنت بطيء أو السيرفر مزدحم. جرّب قناة أخرى أو وقتاً آخر، أو قلل جودة البث.",
                "Slow internet or busy server. Try another channel or later.", Fix.RECONNECT)
            "decoder" in m || "codec" in m || "source error" in m || "unrecognized" in m || "format" in m -> d("صيغة لا يدعمها المشغل الأساسي", "Format not supported by the main player",
                "الصوت أو الصورة بصيغة خاصة (مثل DTS / AC3 / HEVC). الإصلاح يجعل البرنامج ينتقل إلى VLC تلقائياً.",
                "Special audio/video format (DTS / AC3 / HEVC). The fix makes the app switch to VLC automatically.", Fix.VLC)
            "wrong username" in m || "غير صحيحة" in m || "auth" in m -> d("بيانات الدخول غير صحيحة", "Wrong login",
                "اسم المستخدم أو كلمة المرور أو MAC غير صحيح، أو انتهى الاشتراك. صحّحها من ✏ تعديل الاسم والبيانات.",
                "Username, password or MAC is wrong, or the subscription ended. Fix it from ✏ Edit.", null)
            "expired" in m || "منتهي" in m -> d("الاشتراك منتهي", "Subscription expired",
                "انتهت صلاحية الاشتراك. جدده مع المزوّد أو احذف السيرفر من 🩺 فحص السيرفرات.",
                "The subscription has expired. Renew it or delete the server.", null)
            e.area == "crash" -> d("إغلاق مفاجئ", "Unexpected close",
                "البرنامج أُغلق بسبب خطأ داخلي. الإصلاح ينظف الذاكرة والقوائم المخزنة. إن تكرر أرسل التقرير للمطور.",
                "The app closed because of an internal error. The fix cleans memory and saved lists. If it repeats, send the report.", Fix.MEMORY)
            else -> d("مشكلة في التشغيل أو الاتصال", "Playback / connection problem",
                "جرّب إعادة الاتصال، أو مشغل VLC، أو قناة أخرى.", "Try reconnecting, the VLC player or another channel.", Fix.RECONNECT)
        }
    }

    /** Applies [fix]; returns what was done (for the screen). */
    fun apply(ctx: Context, vm: MainViewModel, fix: Fix): String = when (fix) {
        Fix.MEMORY -> {
            Xmltv.clear()
            ProviderPool.clearExcept(vm.activeProfile?.id)
            runCatching { coil.Coil.imageLoader(ctx).memoryCache?.clear() }
            System.gc()
            L.t("تم تحرير الذاكرة وإغلاق السيرفرات غير المستعملة وتفريغ دليل البرامج", "Memory freed, unused servers closed, TV guide emptied")
        }
        Fix.VLC -> {
            ProfileStore.updateSettings { it.copy(playerEngine = "auto", externalPlayer = false) }
            L.t("المشغل على الوضع التلقائي: ينتقل إلى VLC عند فشل المشغل الأساسي", "Player set to automatic: switches to VLC when needed")
        }
        Fix.RECONNECT -> {
            ProviderPool.clearExcept(null)
            vm.activeProfile?.let { if (it.id != com.newlife.tv.data.AllServers.ID) vm.connect(it) }
            L.t("أُعيد الاتصال بالسيرفر", "Server reconnected")
        }
        Fix.UA -> {
            Session.uaOverride = null
            ProfileStore.profiles.value.filter { it.playerUserAgent.isNotBlank() }.forEach {
                ProfileStore.saveProfile(it.copy(playerUserAgent = ""))
            }
            L.t("أُعيدت هوية المشغل للوضع الأصلي", "Player identity reset")
        }
        Fix.CACHE -> {
            runCatching { File(ctx.cacheDir, "lists").listFiles()?.forEach { it.delete() } }
            runCatching { File(ctx.cacheDir, "subs").listFiles()?.forEach { it.delete() } }
            L.t("حُذفت القوائم المخزنة — ستُحمّل من جديد", "Saved lists deleted — they will reload")
        }
    }

    /** Full repair: everything that is safe to do at once. */
    fun repairAll(ctx: Context, vm: MainViewModel): List<String> =
        listOf(Fix.MEMORY, Fix.CACHE, Fix.UA, Fix.VLC).map { apply(ctx, vm, it) }

    private fun dirSize(f: File): Long = if (f.isFile) f.length() else f.listFiles()?.sumOf { dirSize(it) } ?: 0L

    /** Health check of device, memory, storage and internet. */
    suspend fun checkup(ctx: Context): List<Pair<String, Boolean>> = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<String, Boolean>>()
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / 1048576; val max = rt.maxMemory() / 1048576
        out += L.t("ذاكرة البرنامج: $used / $max ميغابايت", "App memory: $used / $max MB") to (used < max * 0.75)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        out += L.t("ذاكرة الجهاز المتاحة: ${mi.availMem / 1048576} ميغابايت", "Device free memory: ${mi.availMem / 1048576} MB") to !mi.lowMemory
        val free = ctx.filesDir.usableSpace / 1048576
        out += L.t("مساحة التخزين المتاحة: $free ميغابايت", "Free storage: $free MB") to (free > 300)
        val cache = dirSize(ctx.cacheDir) / 1048576
        out += L.t("ملفات مؤقتة: $cache ميغابايت", "Temporary files: $cache MB") to (cache < 600)
        val t0 = System.currentTimeMillis()
        val net = runCatching {
            Http.client.newCall(okhttp3.Request.Builder().url("https://clients3.google.com/generate_204").build()).execute().use { it.code in 200..299 }
        }.getOrDefault(false)
        val ms = System.currentTimeMillis() - t0
        out += (if (net) L.t("الإنترنت يعمل (${ms} ms)", "Internet OK (${ms} ms)") else L.t("لا يوجد اتصال بالإنترنت", "No internet connection")) to net
        out += L.t("السيرفرات المتصلة الآن: ${ProviderPool.connectedCount()}", "Servers connected now: ${ProviderPool.connectedCount()}") to (ProviderPool.connectedCount() <= 4)
        out += "Android ${Build.VERSION.RELEASE} • ${Build.MANUFACTURER} ${Build.MODEL}" to true
        out
    }

    fun reportText(ctx: Context, checks: List<Pair<String, Boolean>>): String = buildString {
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        appendLine("NEW LIFE TV $ver — Doctor report")
        checks.forEach { (t, ok) -> appendLine((if (ok) "✅ " else "⚠ ") + t) }
        appendLine()
        ErrorLog.entries.value.take(40).forEach { e ->
            appendLine("[${L.dateTime(e.time)}] ${e.area} ${e.server} — ${e.message}")
            if (e.area == "crash") appendLine(e.detail.take(1500))
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DoctorScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val log by ErrorLog.entries.collectAsState()
    var checks by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<List<String>>(emptyList()) }
    fun runCheck() { scope.launch { busy = true; checks = Doctor.checkup(ctx); busy = false } }
    var movieLines by remember { mutableStateOf<List<com.newlife.tv.net.MovieTest.Line>>(emptyList()) }
    var movieBusy by remember { mutableStateOf(false) }
    var chLines by remember { mutableStateOf<List<com.newlife.tv.player.ChannelTest.Line>>(emptyList()) }
    var chBusy by remember { mutableStateOf(false) }
    var chSurface by remember { mutableStateOf<android.view.SurfaceView?>(null) }
    fun runChannelTest() {
        val r = Session.lastPlay ?: run { vm.toast = L.t("افتح القناة التي لا تظهر صورتها أولاً، ثم ارجع هنا", "Open the channel with the black picture first, then come back"); return }
        if (chBusy) return
        chBusy = true; chLines = emptyList()
        scope.launch {
            val add: (com.newlife.tv.player.ChannelTest.Line) -> Unit = { chLines = chLines + it }
            val T = com.newlife.tv.player.ChannelTest
            try {
                add(CTLine(null, "📡 " + r.title.take(60)))
                add(CTLine(null, ErrorLog.hideSecrets(r.url).substringAfter("://").take(90)))
                add(CTLine(null, L.t("— ١) ماذا يرسل السيرفر —", "— 1) What the server sends —")))
                T.analyze(r, add)
                kotlinx.coroutines.delay(2500)
                add(CTLine(null, L.t("— ٢) تشغيل حقيقي بمشغل البرنامج (الصورة الصغيرة) —", "— 2) Real playback with the app's player (small picture) —")))
                var ok = T.play(ctx, r, chSurface, false, add)
                if (!ok) {
                    kotlinx.coroutines.delay(2500)
                    add(CTLine(null, L.t("— ٣) نفس التشغيل بالمسار المباشر للصورة —", "— 3) Same with the direct video path —")))
                    ok = T.play(ctx, r, chSurface, true, add)
                }
                add(CTLine(null, L.t("— الخلاصة —", "— Verdict —")))
                add(CTLine(ok, verdict(chLines, ok)))
                ErrorLog.log("player", "Channel test: " + r.title, chLines.joinToString("\n") { it.text })
            } catch (e: Exception) {
                add(CTLine(false, "✖ " + (e.message ?: e.javaClass.simpleName)))
            }
            chBusy = false
        }
    }
    var testedReq by remember { mutableStateOf<Pair<com.newlife.tv.data.PlayRequest, com.newlife.tv.data.MediaEntry>?>(null) }
    fun runMovieTest() {
        if (movieBusy) return
        movieBusy = true; movieLines = emptyList()
        scope.launch {
            val add: (Boolean, String) -> Unit = { ok, t -> movieLines = movieLines + com.newlife.tv.net.MovieTest.Line(ok, t) }
            try { movieTest(ctx, add) { r, m -> testedReq = r to m } } catch (e: Exception) { add(false, "✖ " + (e.message ?: e.javaClass.simpleName)) }
            movieBusy = false
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCheck() }

    Column(Modifier.fillMaxSize().background(Palette.Bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NButton(L.t("رجوع", "Back"), Icons.Filled.ArrowBack) { vm.back() }
            Spacer(Modifier.padding(6.dp))
            Text(L.t("🩺 تقرير الطبيب", "🩺 Doctor report"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text(L.t("يجمع الأخطاء التي حدثت، يشرح سببها، ويصلح ما يمكن إصلاحه تلقائياً.",
            "Collects the errors that happened, explains them and repairs what it can."), color = Palette.Text2, fontSize = 12.sp)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NButton(L.t("🔍 فحص شامل", "🔍 Full check-up"), primary = true) { runCheck(); vm.checkServers() }
            NButton(L.t("🔧 إصلاح تلقائي", "🔧 Auto repair")) {
                done = Doctor.repairAll(ctx, vm); runCheck()
                vm.toast = L.t("تم الإصلاح ✓", "Repaired ✓")
            }
            NButton(L.t("↗ مشاركة التقرير", "↗ Share report")) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Doctor.reportText(ctx, checks))
                runCatching { ctx.startActivity(Intent.createChooser(send, "Doctor report")) }
            }
            NButton(L.t("🗑 مسح السجل", "🗑 Clear log"), danger = true) { ErrorLog.clear(); done = emptyList() }
            NButton(if (chBusy) L.t("⏳ جارٍ فحص القناة…", "⏳ Testing channel…") else L.t("📡 فحص آخر قناة", "📡 Channel test"), primary = true) { runChannelTest() }
            NButton(if (movieBusy) L.t("⏳ جارٍ فحص الأفلام…", "⏳ Testing movies…") else L.t("🎬 فحص الأفلام", "🎬 Movie test"), primary = true) { runMovieTest() }
            val tr = testedReq
            if (!movieBusy && tr != null) {
                NButton(L.t("▶ افتح الفيلم في شاشة التشغيل", "▶ Open movie in player"), danger = true) {
                    vm.toast = L.t("جارٍ فتح شاشة التشغيل…", "Opening the player…")
                    com.newlife.tv.data.ErrorLog.log("play", "Doctor → player: " + tr.second.title)
                    com.newlife.tv.player.PlayerActivity.start(ctx, tr.first, tr.second, -1, vm.activeProfile?.id)
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item {
                if (chLines.isNotEmpty() || chBusy) {
                    Text(L.t("📡 فحص القناة (صوّر هذه الشاشة)", "📡 Channel test (take a photo of this)"), fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                    if (chBusy) {
                        // small real picture: shows what the app's player really draws
                        androidx.compose.ui.viewinterop.AndroidView(
                            factory = { c -> android.view.SurfaceView(c).also { chSurface = it } },
                            modifier = Modifier.padding(vertical = 4.dp).size(320.dp, 180.dp).background(androidx.compose.ui.graphics.Color.Black),
                        )
                    }
                    chLines.forEach { l ->
                        Text(l.text, fontSize = 13.sp, color = when (l.ok) { true -> Palette.Accent; false -> Palette.Danger; null -> Color0 })
                    }
                    if (chBusy) CircularProgressIndicator(Modifier.padding(6.dp))
                }
                if (movieLines.isNotEmpty() || movieBusy) {
                    Text(L.t("🎬 فحص الأفلام (صوّر هذه الشاشة)", "🎬 Movie test (take a photo of this)"), fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                    movieLines.forEach { l ->
                        Text(l.text, fontSize = 13.sp, color = if (l.ok) Palette.Accent else Color0)
                    }
                    if (movieBusy) CircularProgressIndicator(Modifier.padding(6.dp))
                }
                Text(L.t("🎞 قدرة معالج الفيديو في هذا الجهاز", "🎞 Video chip of this device"), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                val caps = remember { com.newlife.tv.player.DeviceCaps.report() }
                Text(caps, fontSize = 13.sp)
                Text(L.t("حالة الجهاز والاتصال", "Device & connection"), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                if (busy) CircularProgressIndicator(Modifier.padding(6.dp))
                checks.forEach { (t, ok) -> Text((if (ok) "✅  " else "⚠  ") + t, color = if (ok) Color0 else Palette.Gold, fontSize = 14.sp) }
                vm.serversProgress?.let { (a, b) -> Text(L.t("فحص السيرفرات $a / $b…", "Checking servers $a / $b…"), color = Palette.Text2) }
                vm.serverStatus.forEach { (id, st) ->
                    Text((ProfileStore.profile(id)?.displayName() ?: id) + "  —  " + st.message, fontSize = 13.sp,
                        color = if (st.ok) Palette.Accent else Palette.Danger)
                }
                if (done.isNotEmpty()) {
                    Text(L.t("ما تم إصلاحه:", "Repaired:"), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                    done.forEach { Text("✓ $it", color = Palette.Accent, fontSize = 13.sp) }
                }
                Text(L.t("الأخطاء الأخيرة (${log.size})", "Recent errors (${log.size})"), fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                if (log.isEmpty()) Text(L.t("لا توجد أخطاء مسجلة 🎉", "No errors recorded 🎉"), color = Palette.Text2)
            }
            items(log) { e -> ErrorCard(vm, e) }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}

private val Color0 = androidx.compose.ui.graphics.Color(0xFFE6EDF3)

@Composable
private fun ErrorCard(vm: MainViewModel, e: LogEntry) {
    val ctx = LocalContext.current
    val dg = remember(e) { Doctor.diagnose(e) }
    var fixed by remember(e) { mutableStateOf<String?>(null) }
    val icon = when (e.area) { "crash" -> "💥"; "player" -> "📺"; "connect" -> "🔌"; "play" -> "▶"; else -> "⚠" }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Surface).padding(10.dp)
    ) {
        Text("$icon  ${dg.title}", fontWeight = FontWeight.Bold)
        Text(L.dateTime(e.time) + (if (e.server.isNotBlank()) "  •  " + e.server else ""), color = Palette.Text2, fontSize = 11.sp)
        Text(e.message, fontSize = 12.sp, color = Palette.Text2, maxLines = 2)
        Text(dg.explain, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        val f = dg.fix
        if (f != null) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NButton(L.t(f.ar, f.en)) { fixed = Doctor.apply(ctx, vm, f) }
            fixed?.let { Text("✓ $it", color = Palette.Accent, fontSize = 12.sp) }
        }
    }
}


/** Asks the server for one movie with every link / identity the app can use, and one live channel to compare. */
private suspend fun movieTest(ctx: android.content.Context, add: (Boolean, String) -> Unit,
                              found: (com.newlife.tv.data.PlayRequest, com.newlife.tv.data.MediaEntry) -> Unit = { _, _ -> }) {
    val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
    add(true, "NEW LIFE TV $ver")
    val p = com.newlife.tv.net.Session.provider
    if (p == null) { add(false, L.t("✖ لا يوجد سيرفر متصل — اعمل Log in أولاً", "✖ No server connected — Log in first")); return }
    add(true, L.t("السيرفر: ", "Server: ") + p.profile.displayName() + " (" + p.profile.type + ")")
    // one movie
    val cats = p.categories(com.newlife.tv.data.ContentKind.VOD)
    add(true, L.t("مجموعات الأفلام: ", "Movie groups: ") + cats.size)
    var movie: com.newlife.tv.data.MediaEntry? = null
    // a normal movie (not 8K / 4K: the box may not decode those)
    val big = Regex("(?i)\\b(8k|4k|uhd|2160|hdr)\\b")
    val ordered = cats.filter { it.id != com.newlife.tv.net.IptvProvider.ALL }.let { l -> l.filter { !big.containsMatchIn(it.title) } + l.filter { big.containsMatchIn(it.title) } }
    for (c in ordered.take(6)) {
        movie = runCatching { p.entries(com.newlife.tv.data.ContentKind.VOD, c.id).let { l -> l.firstOrNull { !big.containsMatchIn(it.title) } ?: l.firstOrNull() } }.getOrNull()
        if (movie != null) break
    }
    if (movie == null) { add(false, L.t("✖ لم أجد أي فيلم في المجموعات", "✖ No movie found in the groups")); return }
    add(true, L.t("الفيلم: ", "Movie: ") + movie.title + "  [id ${movie.id}, ${movie.extension}]")
    val req = p.resolve(movie)
    found(req, movie)
    val links = (listOf(req.url) + com.newlife.tv.net.Alternates.get(req.url)).distinct().take(6)
    add(true, "UA: " + com.newlife.tv.net.MovieTest.shortUa(req.userAgent) + "  —  " + req.userAgent.take(60))
    var working: String? = null
    for ((i, u) in links.withIndex()) {
        val l = kotlinx.coroutines.withTimeoutOrNull(15_000) { com.newlife.tv.net.MovieTest.probe(u, req.userAgent) }
            ?: com.newlife.tv.net.MovieTest.Line(false, "✖ timeout")
        add(l.ok, "${i + 1}) " + ErrorLog.hideSecrets(u).substringAfter("://").take(70))
        add(l.ok, "    " + l.text)
        kotlinx.coroutines.delay(2500)
        if (l.ok) { working = u; break }
    }
    // real playback test with the player of the app (no picture, sound off)
    val w = working
    if (w != null) {
        add(true, L.t("▶ تجربة تشغيل حقيقية بـ ExoPlayer (حتى 30 ثانية)…", "▶ Real playback test with ExoPlayer (up to 30 s)…"))
        com.newlife.tv.player.PlayTest.exo(ctx, w, req.userAgent, add)
        kotlinx.coroutines.delay(2500)
    } else add(false, L.t("✖ لا يوجد رابط يعمل لهذا الفيلم", "✖ No working link for this movie"))
    // one live channel to compare
    runCatching {
        val lc = p.categories(com.newlife.tv.data.ContentKind.LIVE).firstOrNull { it.id != com.newlife.tv.net.IptvProvider.ALL }
        val ch = lc?.let { p.entries(com.newlife.tv.data.ContentKind.LIVE, it.id).firstOrNull() }
        if (ch != null) {
            val r = p.resolve(ch)
            val l = kotlinx.coroutines.withTimeoutOrNull(15_000) { com.newlife.tv.net.MovieTest.probe(r.url, r.userAgent) }
                ?: com.newlife.tv.net.MovieTest.Line(false, "✖ timeout")
            add(l.ok, L.t("قناة مباشرة للمقارنة: ", "Live channel to compare: ") + l.text)
        }
    }
    add(true, L.t("انتهى الفحص ✓", "Test finished ✓"))
}


/** Plain-words reason from the channel test lines. */
private fun verdict(lines: List<com.newlife.tv.player.ChannelTest.Line>, ok: Boolean): String {
    val all = lines.joinToString("\n") { it.text }
    return when {
        ok -> L.t("✅ مشغل البرنامج يعرض هذه القناة. إذا كانت سوداء في المشاهدة: اضغط OK ← 🧹 نسيان المشغل المحفوظ ثم افتحها من جديد.",
            "✅ The app's player shows this channel. If it is black when watching: OK → 🧹 Forget saved player, then open it again.")
        "مشفّر" in all || "scrambled" in all -> L.t("السبب: البث مشفّر من المصدر.", "Reason: the stream is scrambled at the source.")
        "AVS" in all || "VVC" in all || "VC-1" in all -> L.t("السبب: الصورة بترميز (AVS / VVC / VC-1) لا يملك معالج الجهاز فاكاً له. برامج أخرى تفكّه برمجياً بمكتبة FFmpeg.",
            "Reason: the picture codec (AVS / VVC / VC-1) has no decoder in the box chip. Other apps decode it in software with FFmpeg.")
        "لا يدعمه" in all || "does NOT support" in all -> L.t("السبب: ترميز الصورة غير مدعوم في معالج الجهاز؛ يحتاج فك ترميز برمجي (FFmpeg).",
            "Reason: the picture codec is not supported by the box chip; it needs software decoding (FFmpeg).")
        "Frames drawn" in all && !all.contains("Frames drawn: 0") || "إطارات مرسومة" in all && !all.contains("إطارات مرسومة: 0") ->
            L.t("✅ الصورة تُفكّ وتُرسم (الإطارات المرسومة أكثر من صفر). إذا كانت سوداء في المشاهدة فالسبب في طريقة العرض لا في الجهاز — أرسل الصورة.",
                "✅ The picture is decoded and drawn (frames drawn > 0). If it is black when watching, the cause is the display path, not the device — send the photo.")
        "أكبر من قدرة" in all || "exceeds" in all -> L.t("السبب: الصورة أكبر من قدرة معالج الجهاز (دقة / إطارات / 10bit).",
            "Reason: the picture is beyond the box chip (resolution / frame rate / 10-bit).")
        "Decoder error" in all || "خطأ فاك" in all || "DECODER" in all -> L.t("السبب: فاك الترميز في الجهاز رفض هذه الصورة (غالباً إعدادات ترميز غير معتادة).",
            "Reason: the box decoder refused this picture (unusual encoder settings).")
        "Frames drawn: 0" in all || "إطارات مرسومة: 0" in all -> L.t("السبب: فاك الترميز يعمل لكن لا يُخرج صوراً — غالباً ترميز متداخل (interlaced) أو إعدادات غير مدعومة.",
            "Reason: the decoder runs but outputs no picture — often interlaced or unsupported settings.")
        else -> L.t("لم يتحدد السبب بدقة — أرسل صورة هذه الشاشة.", "Cause not clear — send a photo of this screen.")
    }
}
