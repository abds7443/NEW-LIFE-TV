package com.newlife.tv.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PhonelinkRing
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newlife.tv.data.DeviceIdentity
import com.newlife.tv.data.L
import com.newlife.tv.data.Profile
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.data.ProfileType

private fun typeLabel(t: ProfileType) = when (t) {
    ProfileType.STALKER -> L.t("بورتال MAG / Stalker", "MAG / Stalker portal")
    ProfileType.XTREAM -> "Xtream Codes"
    ProfileType.M3U -> L.t("قائمة M3U", "M3U playlist")
    ProfileType.ARCHIVE -> L.t("أفلام ومسلسلات مجانية", "Free movies & series")
}

@Composable
fun BackupButtons(vm: MainViewModel) {
    val ctx = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(ProfileStore.exportJson().toByteArray()) }
        }.onSuccess { vm.toast = L.t("تم حفظ النسخة الاحتياطية", "Backup saved") }
            .onFailure { vm.toast = L.t("فشل الحفظ: ", "Save failed: ") + it.message }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            ProfileStore.importJson(text)
        }.onSuccess { vm.toast = L.t("تمت استعادة $it اشتراك", "Restored $it subscriptions") }
            .onFailure { vm.toast = L.t("ملف غير صالح: ", "Invalid file: ") + it.message }
    }
    NButton(L.t("نسخ احتياطي", "Backup"), Icons.Filled.Backup) { exportLauncher.launch("newlife_tv_backup.json") }
    NButton(L.t("استعادة", "Restore"), Icons.Filled.Restore) { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
}

/** Opens the safe backup (Download/NewLifeTV/newlife_servers.nltv) or an old .json backup. */
@Composable
fun RestoreSavedButton(vm: MainViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.restoreBackup(uri)
    }
    NButton(L.t("♻ استعادة السيرفرات المحفوظة", "♻ Restore saved servers"), Icons.Filled.Restore) {
        runCatching { picker.launch(arrayOf("*/*")) }
    }
}

/** Name, address, login and EPG of a server — without the MAC / device data (usable in mode B). */
@Composable
fun SimpleEditDialog(vm: MainViewModel, initial: Profile) {
    var p by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { vm.simpleEdit = null },
        title = { Text(L.t("✏ تعديل: ", "✏ Edit: ") + initial.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(L.t("الاسم", "Name"), p.nickname, Modifier.fillMaxWidth()) { p = p.copy(nickname = it) }
                if (p.type != ProfileType.ARCHIVE) {
                    Field(
                        when (p.type) {
                            ProfileType.STALKER -> L.t("رابط البورتال", "Portal URL")
                            ProfileType.XTREAM -> L.t("رابط السيرفر", "Server URL")
                            else -> L.t("رابط القائمة", "Playlist URL")
                        },
                        p.portalUrl, Modifier.fillMaxWidth(), keyboard = KeyboardType.Uri,
                    ) { p = p.copy(portalUrl = it.trim()) }
                }
                if (p.type == ProfileType.XTREAM || p.type == ProfileType.STALKER) {
                    Field(L.t("اسم المستخدم", "Username") + if (p.type == ProfileType.STALKER) L.t(" (اختياري)", " (optional)") else "",
                        p.username, Modifier.fillMaxWidth()) { p = p.copy(username = it.trim()) }
                    Field(L.t("كلمة المرور", "Password"), p.password, Modifier.fillMaxWidth(), password = true) { p = p.copy(password = it) }
                }
                if (p.type != ProfileType.ARCHIVE)
                    Field(L.t("رابط دليل البرامج EPG (اختياري)", "EPG link (optional)"), p.epgUrl, Modifier.fillMaxWidth(), keyboard = KeyboardType.Uri) { p = p.copy(epgUrl = it.trim()) }
                if (p.type == ProfileType.STALKER)
                    Text(L.t("بيانات الجهاز (MAC وغيرها) تُعدّل في الوضع A فقط.", "Device data (MAC etc.) can be edited in mode A only."), color = Palette.Text2, fontSize = 11.sp)
            }
        },
        confirmButton = {
            NButton(L.t("حفظ", "Save"), primary = true, enabled = p.type == ProfileType.ARCHIVE || p.portalUrl.isNotBlank()) {
                vm.saveSimpleEdit(p.copy(portalUrl = p.portalUrl.trim()))
            }
        },
        dismissButton = { TextButton(onClick = { vm.simpleEdit = null }) { Text(L.t("إلغاء", "Cancel")) } },
    )
}

