package com.newlife.tv.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newlife.tv.data.AppSettings
import com.newlife.tv.data.L
import com.newlife.tv.data.ProfileStore

/** Settings pages (left column) — the content shows only the chosen page. */
private val settingsPages = listOf(
    "⚙" to ("عام" to "General"),
    "🎬" to ("المشغل والقنوات" to "Player & channels"),
    "🎞" to ("الأفلام والمسلسلات" to "Movies & series"),
    "🎨" to ("المظهر" to "Appearance"),
    "👶" to ("الأطفال والسجل" to "Kids & history"),
    "🔒" to ("الرقابة الأبوية" to "Parental control"),
    "📡" to ("فحص القنوات" to "Channel check"),
    "💾" to ("النسخ والتحديث" to "Backup & update"),
    "ℹ" to ("حول البرنامج" to "About"),
)

@Composable
fun SettingsPage(vm: MainViewModel) {
    var page by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(20_000); now = System.currentTimeMillis() } }
    Column(
        Modifier.fillMaxSize()
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF050B22), Color(0xFF0A1A4A), Color(0xFF050B22))))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        SettingsHeader(now)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxSize()) {
            // ---- pages
            Column(
                Modifier.width(210.dp).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Color(0x330B1A47))
                    .verticalScroll(rememberScrollState()).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                settingsPages.forEachIndexed { i, (icon, names) ->
                    PageItem(icon, if (L.arabic) names.first else names.second, i == page) { page = i }
                }
                Spacer(Modifier.height(10.dp))
                GlowButton(L.t("رجوع", "Back"), Icons.Filled.ArrowBack, Glow.Night, small = true) { vm.back() }
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).fillMaxHeight()) { SettingsContent(vm, page) }
        }
    }
}

@Composable
private fun SettingsHeader(now: Long) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF0A1433), Color(0xFF11286B), Color(0xFF0A1433))))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppLogo(48.dp)
        Spacer(Modifier.width(10.dp))
        Text("NEW LIFE ", fontSize = 26.sp, fontWeight = FontWeight.Black, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
        Text("TV", fontSize = 26.sp, fontWeight = FontWeight.Black, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = Palette.Gold)
        Spacer(Modifier.weight(1f))
        Icon(Icons.Filled.Settings, null, tint = Color(0xFF60A5FA), modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(8.dp))
        Text(L.t("الإعدادات", "Settings"), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(14.dp))
        Box(Modifier.width(2.dp).height(42.dp).background(Palette.Gold))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(L.hm(now), fontSize = 24.sp, fontWeight = FontWeight.Black, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            Text(L.fullDate(now), fontSize = 11.sp)
        }
    }
}

@Composable
private fun PageItem(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) androidx.compose.ui.graphics.Brush.verticalGradient(Glow.Gold) else androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)))
            .border(if (focused) 3.dp else 0.dp, if (focused) Palette.Gold else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 20.sp)
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (selected) Color(0xFF1A1300) else Color.White, maxLines = 2)
    }
}

/** Emoji shown in the card of a setting (chosen from its title). */
private fun iconFor(title: String): String {
    val t = title.lowercase()
    return when {
        "language" in t || "اللغة" in t -> "🌐"
        "external" in t || "خارجي" in t -> "🧩"
        "4k" in t -> "🖥"
        "resolution" in t || "دقة" in t -> "📺"
        "hdr" in t -> "🌈"
        "player" in t || "مشغل" in t -> "🎬"
        "pause" in t || "⏸" in t -> "⏸"
        "longest" in t || "أطول" in t -> "⏳"
        "picture-in" in t || "صورة في" in t -> "🖼"
        "clock" in t || "الساعة" in t -> "🕐"
        "buffer" in t || "التخزين" in t -> "📦"
        "aspect" in t || "أبعاد" in t -> "📐"
        "resume" in t || "متابعة" in t -> "⏯"
        "movies and series" in t || "عرض الأفلام" in t -> "🎞"
        "zapping" in t || "تبديل" in t -> "⚡"
        "colour" in t || "لون" in t -> "🎨"
        "kids" in t || "الأطفال" in t -> "👶"
        "fingerprint" in t || "البصمة" in t -> "👆"
        "lock" in t || "قفل" in t -> "🔒"
        "dead" in t || "المتوقفة" in t -> "📡"
        "device" in t || "الجهاز" in t -> "📱"
        else -> "⚙"
    }
}