/**
 * Send from phone: the box shows a QR code; the phone (same Wi-Fi) opens the page, pastes links or
 * picks a TXT / M3U file, and they are added here at once. The page works only while this is open.
 */
@Composable
fun ReceiveDialog(vm: MainViewModel) {
    var url by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var received by remember { mutableStateOf(0) }
    var lastResult by remember { mutableStateOf("") }
    var lastText by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        url = com.newlife.tv.net.LinkReceiver.start { text ->
            // add on the main thread, wait for the result and send it back to the phone page
            val latch = java.util.concurrent.CountDownLatch(1)
            var res = ""
            main.post {
                runCatching {
                    vm.quickAdd(text, "", L.t("من الموبايل", "From phone"))
                    res = vm.toast.orEmpty()
                }.onFailure { res = L.t("خطأ: ", "Error: ") + it.message }
                lastResult = res
                lastText = text.lines().firstOrNull { it.isNotBlank() }.orEmpty().take(90)
                received++
                latch.countDown()
            }
            latch.await(8, java.util.concurrent.TimeUnit.SECONDS)
            res
        }
        failed = url == null
        onDispose { com.newlife.tv.net.LinkReceiver.stop() }
    }
    val qr = remember(url) { url?.let { qrBitmap(it, 480) } }
    AlertDialog(
        onDismissRequest = { vm.receiveOpen = false },
        title = { Text(L.t("📲 استقبال الروابط من الموبايل", "📲 Receive links from a phone")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (failed) {
                    Text(L.t("الجهاز غير متصل بشبكة محلية (واي فاي أو كابل). اتصل بالشبكة ثم أعد المحاولة.",
                        "This device is not on a local network (Wi-Fi or cable). Connect and try again."), color = Palette.Danger)
                } else {
                    Text(L.t("1) اجعل الموبايل على نفس شبكة الواي فاي\n2) امسح الرمز بكاميرا الموبايل أو اكتب العنوان في المتصفح\n3) الصق الروابط أو اختر ملف TXT / M3U واضغط إرسال",
                        "1) Put the phone on the same Wi-Fi\n2) Scan the code with the phone camera or type the address in its browser\n3) Paste links or choose a TXT / M3U file and press Send"),
                        color = Palette.Text2, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    qr?.let {
                        androidx.compose.foundation.Image(it.asImageBitmap(), null,
                            modifier = Modifier.size(220.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(6.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(url ?: "…", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Palette.Gold)
                    Spacer(Modifier.height(8.dp))
                    Text(if (received == 0) L.t("⏳ بانتظار الإرسال من الموبايل…", "⏳ Waiting for the phone…")
                        else L.t("📩 وصلت $received رسالة", "📩 $received received"),
                        color = if (received == 0) Palette.Text2 else Palette.Accent)
                    if (lastResult.isNotBlank()) {
                        // the real outcome: added / already saved / not understood
                        Text(lastResult, fontWeight = FontWeight.Bold,
                            color = if (lastResult.contains("إضافة") || lastResult.contains("Added")) Palette.Accent else Palette.Gold)
                        Text(lastText, fontSize = 11.sp, color = Palette.Text2)
                    }
                    Text(L.t("يعمل فقط أثناء فتح هذه النافذة، وبرمز خاص لكل مرة.", "Works only while this window is open, with a new code each time."),
                        color = Palette.Text2, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.receiveOpen = false }) { Text(L.t("إغلاق", "Close")) } },
    )
}

private fun qrBitmap(text: String, size: Int): android.graphics.Bitmap? = runCatching {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888)
}.getOrNull()

/** Picks a TXT / M3U / M3U8 file (device, memory card or USB) and adds what it contains. */
@Composable
fun ImportFileButton(vm: MainViewModel, mac: String = "", modern: Boolean = false) {
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = runCatching {
                ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: (uri.lastPathSegment?.substringAfterLast('/') ?: "playlist")
            vm.importFile(uri, name, mac)
        }
    }
    val types = arrayOf("text/plain", "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl", "application/octet-stream", "*/*")
    if (modern) GlowButton(L.t("استيراد ملف TXT / M3U", "Import TXT / M3U file"), Icons.Filled.Description, Glow.Blue, chevron = true) { runCatching { picker.launch(types) } }
    else NButton(L.t("📄 استيراد ملف TXT / M3U", "📄 Import TXT / M3U file")) { runCatching { picker.launch(types) } }
}

/** Paste one or many links: Xtream, portal + MAC, M3U — each line becomes a server. */
@Composable
fun QuickAddDialog(vm: MainViewModel) {
    var text by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = { vm.quickAddOpen = false },
        title = { Text(L.t("⚡ إضافة سريعة", "⚡ Quick add")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(L.t("الصق رابطاً أو أكثر (كل سطر سيرفر):", "Paste one or more links (one server per line):"), color = Palette.Text2, fontSize = 12.sp)
                Text("• http://host:port/get.php?username=…&password=…\n• http://host:port  user  pass\n• http://portal.host/c/  00:1A:79:xx:xx:xx\n• http://…/list.m3u\n• MBC 1, http://…/mbc1.m3u8   (" + L.t("قناة", "channel") + ")\n• #EXTM3U … (" + L.t("محتوى قائمة كامل", "full playlist text") + ")",
                    color = Palette.Text2, fontSize = 11.sp, modifier = Modifier.padding(vertical = 6.dp))
                Field(L.t("الروابط", "Links"), text, Modifier.fillMaxWidth().heightIn(min = 120.dp), singleLine = false) { text = it }
                Spacer(Modifier.height(6.dp))
                if (!adminHidden()) {   // device data (MAC): mode A only
                    Field(L.t("MAC للبورتالات (اختياري)", "MAC for portals (optional)"), mac, Modifier.fillMaxWidth(), placeholder = "00:1A:79:…") { mac = it }
                    Spacer(Modifier.height(6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NButton(L.t("📋 لصق من الحافظة", "📋 Paste from clipboard")) {
                        val c = clip.getText()?.text.orEmpty()
                        if (c.isNotBlank()) text = if (text.isBlank()) c else text + "\n" + c
                    }
                    ImportFileButton(vm, mac)
                }
            }
        },
        confirmButton = {
            NButton(L.t("إضافة", "Add"), Icons.Filled.Add, primary = true, enabled = text.isNotBlank()) {
                if (vm.quickAdd(text, mac) > 0) vm.quickAddOpen = false
            }
        },
        dismissButton = { TextButton(onClick = { vm.quickAddOpen = false }) { Text(L.t("إغلاق", "Close")) } },
    )
}

/** Server details ready for TiviMate, Kodi (PVR IPTV Simple), IPTV Smarters, OTT Navigator… */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ExportDialog(vm: MainViewModel, p: Profile) {
    val ctx = LocalContext.current
    val text = remember(p) { vm.exportText(p) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val close = { vm.exportProfile = null }
    fun open(pkg: String, name: String) {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) vm.toast = L.t("$name غير مثبت على هذا الجهاز", "$name is not installed on this device")
        else { clip.setText(androidx.compose.ui.text.AnnotatedString(text)); ctx.startActivity(i); vm.toast = L.t("نُسخت البيانات — الصقها في $name", "Details copied — paste them in $name") }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(L.t("📤 تصدير: ", "📤 Export: ") + p.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(L.t("استخدم هذه البيانات في TiviMate أو Kodi (إضافة PVR IPTV Simple Client) أو IPTV Smarters أو OTT Navigator:",
                    "Use these details in TiviMate, Kodi (PVR IPTV Simple Client add-on), IPTV Smarters or OTT Navigator:"),
                    color = Palette.Text2, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(text, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Surface2).padding(10.dp))
                }
                Text(L.t("⚠ هذه بيانات اشتراكك — لا تشاركها مع أحد.", "⚠ These are your subscription details — keep them private."),
                    color = Palette.Gold, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    NButton(L.t("📋 نسخ", "📋 Copy"), primary = true) { clip.setText(androidx.compose.ui.text.AnnotatedString(text)); vm.toast = L.t("تم النسخ", "Copied") }
                    NButton(L.t("↗ مشاركة", "↗ Share")) {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                        runCatching { ctx.startActivity(Intent.createChooser(send, p.displayName())) }
                    }
                    NButton("TiviMate") { open("ar.tvplayer.tv", "TiviMate") }
                    NButton("Kodi") { open("org.xbmc.kodi", "Kodi") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = close) { Text(L.t("إغلاق", "Close")) } },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ProfilesScreen(vm: MainViewModel) {
    val profiles by ProfileStore.profiles.collectAsState()
    var confirmDelete by remember { mutableStateOf<Profile?>(null) }
    var showFree by remember { mutableStateOf(false) }
    val hide = adminHidden()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(20_000); now = System.currentTimeMillis() } }

    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF050B22), Color(0xFF0A1A4A), Color(0xFF050B22))))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        ModernHeader(now, L.t("اشتراكاتك — اختر اشتراكاً لتسجيل الدخول", "Your subscriptions – pick one to log in"))
        Spacer(Modifier.height(10.dp))
        // Buttons wrap onto several lines so every one is visible on phones in portrait.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!hide) GlowButton(L.t("إضافة اشتراك", "Add subscription"), Icons.Filled.Add, Glow.Gold, textColor = Color(0xFF1A1300), chevron = true) { vm.push(Screen.Edit(null)) }
            GlowButton(L.t("إضافة سريعة (لصق روابط)", "Quick add (paste links)"), Icons.Filled.Bolt, Glow.Gold, textColor = Color(0xFF1A1300), chevron = true) { vm.quickAddOpen = true }
            ImportFileButton(vm, modern = true)
            GlowButton(L.t("استقبال من الموبايل", "Receive from phone"), Icons.Filled.PhonelinkRing, Glow.Blue, chevron = true) { vm.receiveOpen = true }
            GlowButton(L.t("تقرير الطبيب", "Doctor report"), Icons.Filled.HealthAndSafety, Glow.Blue, chevron = true) { vm.push(Screen.Doctor) }
            val exitCtx = LocalContext.current
            GlowButton(L.t("خروج", "Exit"), Icons.Filled.ExitToApp, Glow.Red) { exitApp(vm, exitCtx) }
            val prog = vm.serversProgress
            if (prog == null) GlowButton(L.t("فحص السيرفرات", "Check servers"), Icons.Filled.NetworkCheck, Glow.Blue) { vm.checkServers() }
            else GlowButton(L.t("⏹ إيقاف الفحص ${prog.first}/${prog.second}", "⏹ Stop check ${prog.first}/${prog.second}"), null, Glow.Red) { vm.cancelServersCheck() }
            val dead = vm.deadServers()
            if (dead.isNotEmpty()) GlowButton(L.t("حذف المتوقفة (${dead.size})", "Delete dead (${dead.size})"), Icons.Filled.Delete, Glow.Red) { vm.confirmDeleteDead = true }
            if (vm.isAllServers)
                GlowButton(L.t("إيقاف كل السيرفرات", "Stop all servers"), Icons.Filled.Stop, Glow.Red) { vm.stopAllServers() }
            else if (ProfileStore.profiles.collectAsState().value.size > 1)
                GlowButton(L.t("كل السيرفرات معاً", "All servers together"), Icons.Filled.Dns, Glow.Blue, chevron = true) { vm.connectAllServers() }
            val fileCtx = LocalContext.current
            val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    val name = runCatching {
                        fileCtx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull() ?: (uri.lastPathSegment ?: "video")
                    vm.playLocal(fileCtx, uri, name)
                }
            }
            GlowButton(L.t("تشغيل ملف (الجهاز / USB)", "Play a file (device / USB)"), Icons.Filled.PlayArrow, Glow.Purple) {
                runCatching { pickFile.launch(arrayOf("video/*", "audio/*", "application/octet-stream", "*/*")) }
            }
            GlowButton(L.t("صوري وفيديوهاتي", "My photos & videos"), Icons.Filled.PhotoLibrary, Glow.Purple) { vm.push(Screen.Gallery) }
            val capCtx = LocalContext.current
            var capMenu by remember { mutableStateOf(false) }
            // screen capture: mode A only (a video still running can always be stopped)
            if (!hide || com.newlife.tv.record.ScreenCapture.recording)
            GlowButton(if (com.newlife.tv.record.ScreenCapture.recording) L.t("⏹ إيقاف تسجيل الشاشة", "⏹ Stop screen video") else L.t("📸 تصوير الشاشة", "📸 Screen capture"),
                null, Glow.Purple) {
                if (com.newlife.tv.record.ScreenCapture.recording) com.newlife.tv.record.ScreenCapture.stop(capCtx) else capMenu = true
            }
            if (capMenu && !hide) AlertDialog(
                onDismissRequest = { capMenu = false },
                title = { Text(L.t("📸 تصوير الشاشة", "📸 Screen capture")) },
                text = { Text(L.t("بعد الاختيار يسألك أندرويد عن الإذن. اللقطات في Pictures/NewLifeTV والفيديو في Movies/NewLifeTV، وتظهر في «صوري وفيديوهاتي».",
                    "Android asks for permission after you choose. Pictures go to Pictures/NewLifeTV, videos to Movies/NewLifeTV — also shown in \"My photos & videos\".")) },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NButton(L.t("📸 صورة", "📸 Picture"), primary = true) { capMenu = false; com.newlife.tv.record.ScreenCapture.start(capCtx, com.newlife.tv.record.ScreenCapture.SHOT) }
                        NButton(L.t("⏺ فيديو", "⏺ Video")) { capMenu = false; com.newlife.tv.record.ScreenCapture.start(capCtx, com.newlife.tv.record.ScreenCapture.RECORD) }
                    }
                },
                dismissButton = { TextButton(onClick = { capMenu = false }) { Text(L.t("إلغاء", "Cancel")) } },
            )
            GlowButton(L.t("باقات مجانية", "Free packages"), Icons.Filled.Add, Glow.Green) { showFree = true }
            if (!hide) BackupButtons(vm)
            GlowButton(L.t("الإعدادات", "Settings"), Icons.Filled.Settings, Glow.Blue) { vm.push(Screen.Settings) }
            val mvCtx = LocalContext.current
            GlowButton(L.t("شاشات متعددة", "Multi-view"), Icons.Filled.GridView, Glow.Blue) { vm.openMultiView(mvCtx) }
            GlowButton(L.t("استرخاء", "Relax"), Icons.Filled.Spa, Glow.Green) { vm.push(Screen.Relax(sleep = false)) }
            GlowButton(L.t("النوم العميق", "Deep sleep"), Icons.Filled.Bedtime, Glow.Night) { vm.push(Screen.Relax(sleep = true)) }
            GlowButton(if (hide) "B" else "A", Icons.Filled.AdminPanelSettings, Glow.Night) { vm.toggleAdminMode() }
            GlowButton(if (L.arabic) "English" else "عربي", Icons.Filled.Language, Glow.Night) { ProfileStore.updateSettings { it.copy(arabic = !it.arabic) } }
        }
        Spacer(Modifier.height(12.dp))

        if (vm.connecting) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Surface).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(12.dp))
                Text(L.t("جارٍ الاتصال بـ ", "Connecting to ") + vm.connectingName + " …", Modifier.weight(1f))
                NButton(L.t("إلغاء", "Cancel"), Icons.Filled.Close, danger = true) { vm.cancelConnect() }
            }
            Spacer(Modifier.height(8.dp))
        }
        vm.error?.let {
            Text("⚠ $it", color = Palette.Danger, modifier = Modifier.padding(vertical = 6.dp))
        }

        if (profiles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(L.t("لا توجد اشتراكات بعد", "No subscriptions yet"), fontSize = 20.sp)
                    Text(
                        L.t("أضف بورتال MAG (رابط + MAC) أو حساب Xtream أو رابط M3U", "Add a MAG portal (URL + MAC), an Xtream account or an M3U link"),
                        color = Palette.Text2,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!hide) NButton(L.t("إضافة اشتراك", "Add subscription"), Icons.Filled.Add, primary = true) { vm.push(Screen.Edit(null)) }
                        NButton(L.t("⚡ إضافة سريعة", "⚡ Quick add"), primary = hide) { vm.quickAddOpen = true }
                        ImportFileButton(vm)
                        NButton(L.t("باقات مجانية", "Free packages"), Icons.Filled.Add) { showFree = true }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(L.t("أعدت تثبيت البرنامج أو غيّرت الجهاز؟ سيرفراتك محفوظة في: Download/NewLifeTV/newlife_servers.nltv",
                        "Reinstalled or changed device? Your servers are saved in: Download/NewLifeTV/newlife_servers.nltv"),
                        color = Palette.Gold, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    RestoreSavedButton(vm)
                }
            }
        } else {
            StarTitle(L.t("اشتراكاتي", "My Subscriptions"))
            val sorted = profiles.sortedByDescending { it.lastUsed }
            LazyVerticalGrid(GridCells.Adaptive(420.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(sorted.size) { i ->
                    val p = sorted[i]
                    ModernProfileCard(p, i, vm, hide, onDelete = { confirmDelete = p }) {
                        if (!hide) {
                            GlowButton(L.t("نسخ", "Duplicate"), Icons.Filled.ContentCopy, Glow.Night, small = true) {
                                ProfileStore.saveProfile(p.copy(id = java.util.UUID.randomUUID().toString(), nickname = p.displayName() + " (2)", lastUsed = 0))
                            }
                            if (p.type != ProfileType.ARCHIVE) GlowButton(L.t("تصدير", "Export"), Icons.Filled.Share, Glow.Night, small = true) { vm.exportProfile = p }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ModernBottomBar(vm)
    }

    if (showFree) FreePackagesDialog(vm) { showFree = false }
    if (vm.quickAddOpen) QuickAddDialog(vm)
    if (vm.receiveOpen) ReceiveDialog(vm)
    vm.simpleEdit?.let { SimpleEditDialog(vm, it) }
    if (vm.confirmDeleteDead) {
        val dead = vm.deadServers()
        AlertDialog(
            onDismissRequest = { vm.confirmDeleteDead = false },
            title = { Text(L.t("حذف السيرفرات المتوقفة؟", "Delete dead servers?")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(L.t("سيتم حذف هذه السيرفرات (لا تعمل أو منتهية):", "These servers will be deleted (down or expired):"), color = Palette.Text2)
                    dead.forEach { p -> Text("• " + p.displayName() + "  —  " + (vm.serverStatus[p.id]?.message ?: ""), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                    Text(L.t("تبقى في النسخة الاحتياطية القديمة حتى تحفظ نسخة جديدة.", "Older backup files still contain them."), color = Palette.Text2, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = { TextButton(onClick = { vm.confirmDeleteDead = false; vm.deleteServers(dead) }) { Text(L.t("حذف ${dead.size}", "Delete ${dead.size}"), color = Palette.Danger) } },
            dismissButton = { TextButton(onClick = { vm.confirmDeleteDead = false }) { Text(L.t("إلغاء", "Cancel")) } },
        )
    }
    vm.exportProfile?.let { ExportDialog(vm, it) }

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(L.t("حذف الاشتراك؟", "Delete subscription?")) },
            text = { Text(p.displayName()) },
            confirmButton = { TextButton(onClick = { ProfileStore.deleteProfile(p.id); com.newlife.tv.net.ProviderPool.remove(p.id); confirmDelete = null }) { Text(L.t("حذف", "Delete"), color = Palette.Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(L.t("إلغاء", "Cancel")) } },
        )
    }
}

@Composable
private fun ProfileCard(p: Profile, vm: MainViewModel, onDelete: () -> Unit) {
    val hideId = adminHidden()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.displayName(), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Badge(typeLabel(p.type), if (p.type == ProfileType.STALKER) Palette.Gold else Palette.Accent)
        }
        Spacer(Modifier.height(4.dp))
        Text(p.portalUrl, color = Palette.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val detail = when (p.type) {
            ProfileType.STALKER -> if (hideId) "" else "MAC: ${p.mac}" + if (p.username.isNotBlank()) "  •  ${p.username}" else ""
            ProfileType.XTREAM -> L.t("المستخدم: ", "User: ") + p.username
            ProfileType.M3U -> if (p.epgUrl.isNotBlank()) "EPG ✓" else ""
            ProfileType.ARCHIVE -> "Internet Archive • " + L.t("ملكية عامة", "public domain")
        }
        if (detail.isNotBlank()) Text(detail, color = Palette.Text2, fontSize = 12.sp, maxLines = 1)
        val knownExpiry = vm.serverStatus[p.id]?.expiry?.takeIf { it.isNotBlank() } ?: com.newlife.tv.data.ProfileStore.nameFor("expiry|" + p.id)
        if (knownExpiry != null) Text(L.t("📅 ينتهي الاشتراك: ", "📅 Subscription ends: ") + knownExpiry, color = Palette.Gold, fontSize = 13.sp, maxLines = 1)
        vm.serverStatus[p.id]?.let { st ->
            Text(st.message,
                color = if (st.ok) Palette.Accent else Palette.Danger, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NButton(L.t("تسجيل الدخول", "Log in"), Icons.Filled.Login, primary = true, enabled = !vm.connecting) { vm.connect(p) }
            if (!hideId) {
                NButton(L.t("تعديل", "Edit"), Icons.Filled.Edit) { vm.push(Screen.Edit(p)) }
                NButton(L.t("نسخ", "Duplicate"), Icons.Filled.ContentCopy) {
                    ProfileStore.saveProfile(p.copy(id = java.util.UUID.randomUUID().toString(), nickname = p.displayName() + " (2)", lastUsed = 0))
                }
                if (p.type != ProfileType.ARCHIVE) NButton(L.t("📤 تصدير (TiviMate / Kodi)", "📤 Export (TiviMate / Kodi)")) { vm.exportProfile = p }
                NButton(L.t("حذف", "Delete"), Icons.Filled.Delete, danger = true) { onDelete() }
            } else {
                // hidden mode (B): name, address and login can still be changed; device data stays hidden
                NButton(L.t("✏ تعديل الاسم والبيانات", "✏ Edit name & details"), Icons.Filled.Edit) { vm.simpleEdit = p }
                NButton(L.t("حذف", "Delete"), Icons.Filled.Delete, danger = true) { onDelete() }
            }
        }
    }
}

// ============================================================================ editor

@Composable
fun ProfileEditor(vm: MainViewModel, initial: Profile?) {
    val ctx = LocalContext.current
    var p by remember(initial) { mutableStateOf(initial ?: Profile()) }
    var showLogin by remember(initial) { mutableStateOf(initial?.username?.isNotBlank() == true) }
    val macOk = p.type != ProfileType.STALKER || DeviceIdentity.isValidMac(DeviceIdentity.normalizeMac(p.mac))

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        p = p.copy(portalUrl = uri.toString())
    }

    fun finalProfile(): Profile? {
        var out = p.copy(portalUrl = p.portalUrl.trim(), nickname = p.nickname.trim())
        if (out.portalUrl.isBlank()) { vm.toast = L.t("أدخل عنوان البورتال / الرابط", "Enter the portal URL"); return null }
        if (out.type == ProfileType.STALKER) {
            if (!macOk) { vm.toast = L.t("عنوان MAC غير صالح (مثال 00:1A:79:12:34:56)", "Invalid MAC (e.g. 00:1A:79:12:34:56)"); return null }
            out = DeviceIdentity.derive(out, overwrite = false)
        }
        if (out.type == ProfileType.XTREAM && out.username.isBlank() && !out.portalUrl.contains("username=")) {
            vm.toast = L.t("أدخل اسم المستخدم وكلمة المرور", "Enter username and password"); return null
        }
        if (!showLogin && out.type == ProfileType.STALKER) out = out.copy(username = "", password = "")
        return out
    }

    Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState())) {
        SectionTitle(if (initial == null) L.t("إضافة اشتراك جديد", "New subscription") else L.t("تعديل الاشتراك", "Edit subscription"))

        Text(L.t("نوع الاشتراك", "Subscription type"), color = Palette.Text2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileType.entries.filter { it != ProfileType.ARCHIVE }.forEach { t ->
                FilterChip(
                    selected = p.type == t,
                    onClick = {
                        p = p.copy(
                            type = t,
                            userAgent = if (t == ProfileType.STALKER) p.userAgent.ifBlank { DeviceIdentity.DEFAULT_STB_UA } else p.userAgent,
                        )
                    },
                    label = { Text(typeLabel(t)) },
                    modifier = Modifier.focusRing(RoundedCornerShape(8.dp)),
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        val wide = Modifier.fillMaxWidth()
        Field(L.t("اسم البورتال (Portal nickname)", "Portal nickname"), p.nickname, wide) { p = p.copy(nickname = it) }

        when (p.type) {
            ProfileType.STALKER -> {
                Field(L.t("رابط البورتال (Portal URL)", "Portal URL"), p.portalUrl, wide, keyboard = KeyboardType.Uri,
                    placeholder = "http://example.com:8080/c/") { p = p.copy(portalUrl = it) }

                SectionTitle(L.t("بيانات الجهاز", "Device identity"))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field("MAC ID", p.mac, Modifier.weight(1f), isError = !macOk && p.mac.isNotBlank(), placeholder = "00:1A:79:XX:XX:XX") {
                        p = p.copy(mac = it.uppercase())
                    }
                    Spacer(Modifier.width(8.dp))
                    NButton(L.t("MAC عشوائي", "Random MAC"), Icons.Filled.Shuffle) {
                        p = DeviceIdentity.derive(p.copy(mac = DeviceIdentity.randomMac()), overwrite = true)
                    }
                }
                Field("Serial Number (SN)", p.serial, wide) { p = p.copy(serial = it.trim()) }
                Field("Device ID 1", p.deviceId1, wide) { p = p.copy(deviceId1 = it.trim()) }
                Field("Device ID 2", p.deviceId2, wide) { p = p.copy(deviceId2 = it.trim()) }
                Field("Signature", p.signature, wide) { p = p.copy(signature = it.trim()) }
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NButton(L.t("توليد SN و IDs من الـMAC", "Generate SN & IDs from MAC"), Icons.Filled.AutoFixHigh, enabled = macOk) {
                        p = DeviceIdentity.derive(p, overwrite = true)
                    }
                    NButton(L.t("مسح الحقول", "Clear fields"), Icons.Filled.Refresh) {
                        p = p.copy(serial = "", deviceId1 = "", deviceId2 = "", signature = "")
                    }
                }
                Text(L.t("طراز الجهاز (STB model)", "STB model"), color = Palette.Text2)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeviceIdentity.STB_MODELS.forEach { m ->
                        FilterChip(selected = p.stbModel == m, onClick = { p = p.copy(stbModel = m) }, label = { Text(m) },
                            modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
                    }
                }
                Field(L.t("User Agent للبورتال", "Portal User-Agent"), p.userAgent, wide, singleLine = false) { p = p.copy(userAgent = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(L.t("المنطقة الزمنية", "Timezone"), p.timezone, Modifier.weight(1f)) { p = p.copy(timezone = it.trim()) }
                    Field(L.t("اللغة", "Language"), p.language, Modifier.width(140.dp)) { p = p.copy(language = it.trim()) }
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    FilterChip(selected = showLogin, onClick = { showLogin = !showLogin },
                        label = { Text(L.t("البورتال يطلب اسم مستخدم وكلمة مرور", "Portal requires login & password")) },
                        modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
                }
                if (showLogin) {
                    Field(L.t("اسم المستخدم", "Username"), p.username, wide) { p = p.copy(username = it.trim()) }
                    Field(L.t("كلمة المرور", "Password"), p.password, wide, password = true) { p = p.copy(password = it) }
                }
            }
            ProfileType.XTREAM -> {
                Field(L.t("رابط الخادم", "Server URL"), p.portalUrl, wide, keyboard = KeyboardType.Uri,
                    placeholder = "http://example.com:8080") { p = p.copy(portalUrl = it) }
                Field(L.t("اسم المستخدم", "Username"), p.username, wide) { p = p.copy(username = it.trim()) }
                Field(L.t("كلمة المرور", "Password"), p.password, wide, password = true) { p = p.copy(password = it) }
                Text(L.t("صيغة البث المباشر", "Live stream format"), color = Palette.Text2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ts" to "MPEG-TS (.ts)", "m3u8" to "HLS (.m3u8)").forEach { (v, label) ->
                        FilterChip(selected = p.outputFormat == v, onClick = { p = p.copy(outputFormat = v) }, label = { Text(label) },
                            modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
                    }
                }
            }
            ProfileType.ARCHIVE -> Text(
                L.t("هذا المصدر لا يحتاج إعدادات: أفلام ومسلسلات مجانية من Internet Archive.",
                    "This source needs no settings: free movies & series from the Internet Archive."),
                color = Palette.Text2,
            )
            ProfileType.M3U -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(L.t("رابط قائمة M3U أو ملف", "M3U URL or file"), p.portalUrl, Modifier.weight(1f), keyboard = KeyboardType.Uri,
                        placeholder = "http://example.com/playlist.m3u") { p = p.copy(portalUrl = it) }
                    Spacer(Modifier.width(8.dp))
                    NButton(L.t("اختيار ملف", "Pick file"), Icons.Filled.FolderOpen) { filePicker.launch(arrayOf("*/*")) }
                }
            }
        }

        SectionTitle(L.t("خيارات إضافية", "Extra options"))
        Field("Player User-Agent", p.playerUserAgent, wide, placeholder = L.t("فارغ = الافتراضي", "empty = default")) { p = p.copy(playerUserAgent = it) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("MAG" to DeviceIdentity.DEFAULT_STB_UA, "VLC" to "VLC/3.0.20 LibVLC/3.0.20", "okhttp" to "okhttp/4.12.0",
                "Chrome" to "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
                .forEach { (name, ua) ->
                    FilterChip(selected = p.playerUserAgent == ua, onClick = { p = p.copy(playerUserAgent = ua) }, label = { Text(name) },
                        modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
                }
        }
        Field(L.t("رابط دليل البرامج EPG (XMLTV) — اختياري", "EPG (XMLTV) URL — optional"), p.epgUrl, wide, keyboard = KeyboardType.Uri) { p = p.copy(epgUrl = it.trim()) }

        Spacer(Modifier.height(16.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NButton(L.t("حفظ وتسجيل الدخول", "Save & log in"), Icons.Filled.Login, primary = true) {
                finalProfile()?.let { ProfileStore.saveProfile(it); com.newlife.tv.net.ProviderPool.remove(it.id); vm.back(); vm.connect(it) }
            }
            NButton(L.t("حفظ", "Save"), Icons.Filled.Save) {
                finalProfile()?.let { ProfileStore.saveProfile(it); com.newlife.tv.net.ProviderPool.remove(it.id); vm.toast = L.t("تم الحفظ", "Saved"); vm.back() }
            }
            NButton(L.t("إلغاء", "Cancel"), Icons.Filled.Close) { vm.back() }
        }
        Spacer(Modifier.height(40.dp))
    }
}