/** One setting = one glowing card: icon, title and pill choices (chosen = blue with ✓). Yellow frame while the remote is inside. */
@Composable
private fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, current: T, onPick: (T) -> Unit) {
    var inside by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape)
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF12307A), Color(0xFF0B1E55))))
            .border(if (inside) 3.dp else 1.dp, if (inside) Palette.Gold else Color(0x553B82F6), shape)
            .onFocusChanged { inside = it.hasFocus }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0x664FA3FF), Color.Transparent)))
            }
            Text(iconFor(title), fontSize = 30.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (value, label) -> ChoicePill(label, value == current) { onPick(value) } }
            }
        }
    }
}

@Composable
private fun ChoicePill(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.scale(if (focused) 1.06f else 1f).clip(shape)
            .background(if (selected) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF38BDF8), Color(0xFF1D4ED8)))
                        else androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x220B1A47), Color(0x220B1A47))))
            .border(if (focused) 3.dp else 1.5.dp, if (focused) Palette.Gold else Color(0xFF3B82F6), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Icon(Icons.Filled.CheckCircle, null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    }
}

@Composable
fun SettingsContent(vm: MainViewModel, page: Int? = null) {
    fun show(i: Int) = page == null || page == i
    val s by ProfileStore.settings.collectAsState()
    val pctx = androidx.compose.ui.platform.LocalContext.current
    fun update(t: (AppSettings) -> AppSettings) = ProfileStore.updateSettings(t)
    val yesNo = listOf(true to L.t("نعم", "Yes"), false to L.t("لا", "No"))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (show(0)) {
        DeviceSection(s, pctx) { t -> update(t) }
        ChoiceRow(L.t("اللغة / Language", "Language / اللغة"), listOf(true to "العربية", false to "English"), s.arabic) { v -> update { it.copy(arabic = v) } }
        }
        if (show(1)) {
        ChoiceRow(
            L.t("مشغل الفيديو", "Video player"),
            listOf(
                "auto" to L.t("تلقائي (ExoPlayer ثم VLC) — مستحسن", "Auto (ExoPlayer, then VLC) — recommended"),
                "vlc" to L.t("VLC (أقوى توافق مع القنوات)", "VLC (best IPTV compatibility)"),
                "exo" to "ExoPlayer",
                "external" to L.t("مشغل خارجي مثبت", "Installed external player"),
            ),
            if (s.externalPlayer) "external" else s.playerEngine,
        ) { v -> update { it.copy(playerEngine = v, externalPlayer = false) } }
        ChoiceRow(
            L.t("المشغل الخارجي المفضل", "Preferred external player"),
            remember { com.newlife.tv.player.ExternalPlayer.installed(pctx) },
            s.externalPackage,
        ) { v -> update { it.copy(externalPackage = v) } }
        Text(L.t("📺 ملف التلفزيون والجهاز: ", "📺 TV & box profile: ") + remember(s.tvMaxHeight, s.tvHdr) { com.newlife.tv.player.DeviceCaps.profileText(pctx) },
            fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        ChoiceRow(
            L.t("أقصى دقة للتلفزيون", "TV maximum resolution"),
            listOf(0 to L.t("تلقائي (من HDMI)", "Auto (from HDMI)"), 4320 to "8K", 2160 to "4K", 1080 to "Full HD", 720 to "HD"),
            s.tvMaxHeight,
        ) { v -> update { it.copy(tvMaxHeight = v) } }
        ChoiceRow(
            L.t("التلفزيون يدعم HDR", "TV supports HDR"),
            listOf("auto" to L.t("تلقائي", "Auto"), "yes" to L.t("نعم", "Yes"), "no" to L.t("لا", "No")),
            s.tvHdr,
        ) { v -> update { it.copy(tvHdr = v) } }
        ChoiceRow(
            L.t("قنوات وأفلام 4K / 8K تُفتح في", "4K / 8K channels and movies open in"),
            listOf(
                "internal" to L.t("مشغل البرنامج", "The app's player"),
                "external" to L.t("المشغل الخارجي المفضل (مثل Vimu)", "Preferred external player (e.g. Vimu)"),
            ),
            s.uhdPlayer,
        ) { v -> update { it.copy(uhdPlayer = v) } }
        ChoiceRow(L.t("⏸ إيقاف البث المباشر مؤقتاً والمتابعة من نفس اللحظة", "⏸ Pause live TV and continue from the same moment"), yesNo, s.timeshift) { v -> update { it.copy(timeshift = v) } }
        ChoiceRow(L.t("أطول مدة إيقاف محفوظة (دقيقة)", "Longest pause kept (minutes)"), listOf(15, 30, 60, 90, 120).map { it to "$it" }, s.timeshiftMinutes) { v -> update { it.copy(timeshiftMinutes = v) } }
        ChoiceRow(L.t("صورة في صورة تلقائياً عند الخروج", "Auto picture-in-picture on Home"), yesNo, s.autoPip) { v -> update { it.copy(autoPip = v) } }
        ChoiceRow(L.t("إظهار الساعة والتاريخ أثناء المشاهدة", "Show clock & date while watching"), yesNo, s.playerClock) { v -> update { it.copy(playerClock = v) } }
        ChoiceRow(L.t("حجم التخزين المؤقت (ثانية)", "Buffer size (seconds)"), listOf(3, 8, 15, 30, 60).map { it to "$it" }, s.bufferSeconds) { v -> update { it.copy(bufferSeconds = v) } }
        ChoiceRow(
            L.t("أبعاد الصورة الافتراضية", "Default aspect"),
            listOf(0 to L.t("ملاءمة", "Fit"), 1 to L.t("ملء الشاشة", "Stretch"), 2 to L.t("تكبير", "Zoom"), 3 to L.t("عرض كامل", "Fit width")),
            s.resizeMode,
        ) { v -> update { it.copy(resizeMode = v) } }
        ChoiceRow(L.t("تبديل القنوات السريع (تجهيز القناة التالية مسبقاً)", "Fast zapping (prepare next channel in advance)"), yesNo, s.fastZap) { v -> update { it.copy(fastZap = v) } }
        }
        if (show(2)) {
        ChoiceRow(L.t("متابعة الأفلام والحلقات من حيث توقفت", "Resume movies and episodes where you stopped"), yesNo, s.resumePlayback) { v -> update { it.copy(resumePlayback = v) } }
        ChoiceRow(L.t("عرض الأفلام والمسلسلات", "Show movies and series as"),
            listOf("posters" to L.t("🖼 أيقونات (صور)", "🖼 Icons (pictures)"), "names" to L.t("📃 أسماء", "📃 Names")), s.vodView) { v -> update { it.copy(vodView = v) } }
        }

        // ---------------- look ----------------
        if (show(3)) {
        SectionTitle(L.t("المظهر", "Appearance"), Modifier.padding(top = 16.dp))
        ChoiceRow(L.t("لون البرنامج", "App colours"), Themes.all.mapIndexed { i, t -> i to (if (L.arabic) t.ar else t.en) }, s.theme) { v -> update { it.copy(theme = v) } }
        }

        // ---------------- kids & history ----------------
        if (show(4)) {
        SectionTitle(L.t("وضع الأطفال والسجل", "Kids mode & history"), Modifier.padding(top = 16.dp))
        Text(L.t("وضع الأطفال يخفي مجموعات وقنوات الكبار، والخروج منه يحتاج الرقم السري.",
            "Kids mode hides adult groups and channels; leaving it needs the PIN."), color = Palette.Text2, fontSize = 12.sp)
        ChoiceRow(L.t("👶 وضع الأطفال", "👶 Kids mode"), yesNo, s.kidsMode) { v -> if (v != s.kidsMode) vm.setKidsMode(v) }
        val hist by ProfileStore.history.collectAsState()
        val rem by ProfileStore.reminders.collectAsState()
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NButton(L.t("مسح سجل المشاهدة", "Clear watch history") + " (${hist.size})") { ProfileStore.clearHistory(); vm.toast = L.t("تم المسح", "Cleared") }
        }
        if (rem.isNotEmpty()) {
            Text(L.t("⏰ التذكيرات", "⏰ Reminders"), color = Palette.Text2, modifier = Modifier.padding(top = 6.dp))
            rem.sortedBy { it.start }.forEach { r ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                    Text("${L.dateTime(r.start)}  •  ${r.channel.title}  •  ${r.title}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    NButton(L.t("إلغاء", "Cancel")) { vm.cancelReminder(r) }
                }
            }
        }

        }
        // ---------------- parental control ----------------
        if (show(5)) {
        SectionTitle(L.t("الرقابة الأبوية (Parental Control)", "Parental control"), Modifier.padding(top = 16.dp))
        Text(
            L.t("اضغط مطولاً على أي قناة أو مجموعة لقفلها أو إخفائها. القنوات والمجموعات المقفلة تحتاج الرقم السري لفتحها.",
                "Long-press any channel or group to lock or hide it. Locked items need the PIN to open."),
            color = Palette.Text2, fontSize = 12.sp,
        )
        var changePin by remember { mutableStateOf(false) }
        var hideDialog by remember { mutableStateOf(false) }
        var lockGroupsDialog by remember { mutableStateOf(false) }
        var lockChannelsDialog by remember { mutableStateOf(false) }
        val ctx2 = androidx.compose.ui.platform.LocalContext.current
        val bio = remember { biometricAvailable(ctx2) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NButton(L.t("تغيير الرقم السري", "Change PIN")) { changePin = true }
            NButton(L.t("إخفاء الباقات", "Hide groups")) {
                if (vm.activeProfile == null) vm.toast = L.t("سجّل الدخول إلى اشتراك أولاً", "Log in to a subscription first")
                else vm.requireParental(L.t("إخفاء الباقات", "Hide groups")) { hideDialog = true }
            }
            NButton(L.t("🔒 قفل القنوات", "🔒 Lock channels")) {
                if (vm.activeProfile == null) vm.toast = L.t("سجّل الدخول إلى اشتراك أولاً", "Log in to a subscription first")
                else vm.requireParental(L.t("قفل القنوات", "Lock channels")) { lockChannelsDialog = true }
            }
            NButton(L.t("🔒 قفل المجموعات", "🔒 Lock groups")) {
                if (vm.activeProfile == null) vm.toast = L.t("سجّل الدخول إلى اشتراك أولاً", "Log in to a subscription first")
                else vm.requireParental(L.t("قفل المجموعات", "Lock groups")) { lockGroupsDialog = true }
            }
            NButton(L.t("إلغاء كل الأقفال", "Remove all locks")) { vm.clearAllLocks() }
        }
        Text(L.t("مقفل: ", "Locked: ") + vm.parental.locked.size + "   •   " + L.t("مخفي: ", "Hidden: ") + vm.parental.hidden.size, color = Palette.Text2, fontSize = 12.sp)
        ChoiceRow(L.t("قفل البرنامج عند الفتح", "Lock the app at start"), yesNo, s.appLockEnabled) { v -> if (v != s.appLockEnabled) vm.setAppLock(v) }
        if (s.appLockEnabled) {
            if (bio) ChoiceRow(L.t("الفتح ببصمة الإصبع أو الوجه", "Unlock with fingerprint or face"), yesNo, s.biometricEnabled) { v -> update { it.copy(biometricEnabled = v) } }
            else Text(L.t("هذا الجهاز لا يدعم البصمة أو الوجه، سيُستخدم الرقم السري.", "No fingerprint/face on this device; the PIN will be used."), color = Palette.Text2, fontSize = 12.sp)
        }
        if (changePin) ChangePinDialog(vm) { changePin = false }
        if (hideDialog) HideCategoriesDialog(vm) { hideDialog = false }
        if (lockGroupsDialog) HideCategoriesDialog(vm, lockMode = true) { lockGroupsDialog = false }
        if (lockChannelsDialog) LockChannelsDialog(vm) { lockChannelsDialog = false }

        }
        // ---------------- channel check ----------------
        if (show(6)) {
        SectionTitle(L.t("فحص القنوات", "Channel check"), Modifier.padding(top = 16.dp))
        Text(L.t("زر \"فحص القنوات\" فوق قائمة القنوات يجرّب كل قنوات المجموعة. اختر ماذا يحدث للقنوات المتوقفة:",
            "The \"Check channels\" button above the channel list tests every channel of the group. Choose what happens to dead channels:"),
            color = Palette.Text2, fontSize = 12.sp)
        ChoiceRow(L.t("القنوات المتوقفة", "Dead channels"),
            listOf("mark" to L.t("تمييز ✅ / ❌", "Mark ✅ / ❌"), "hide" to L.t("إخفاء المتوقفة", "Hide dead ones")),
            s.deadChannelMode) { v -> vm.setDeadMode(v) }
        Text(L.t("نتائج الفحص محفوظة في الجهاز وتبقى بعد التحديث. لا تُمسح إلا بزر star unorganized.",
            "Check results are saved on the device and survive updates. Only star unorganized erases them."), color = Palette.Text2, fontSize = 12.sp)
        Row(Modifier.padding(vertical = 6.dp)) { NButton("star unorganized " + L.t("(كل السيرفرات)", "(all servers)"), danger = true) { vm.confirmUnorganize = "all" } }

        }
        if (show(7)) {
        if (!s.adminHidden) {
        VpnSection(vm)

        SectionTitle(L.t("النسخ الاحتياطي", "Backup"), Modifier.padding(top = 16.dp))
        Text(L.t("احفظ كل الاشتراكات (مع MAC والبيانات) والمفضلة في ملف، واسترجعها على جهاز آخر.",
            "Save all subscriptions (incl. MAC & device data) and favorites to a file and restore them on another device."), color = Palette.Text2)
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { BackupButtons(vm) }
        }
        SectionTitle(L.t("🔒 حماية السيرفرات", "🔒 Servers protection"), Modifier.padding(top = 16.dp))
        Text(L.t("كل سيرفر تضيفه يُحفظ تلقائياً بنسخة مشفّرة في: Download/NewLifeTV/newlife_servers.nltv — تبقى بعد حذف البرنامج أو إعادة تثبيته أو تحديث الجهاز، ويمكن نقلها لجهاز جديد. كما يحفظها أندرويد في نسخ Google الاحتياطية إن كانت مفعّلة.",
            "Every server you add is saved automatically (encrypted) in Download/NewLifeTV/newlife_servers.nltv — it stays after uninstalling, reinstalling or updating the device, and can be moved to a new device. Android's Google backup also keeps it when enabled."),
            color = Palette.Text2, fontSize = 12.sp)
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RestoreSavedButton(vm)
            NButton(L.t("💾 حفظ الآن", "💾 Save now")) { com.newlife.tv.data.BackupVault.schedule(); vm.toast = L.t("سيتم الحفظ خلال ثوانٍ ✓", "Saving in a few seconds ✓") }
        }

        SectionTitle(L.t("تحديث البرنامج", "App update"), Modifier.padding(top = 16.dp))
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Text(L.t("النسخة الحالية: ", "Current version: ") + com.newlife.tv.net.AppUpdater.currentVersionName(ctx), color = Palette.Text2)
        vm.update?.let { Text(L.t("متوفر: ", "Available: ") + it.name, color = Palette.Gold) }
        vm.updateProgress?.let { androidx.compose.material3.LinearProgressIndicator(progress = { it }, modifier = Modifier.padding(vertical = 6.dp)) }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NButton(L.t("التحقق من التحديثات", "Check for updates"), enabled = !vm.updateChecking) { vm.checkUpdate(silent = false) }
            if (vm.update != null) NButton(L.t("تحديث الآن", "Update now"), primary = true) { vm.downloadAndInstall(ctx) }
        }

        }
        if (show(8)) {
        SectionTitle(L.t("حول التطبيق", "About"), Modifier.padding(top = 16.dp))
        Text("NEW LIFE TV", fontSize = 16.sp)
        Text(
            L.t(
                "مشغل IPTV يدعم بورتالات MAG/Stalker و Xtream Codes وقوائم M3U. لا يحتوي التطبيق على أي قنوات أو محتوى؛ استخدمه فقط مع اشتراكات تملك حق استخدامها.",
                "IPTV player for MAG/Stalker portals, Xtream Codes and M3U playlists. The app ships with no channels or content; use it only with subscriptions you are entitled to.",
            ),
            color = Palette.Text2,
        )
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun UpdateDialog(vm: MainViewModel) {
    val r = vm.update ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (vm.updateProgress == null) vm.updateDialog = false },
        title = { Text(L.t("يتوفر تحديث جديد", "A new update is available")) },
        text = {
            Column {
                Text(r.name, color = Palette.Gold)
                Text(L.t("النسخة الحالية: ", "Current: ") + com.newlife.tv.net.AppUpdater.currentVersionName(ctx), color = Palette.Text2)
                if (r.size > 0) Text(L.t("الحجم: ", "Size: ") + L.size(r.size), color = Palette.Text2)
                if (r.notes.isNotBlank()) Text(r.notes.take(400), color = Palette.Text2, fontSize = 13.sp)
                vm.updateProgress?.let {
                    androidx.compose.material3.LinearProgressIndicator(progress = { it }, modifier = Modifier.padding(top = 10.dp))
                    Text("${(it * 100).toInt()}%", color = Palette.Text2)
                }
                Text(
                    L.t("سيتم التثبيت فوق النسخة الحالية مع الاحتفاظ بالاشتراكات والإعدادات.",
                        "It installs over the current version and keeps your subscriptions and settings."),
                    color = Palette.Text2, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            NButton(L.t("تحديث الآن", "Update now"), primary = true, enabled = vm.updateProgress == null) { vm.downloadAndInstall(ctx) }
        },
        dismissButton = {
            NButton(L.t("لاحقاً", "Later"), enabled = vm.updateProgress == null) { vm.updateDialog = false }
        },
    )
}


/** Device kind (phone / box / TV), what it can do, and one button for the best picture & sound. */
@Composable
private fun DeviceSection(s: AppSettings, ctx: android.content.Context, update: ((AppSettings) -> AppSettings) -> Unit) {
    val P = com.newlife.tv.player.DeviceProfile
    val detected = remember { P.detect(ctx) }
    val summary = remember(s.deviceMode, s.tvMaxHeight, s.tvHdr) { P.summary(ctx, s) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(14.dp)) {
        Text(L.t("🧠 الجهاز والتحسين التلقائي", "🧠 Device & auto optimization"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(summary, fontSize = 13.sp, color = Palette.Text2, modifier = Modifier.padding(top = 6.dp))
        ChoiceRow(
            L.t("نوع الجهاز", "Device kind"),
            listOf(
                "auto" to L.t("تلقائي: ", "Auto: ") + P.label(detected),
                P.MOBILE to P.label(P.MOBILE),
                P.BOX to P.label(P.BOX),
                P.TV to P.label(P.TV),
            ),
            s.deviceMode,
        ) { v -> update { it.copy(deviceMode = v) } }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NButton(L.t("⚡ أفضل صورة وصوت لهذا الجهاز", "⚡ Best picture & sound for this device"), primary = true) {
                update { cur -> P.optimal(ctx, cur, P.mode(ctx, cur)) }
                android.widget.Toast.makeText(ctx, L.t("✅ تم ضبط الإعدادات المثلى لهذا الجهاز", "✅ Best settings applied"), android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val yn = listOf(true to L.t("نعم", "Yes"), false to L.t("لا", "No"))
        ChoiceRow(L.t("4K / 8K بالمسار المباشر للصورة (Tunneling)", "4K / 8K through the direct video path (tunneling)"), yn, s.tunnelUhd) { v -> update { it.copy(tunnelUhd = v) } }
        ChoiceRow(L.t("تحويل خرج HDMI إلى دقة الفيديو (4K) أثناء التشغيل", "Switch HDMI output to the video resolution (4K)"), yn, s.autoFrameRate) { v -> update { it.copy(autoFrameRate = v) } }
        ChoiceRow(L.t("🎞 حركة سلسة (تردد الشاشة حسب الفيديو)", "🎞 Smooth motion (screen Hz from the video)"),
            listOf("match" to L.t("مطابقة الفيديو", "Match video"), "max" to L.t("أعلى تردد", "Highest Hz"), "off" to L.t("إيقاف", "Off")),
            s.motionMode) { v -> update { it.copy(motionMode = v) } }
        ChoiceRow(L.t("لمس الشاشة في المشغل (نقرتان للتقديم، سحب للصوت والإضاءة)", "Touch controls in the player"), yn, s.touchGestures) { v -> update { it.copy(touchGestures = v) } }
        ChoiceRow(L.t("فتح المشغلات الخارجية تلقائياً إذا لم تظهر الصورة", "Open external players by themselves when there is no picture"), yn, s.autoExternal) { v -> update { it.copy(autoExternal = v) } }
    }
}

/** First start: choose the device kind; the best settings are applied at once. */
/** The device question was answered and "remember" was ticked (kept apart from the settings backup). */
fun deviceSetupRemembered(ctx: android.content.Context): Boolean =
    ctx.getSharedPreferences("device_setup", android.content.Context.MODE_PRIVATE).getBoolean("done", false)

@Composable
fun DeviceSetupDialog() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val P = com.newlife.tv.player.DeviceProfile
    val detected = remember { P.detect(ctx) }
    var rememberChoice by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    fun choose(m: String) {
        ProfileStore.updateSettings { cur -> P.optimal(ctx, cur, m) }
        ctx.getSharedPreferences("device_setup", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("done", rememberChoice).putString("mode", m).apply()
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(L.t("👋 أهلاً بك في NEW LIFE TV", "👋 Welcome to NEW LIFE TV")) },
        text = {
            Column {
                Text(L.t("على أي جهاز تشغّل البرنامج؟ سيُضبط العرض والتحكم وأفضل صورة وصوت حسب جهازك.",
                    "Which device is this? Layout, controls and the best picture & sound will be set for it."))
                Text(L.t("اكتشفنا: ", "Detected: ") + P.label(detected), color = Palette.Accent, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(10.dp))
                listOf(
                    P.MOBILE to L.t("📱 موبايل / تابلت — لمس الشاشة", "📱 Phone / tablet — touch screen"),
                    P.BOX to L.t("📦 بوكس أندرويد — ريموت وأسهم", "📦 Android box — remote & arrows"),
                    P.TV to L.t("📺 تلفزيون أندرويد — ريموت التلفزيون", "📺 Android TV — TV remote"),
                ).forEach { (m, label) ->
                    NButton(label + if (m == detected) L.t("  ✓ مستحسن", "  ✓ recommended") else "", primary = m == detected,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) { choose(m) }
                }
                Row(Modifier.padding(top = 8.dp).focusRing(RoundedCornerShape(8.dp)).tvClick { rememberChoice = !rememberChoice }.padding(6.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = rememberChoice, onCheckedChange = { rememberChoice = it })
                    Text(L.t("تذكّر اختياري ولا تسألني مرة أخرى على هذا الجهاز", "Remember my choice and do not ask again on this device"))
                }
            }
        },
        confirmButton = {},
    )
}
