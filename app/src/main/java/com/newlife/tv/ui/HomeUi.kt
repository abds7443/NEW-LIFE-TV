package com.newlife.tv.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.newlife.tv.data.WatchItem
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.newlife.tv.data.ContentKind
import com.newlife.tv.data.DeviceIdentity
import com.newlife.tv.data.EpgProgram
import com.newlife.tv.data.L
import com.newlife.tv.data.MediaEntry
import com.newlife.tv.data.PlayRequest
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.data.ScheduledRecording
import com.newlife.tv.player.PlayerActivity
import com.newlife.tv.record.RecordingScheduler
import com.newlife.tv.record.RecordingService
import com.newlife.tv.record.RecordingStore
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PhotoLibrary
import java.io.File

private fun sectionIcon(s: Section): ImageVector = when (s) {
    Section.HOME -> Icons.Filled.Home
    Section.LIVE -> Icons.Filled.LiveTv
    Section.VOD -> Icons.Filled.Movie
    Section.SERIES -> Icons.Filled.VideoLibrary
    Section.GUIDE -> Icons.Filled.CalendarMonth
    Section.FAVORITES -> Icons.Filled.Favorite
    Section.SEARCH -> Icons.Filled.Search
    Section.RECORDINGS -> Icons.Filled.FiberManualRecord
    Section.SPEED -> Icons.Filled.Speed
    Section.ACCOUNT -> Icons.Filled.AccountCircle
    Section.SETTINGS -> Icons.Filled.Settings
}

private fun sectionLabel(s: Section): String = when (s) {
    Section.HOME -> L.t("الرئيسية", "Home")
    Section.LIVE -> L.t("البث المباشر", "Live TV")
    Section.VOD -> L.t("الأفلام", "Movies (VOD)")
    Section.SERIES -> L.t("المسلسلات", "TV Series")
    Section.GUIDE -> L.t("دليل البرامج", "TV Guide (EPG)")
    Section.FAVORITES -> L.t("المفضلة", "Favorites")
    Section.SEARCH -> L.t("بحث", "Search")
    Section.RECORDINGS -> L.t("التسجيلات", "Recordings")
    Section.SPEED -> L.t("اختبار السرعة", "Speed test")
    Section.ACCOUNT -> L.t("الحساب والاتصال", "Account & connection")
    Section.SETTINGS -> L.t("الإعدادات", "Settings")
}

// ============================================================================ home shell

/** True when the admin (service) mode hides edit menus and recordings. */
@Composable
fun adminHidden(): Boolean = ProfileStore.settings.collectAsState().value.adminHidden

/** true on wide screens (tablet / big TV): side columns; false on phones and small TVs: compact pickers. */
private val LocalWide = compositionLocalOf { true }
private val LocalRailCompact = compositionLocalOf { false }
private val LocalTwoColumns = compositionLocalOf { true }

@Composable
fun HomeScreen(vm: MainViewModel) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = System.currentTimeMillis() } }

    // BACK never leaves the server here: channels → groups → main menu (Exit / Log out / Switch to leave)
    androidx.activity.compose.BackHandler { vm.homeBack() }
    if (vm.switchOpen) SwitchServerDialog(vm)

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val railCompact = maxWidth < 700.dp
    val railWidth = if (railCompact) 68.dp else 210.dp
    val wide = maxWidth - railWidth >= 1000.dp
    // groups column + channels column side by side whenever there is room (TV boxes at 1280x720 too)
    val twoColumns = maxWidth - railWidth >= 560.dp
    vm.wideLayout = twoColumns
    CompositionLocalProvider(LocalWide provides wide, LocalRailCompact provides railCompact, LocalTwoColumns provides twoColumns) {
    Row(Modifier.fillMaxSize()) {
        // ---------------- navigation rail ----------------
        Column(
            Modifier.width(railWidth).fillMaxHeight().background(Palette.Surface)
                .onFocusChanged { if (it.hasFocus) vm.zone = "rail" }
                .verticalScroll(rememberScrollState()).padding(horizontal = if (railCompact) 4.dp else 8.dp, vertical = 4.dp)
        ) {
            if (!railCompact) {
                // small header at the very top: name, [server], time and date
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                    Text("NEW LIFE ", fontWeight = FontWeight.Black, fontSize = 15.sp)
                    Text("TV", fontWeight = FontWeight.Black, fontSize = 15.sp, color = Palette.Gold)
                }
                Text("[ " + (vm.activeProfile?.displayName() ?: "") + " ]", color = Palette.Text2, fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
                Text(L.hm(now), color = Palette.Gold, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp))
                Text(L.fullDate(now), color = Palette.Text2, fontSize = 10.sp, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp))
            } else Text("NL", fontWeight = FontWeight.Black, fontSize = 16.sp, color = Palette.Gold, modifier = Modifier.padding(6.dp))
            Spacer(Modifier.height(4.dp))
            val hideAdmin = adminHidden()
            Section.entries.filter { !(hideAdmin && it == Section.RECORDINGS) }.forEach { s ->
                RailItem(sectionIcon(s), sectionLabel(s), vm.section == s, requestOn = if (vm.section == s) vm.railFocus else 0) { vm.enterSection(s) }
            }
            Spacer(Modifier.height(10.dp))
            val railCtx = LocalContext.current
            RailItem(Icons.Filled.GridView, L.t("شاشات متعددة", "Multi-view"), false) { vm.openMultiView(railCtx) }
            if (vm.isAllServers)
                RailItem(Icons.Filled.Public, L.t("⏹ سيرفر واحد", "⏹ One server"), true) { vm.stopAllServers() }
            else if (ProfileStore.profiles.value.size > 1)
                RailItem(Icons.Filled.Public, L.t("كل السيرفرات", "All servers"), false) { vm.connectAllServers() }
            RailItem(Icons.Filled.Spa, L.t("استرخاء", "Relax"), false) { vm.push(Screen.Relax(sleep = false)) }
            RailItem(Icons.Filled.Bedtime, L.t("النوم العميق", "Deep sleep"), false) { vm.push(Screen.Relax(sleep = true)) }
            RailItem(Icons.Filled.PhotoLibrary, L.t("صوري وفيديوهاتي", "My photos & videos"), false) { vm.push(Screen.Gallery) }
            RailItem(Icons.Filled.Refresh, L.t("تحديث", "Refresh"), false) { vm.refresh() }
            RailItem(Icons.Filled.HealthAndSafety, L.t("🩺 تقرير الطبيب", "🩺 Doctor report"), false) { vm.push(Screen.Doctor) }
            RailItem(Icons.Filled.SwapHoriz, L.t("🔄 تبديل السيرفر (Switch)", "🔄 Switch server"), false) { vm.switchOpen = true }
            RailItem(Icons.Filled.Logout, L.t("تسجيل الخروج (Log out)", "Log out"), false) { vm.logout() }
            val exitCtx = LocalContext.current
            RailItem(Icons.Filled.PowerSettingsNew, L.t("⏻ خروج من البرنامج (Exit)", "⏻ Exit app"), false) { exitApp(vm, exitCtx) }
            RailItem(Icons.Filled.AdminPanelSettings, if (hideAdmin) "B" else "A", false) { vm.toggleAdminMode() }
        }

        // ---------------- content ----------------
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val expiry = vm.account?.fields?.firstOrNull { it.first == L.t("تاريخ الانتهاء", "Expiry") }?.second
                ?.substringBefore(' ')
            if (railCompact) {
                // narrow screens (phone portrait): two short lines instead of a tall squeezed column
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sectionLabel(vm.section), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(L.hm(now), fontSize = 18.sp, color = Palette.Text2, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(L.fullDate(now), fontSize = 11.sp, color = Palette.Text2, maxLines = 1, softWrap = false,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (expiry != null) Text(L.t("ينتهي ", "Exp. ") + expiry, fontSize = 11.sp, color = Palette.Gold, maxLines = 1, softWrap = false)
                    }
                }
            } else if (vm.section.kind == null || vm.section == Section.GUIDE) {
                // time and date are in the menu on the left now; the lists show their own column titles
                Text(sectionLabel(vm.section), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            if (vm.loading || vm.connecting) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.fillMaxSize()) {
                when (vm.section) {
                    Section.HOME -> HomeSection(vm)
                    Section.LIVE -> LiveSection(vm)
                    Section.VOD -> PosterSection(vm, ContentKind.VOD)
                    Section.SERIES -> PosterSection(vm, ContentKind.SERIES)
                    Section.GUIDE -> GuideSection(vm)
                    Section.FAVORITES -> FavoritesSection(vm)
                    Section.SEARCH -> SearchSection(vm)
                    Section.RECORDINGS -> RecordingsSection(vm)
                    Section.SPEED -> SpeedSection(vm)
                    Section.ACCOUNT -> AccountSection(vm)
                    Section.SETTINGS -> SettingsContent(vm)
                }
            }
        }
    }
    }
    }

    vm.vodDialog?.let { VodDialog(vm, it) }
    if (vm.betterChoices != null) BetterDialog(vm)
}

/** Closes the app completely (the only way out; BACK never quits). */
fun exitApp(vm: MainViewModel, ctx: android.content.Context) {
    vm.stopPreview()
    (ctx as? android.app.Activity)?.finishAffinity()
}

/** "Switch": connect to another saved server directly, without going back to the list. */
@Composable
private fun SwitchServerDialog(vm: MainViewModel) {
    val profiles by ProfileStore.profiles.collectAsState()
    AlertDialog(
        onDismissRequest = { vm.switchOpen = false },
        title = { Text(L.t("🔄 تبديل السيرفر", "🔄 Switch server")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(profiles) { p ->
                    val current = p.id == vm.activeProfile?.id
                    Text(
                        (if (current) "▶ " else "") + p.displayName(),
                        color = if (current) Palette.Accent else Color.White,
                        modifier = Modifier.fillMaxWidth().tvClick(selected = current) {
                            vm.switchOpen = false
                            if (!current) vm.connect(p)
                        }.padding(12.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.switchOpen = false }) { Text(L.t("إغلاق", "Close")) } },
    )
}

@Composable
private fun RailItem(icon: ImageVector, label: String, selected: Boolean, requestOn: Int = 0, onClick: () -> Unit) {
    val req = remember { androidx.compose.ui.focus.FocusRequester() }
    if (requestOn > 0) LaunchedEffect(requestOn) { delay(30); runCatching { req.requestFocus() } }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).focusRequester(req).tvClick(selected = selected, onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = if (selected) Palette.Sel else Palette.Text2, modifier = Modifier.size(22.dp))
        if (!LocalRailCompact.current) {
            Spacer(Modifier.width(10.dp))
            Text(label, color = if (selected) Palette.Sel else Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable
private fun CategoryColumn(vm: MainViewModel, kind: ContentKind) {
    val cats = vm.visibleCategories(kind)
    val sel = vm.selectedCat[kind]
    val navKey = vm.catsNavKey(kind)
    val state = rememberSavedList(vm, navKey)
    val nav = rememberListNav(vm, navKey, cats.size).also { it.list = state }
    Column(Modifier.width(if (LocalWide.current) 230.dp else 210.dp).fillMaxHeight().background(Palette.Surface.copy(alpha = 0.5f)).onFocusChanged { if (it.hasFocus) vm.zone = "cats" }) {
    Text(L.t("📂 أسماء المجموعات", "📂 Group names") + "  (${cats.size})", color = Palette.Gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
        maxLines = 1, modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp))
    ListNavBar(nav, state)
    LazyColumn(Modifier.weight(1f).padding(6.dp).then(nav.keys), state = state) {
        itemsIndexed(cats) { i, c ->
            Text(
                (if (vm.isCatLocked(kind, c.id)) "🔒 " else "") + vm.catTitle(kind, c),
                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)
                    .navItem(nav, i)
                    .tvClick(selected = c.id == sel, onLongClick = { vm.categoryMenu = kind to c }) { vm.openCategory(kind, c.id) }
                    .padding(horizontal = 10.dp, vertical = if (touchUi()) 10.dp else 6.dp),
                color = if (c.id == sel) Palette.Sel else Color.White,
                fontWeight = if (c.id == sel) FontWeight.Bold else FontWeight.Normal,
                maxLines = if (touchUi()) 2 else 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
            )
        }
    }
    }
}

/** Compact screens: one button showing the current group; it opens a searchable list of all groups. */
@Composable
private fun CategoryPicker(vm: MainViewModel, kind: ContentKind) {
    val cats = vm.visibleCategories(kind)
    val sel = vm.selectedCat[kind]
    var open by remember { mutableStateOf(false) }
    val current = cats.firstOrNull { it.id == sel }?.let { (if (vm.isCatLocked(kind, it.id)) "🔒 " else "") + vm.catTitle(kind, it) }
        ?: L.t("اختر مجموعة", "Choose a group")
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        NButton("📂  $current  ▾", modifier = Modifier.weight(1f, fill = false)) { open = true }
        Spacer(Modifier.width(8.dp))
        Text("${cats.size} " + L.t("مجموعة", "groups"), color = Palette.Text2, fontSize = 12.sp)
    }
    if (open) {
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(L.t("المجموعات", "Groups")) },
            text = {
                Column {
                    Field(L.t("بحث عن مجموعة", "Search groups"), q, Modifier.fillMaxWidth()) { q = it }
                    val shown = if (q.isBlank()) cats else cats.filter { it.title.contains(q.trim(), ignoreCase = true) }
                    // opens on the current group, with paging and Up/Down wrap-around
                    val dKey = "catsdlg|$kind"
                    val dState = remember { androidx.compose.foundation.lazy.LazyListState(shown.indexOfFirst { it.id == sel }.coerceAtLeast(0)) }
                    val dNav = rememberListNav(vm, dKey, shown.size).also { it.list = dState }
                    LaunchedEffect(Unit) { shown.indexOfFirst { it.id == sel }.takeIf { it >= 0 }?.let { vm.pendingFocus[dKey] = it } }
                    ListNavBar(dNav, dState)
                    LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 6.dp).then(dNav.keys), state = dState) {
                        itemsIndexed(shown) { i, c ->
                            Text(
                                (if (vm.isCatLocked(kind, c.id)) "🔒 " else "") + vm.catTitle(kind, c),
                                Modifier.fillMaxWidth().navItem(dNav, i).tvClick(selected = c.id == sel, onLongClick = { open = false; vm.categoryMenu = kind to c }) {
                                    open = false; vm.openCategory(kind, c.id)
                                }.padding(10.dp),
                                color = if (c.id == sel) Palette.Sel else Color.White,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) { Text(L.t("إغلاق", "Close")) } },
        )
    }
}

/** Groups as a side column on wide screens, or as a picker button on top on phones / small TVs. */
@Composable
private fun WithCategories(vm: MainViewModel, kind: ContentKind, content: @Composable () -> Unit) {
    if (LocalTwoColumns.current) {
        Row(Modifier.fillMaxSize()) {
            CategoryColumn(vm, kind)
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            CategoryPicker(vm, kind)
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = Palette.Text2) }
}

// ============================================================================ live

@Composable
private fun LiveSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val wide = LocalWide.current
    val all = if (vm.entriesKind == ContentKind.LIVE) vm.entries else emptyList()
    var q by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    val list = remember(all, q) { if (q.isBlank()) all else all.filter { it.title.contains(q.trim(), ignoreCase = true) } }
    WithCategories(vm, ContentKind.LIVE) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
            ListTools(vm, L.t("📺 أسماء القنوات", "📺 Channel names"), all.size, list.size, q, searchOpen, { searchOpen = !searchOpen; if (!searchOpen) q = "" }, { editOpen = true })
            if (searchOpen) QuickSearch(q, all.size, list.size) { q = it }
            if (vm.checkProgress != null) ChannelCheckBar(vm, list)
            if (editOpen) EditMenuDialog(vm, ContentKind.LIVE, list) { editOpen = false }
            // each group remembers its scroll position and focused channel
            val chKey = "ch|" + (vm.activeProfile?.id ?: "") + "|" + vm.selectedCat[ContentKind.LIVE] + if (q.isBlank()) "" else "|q"
            val chState = rememberSavedList(vm, chKey)
            val chNav = rememberListNav(vm, chKey, list.size).also {
                it.list = chState
                it.indexOfNumber = { n -> list.indexOfFirst { e -> e.number == n }.takeIf { i -> i >= 0 } ?: (n - 1).takeIf { i -> i in list.indices } }
            }
            // OK on a group → the focus jumps into its channels (where you were last time)
            // only a NEW request (OK on a group), not the old one when this screen opens from the main menu
            LaunchedEffect(vm.contentFocus, chKey) {
                if (vm.contentFocus > vm.contentFocusDone) { vm.contentFocusDone = vm.contentFocus; vm.pendingFocus[chKey] = (vm.focusIndex[chKey] ?: 0).coerceAtMost((list.size - 1).coerceAtLeast(0)) }
            }
            ListNavBar(chNav, chState)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (list.isEmpty() && !vm.loading) EmptyHint(L.t("لا توجد قنوات في هذه المجموعة", "No channels in this group"))
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp).onFocusChanged { if (it.hasFocus) vm.zone = "list" }.then(chNav.keys), state = chState) {
                    itemsIndexed(list) { i, e ->
                        // touch screens never "focus" a row, so load the now-playing info for visible rows
                        if (!wide) LaunchedEffect(e.id) { vm.loadEpg(e) }
                        val nowProg = vm.epg[e.id]?.firstOrNull { it.isNow }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                .navItem(chNav, i)
                                .tvClick(selected = vm.preview?.first?.id == e.id, onLongClick = { vm.itemMenu = e }, onFocus = { vm.focus(e) }) {
                                    // 1st OK = preview on the right, 2nd OK = full screen
                                    vm.channelOk(ctx, e, list, wide)
                                }
                                .padding(horizontal = 8.dp, vertical = if (touchUi()) 8.dp else 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (e.number > 0) "${e.number}" else "${i + 1}", color = Palette.Text2, fontSize = 12.sp,
                                maxLines = 1, softWrap = false, modifier = Modifier.width(if (wide) 44.dp else 30.dp))
                            Logo(e.logo, if (!touchUi()) 32.dp else if (wide) 44.dp else 38.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.title, maxLines = if (touchUi()) 2 else 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 15.sp,
                                    color = if (vm.preview?.first?.id == e.id) Palette.Sel else Color.White)
                                if (nowProg != null) Text(nowProg.title, color = Palette.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (e.catchupDays > 0) Icon(Icons.Filled.History, null, tint = Palette.Text2, modifier = Modifier.size(16.dp))
                            if (vm.isFav(e)) Icon(Icons.Filled.Favorite, null, tint = Palette.Gold, modifier = Modifier.size(16.dp))
                            if (vm.isChLocked(e)) LockBadge()
                            when (vm.healthOf(e)) {
                                true -> Text("✅", fontSize = 14.sp)
                                false -> Text("❌", fontSize = 14.sp)
                                null -> Unit
                            }
                            Icon(Icons.Filled.PlayArrow, null, tint = Palette.Text2, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
            }
            if (wide) ChannelPanel(vm, list)
        }
    }
}

/** "Check channels" button with progress, and the choice between marking or hiding dead channels. */
@Composable
private fun ChannelCheckBar(vm: MainViewModel, list: List<MediaEntry>) {
    val settings by ProfileStore.settings.collectAsState()
    val progress = vm.checkProgress
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (progress == null) {
            NButton(L.t("فحص القنوات", "Check channels"), Icons.Filled.NetworkCheck, enabled = list.isNotEmpty()) { vm.checkChannels(list) }
            if (vm.isOrganized()) NButton("star unorganized", Icons.Filled.Refresh) { vm.confirmUnorganize = "server" }
        } else {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("${progress.first} / ${progress.second}", color = Palette.Text2, fontSize = 13.sp)
            NButton(L.t("إيقاف", "Stop"), Icons.Filled.Stop, danger = true) { vm.stopCheck() }
        }
        FilterChip(selected = settings.deadChannelMode == "mark", onClick = { vm.setDeadMode("mark") },
            label = { Text(L.t("✅/❌ تمييز", "✅/❌ Mark")) }, modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
        FilterChip(selected = settings.deadChannelMode == "hide", onClick = { vm.setDeadMode("hide") },
            label = { Text(L.t("إخفاء المتوقفة", "Hide dead")) }, modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
    }
}

/** Confirmation for "star unorganized" (the saved check results are the only thing removed). */
@Composable
fun UnorganizeDialog(vm: MainViewModel) {
    val what = vm.confirmUnorganize ?: return
    val all = what == "all"
    val close = { vm.confirmUnorganize = null }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("star unorganized") },
        text = {
            Text(if (all) L.t("سيتم مسح نتائج فحص القنوات لكل السيرفرات، وستظهر كل القنوات المخفية. هل تريد المتابعة؟",
                "Check results of all servers will be erased and every hidden channel shown again. Continue?")
            else L.t("سيتم مسح نتائج فحص القنوات لهذا السيرفر (${vm.activeProfile?.displayName() ?: ""})، وستظهر القنوات المخفية لتفحصها من جديد. هل تريد المتابعة؟",
                "Check results of this server (${vm.activeProfile?.displayName() ?: ""}) will be erased and hidden channels shown again. Continue?"))
        },
        confirmButton = { NButton("star unorganized", danger = true) { close(); vm.clearHealth(everything = all) } },
        dismissButton = { NButton(L.t("إلغاء", "Cancel")) { close() } },
    )
}

/** Small search box above a channel / movie list (filters the current group). */
@Composable
private fun QuickSearch(q: String, total: Int, shown: Int, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.OutlinedTextField(
            value = q, onValueChange = onChange, singleLine = true,
            placeholder = { Text(L.t("🔍 بحث في المجموعة", "🔍 Search group"), maxLines = 1, color = Palette.Text2, fontSize = 14.sp) },
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, color = Color.White),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRing(RoundedCornerShape(6.dp)),
        )
        Spacer(Modifier.width(8.dp))
        Text(if (q.isBlank()) "$total" else "$shown / $total", color = Palette.Text2, fontSize = 12.sp)
    }
}

@Composable
private fun ChannelPanel(vm: MainViewModel, list: List<MediaEntry>) {
    val ctx = LocalContext.current
    val e = vm.focused
    Column(Modifier.width(340.dp).fillMaxHeight().background(Palette.Surface).padding(14.dp)) {
        vm.preview?.let { (pe, req) ->
            PreviewPlayer(req, pe.title)
            Spacer(Modifier.height(10.dp))
        }
        if (e == null || e.kind != ContentKind.LIVE) {
            Text(L.t("اختر قناة لعرض معلومات البرامج", "Focus a channel to see its programs"), color = Palette.Text2)
            Spacer(Modifier.height(8.dp))
            Text(L.t("تلميح: ضغطة مطولة = إضافة للمفضلة", "Tip: long-press = add to favorites"), color = Palette.Text2, fontSize = 12.sp)
        } else ChannelPanelBody(vm, e, list)
    }
}

@Composable
private fun ChannelPanelBody(vm: MainViewModel, e: MediaEntry, list: List<MediaEntry>) {
    val ctx = LocalContext.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(e.logo, 56.dp)
            Spacer(Modifier.width(10.dp))
            Text(e.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NButton(L.t("مشاهدة", "Watch"), Icons.Filled.PlayArrow, primary = true) { vm.play(ctx, e, list) }
            NButton(if (vm.isFav(e)) L.t("إزالة", "Unfav") else L.t("مفضلة", "Fav"),
                if (vm.isFav(e)) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder) { vm.toggleFav(e) }
            if (!adminHidden()) RecordNowButton(vm, e)
        }
        Spacer(Modifier.height(10.dp))
        val programs = vm.epg[e.id]
        when {
            programs == null -> CircularProgressIndicator(Modifier.size(24.dp))
            programs.isEmpty() -> Text(L.t("لا يوجد دليل برامج لهذه القناة", "No EPG for this channel"), color = Palette.Text2)
            else -> LazyColumn {
                items(programs.filter { !it.isPast }.take(12)) { p ->
                    Column(Modifier.padding(vertical = 5.dp)) {
                        Text("${L.hm(p.start)} - ${L.hm(p.end)}", color = if (p.isNow) Palette.Accent else Palette.Text2, fontSize = 12.sp)
                        Text(p.title, fontWeight = if (p.isNow) FontWeight.Bold else FontWeight.Normal, maxLines = 2)
                        if (p.isNow) {
                            LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp))
                            if (p.description.isNotBlank()) Text(p.description, color = Palette.Text2, fontSize = 12.sp, maxLines = 4)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordNowButton(vm: MainViewModel, e: MediaEntry) {
    var ask by remember { mutableStateOf(false) }
    NButton(L.t("تسجيل", "Record"), Icons.Filled.FiberManualRecord) { ask = true }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(L.t("تسجيل ${e.title}", "Record ${e.title}")) },
            text = {
                Column {
                    listOf(30, 60, 120, 180).forEach { m ->
                        TextButton(onClick = { vm.recordNow(e, m); ask = false }, modifier = Modifier.focusRing()) {
                            Text(if (m < 60) L.t("$m دقيقة", "$m minutes") else L.t("${m / 60} ساعة", "${m / 60} hour(s)"))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { ask = false }) { Text(L.t("إلغاء", "Cancel")) } },
        )
    }
}

// ============================================================================ VOD / Series grid

@Composable
private fun PosterSection(vm: MainViewModel, kind: ContentKind) {
    val all = if (vm.entriesKind == kind) vm.entries else emptyList()
    var q by remember(kind) { mutableStateOf("") }
    var searchOpen by remember(kind) { mutableStateOf(false) }
    var editOpen by remember(kind) { mutableStateOf(false) }
    val list = remember(all, q) { if (q.isBlank()) all else all.filter { it.title.contains(q.trim(), ignoreCase = true) } }
    WithCategories(vm, kind) {
        Column(Modifier.fillMaxSize()) {
            ListTools(vm, if (kind == ContentKind.SERIES) L.t("📺 أسماء المسلسلات", "📺 Series names") else L.t("🎬 أسماء الأفلام", "🎬 Movie names"),
                all.size, list.size, q, searchOpen, { searchOpen = !searchOpen; if (!searchOpen) q = "" }, { editOpen = true })
            if (searchOpen) QuickSearch(q, all.size, list.size) { q = it }
            if (editOpen) EditMenuDialog(vm, kind, list) { editOpen = false }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (list.isEmpty() && !vm.loading) EmptyHint(L.t("لا يوجد محتوى", "Nothing here"))
                PosterGrid(vm, list, kind.name + "|" + (vm.activeProfile?.id ?: "") + "|" + vm.selectedCat[kind] + if (q.isBlank()) "" else "|q")
            }
        }
    }
}

@Composable
private fun PosterGrid(vm: MainViewModel, list: List<MediaEntry>, key: String = "grid") {
    val gKey = "grid|$key"
    val gState = rememberSavedGrid(vm, gKey)
    val gNav = rememberListNav(vm, gKey, list.size).also { it.grid = gState }
    LaunchedEffect(vm.contentFocus, gKey, list.isNotEmpty()) {
        if (vm.contentFocus > vm.contentFocusDone && list.isNotEmpty()) { vm.contentFocusDone = vm.contentFocus; vm.pendingFocus[gKey] = (vm.focusIndex[gKey] ?: 0).coerceAtMost(list.size - 1) }
    }
    Column(Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) vm.zone = "list" }) {
    ListNavBar(gNav, grid = gState)
    val namesView = ProfileStore.settings.collectAsState().value.vodView == "names"
    val touch = touchUi()
    // box / TV: small posters (about 12 on the screen); "names" setting: one name per line
    LazyVerticalGrid(if (namesView) GridCells.Fixed(1) else GridCells.Adaptive(if (touch) 120.dp else 92.dp),
        Modifier.weight(1f).fillMaxWidth().padding(6.dp).then(gNav.keys), state = gState) {
        if (namesView) itemsIndexed(list) { i, e ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 1.dp).navItem(gNav, i).tvClick(onLongClick = { vm.itemMenu = e }, onFocus = { vm.editTarget = e }) {
                    if (e.kind == ContentKind.SERIES) vm.openSeries(e) else vm.vodDialog = e
                }.padding(horizontal = 8.dp, vertical = if (touch) 8.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${i + 1}", color = Palette.Text2, fontSize = 12.sp, modifier = Modifier.width(40.dp))
                Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, modifier = Modifier.weight(1f))
                if (e.year.isNotBlank()) Text(e.year, color = Palette.Text2, fontSize = 12.sp)
                if (e.rating.isNotBlank() && e.rating != "0") Text("  ★ " + e.rating.take(3), color = Palette.Gold, fontSize = 12.sp)
                if (vm.isFav(e)) Icon(Icons.Filled.Favorite, null, tint = Palette.Gold, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
        } else itemsIndexed(list) { i, e ->
            Column(
                Modifier.padding(5.dp).navItem(gNav, i, wrap = false).tvClick(onLongClick = { vm.itemMenu = e }, onFocus = { vm.editTarget = e }) {
                    if (e.kind == ContentKind.SERIES) vm.openSeries(e) else vm.vodDialog = e
                }.padding(3.dp)
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Palette.Surface2)) {
                    Icon(if (e.kind == ContentKind.SERIES) Icons.Filled.VideoLibrary else Icons.Filled.Movie, null,
                        tint = Palette.Text2, modifier = Modifier.align(Alignment.Center).size(36.dp))
                    if (e.logo.isNotBlank()) AsyncImage(e.logo, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    if (vm.isFav(e)) Icon(Icons.Filled.Favorite, null, tint = Palette.Gold, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp))
                    if (vm.isChLocked(e)) Box(Modifier.align(Alignment.TopStart).padding(4.dp)) { Badge("🔒", Palette.Gold) }
                    if (e.rating.isNotBlank() && e.rating != "0") Box(Modifier.align(Alignment.BottomStart).padding(4.dp)) { Badge("★ ${e.rating.take(3)}", Palette.Gold) }
                }
                Spacer(Modifier.height(2.dp))
                Text(e.title, maxLines = if (touch) 2 else 1, overflow = TextOverflow.Ellipsis, fontSize = if (touch) 13.sp else 11.sp)
            }
        }
    }
    }
}

@Composable
private fun VodDialog(vm: MainViewModel, e: MediaEntry) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.vodDialog = null },
        title = { Text(e.title) },
        text = {
            Row {
                if (e.logo.isNotBlank()) {
                    AsyncImage(e.logo, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(120.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val meta = listOfNotNull(e.year.takeIf { it.isNotBlank() }, e.rating.takeIf { it.isNotBlank() }?.let { "★ $it" }).joinToString("  •  ")
                    if (meta.isNotBlank()) Text(meta, color = Palette.Gold)
                    if (e.plot.isNotBlank()) Text(e.plot, color = Palette.Text2, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NButton(L.t("تشغيل", "Play"), Icons.Filled.PlayArrow, primary = true) { vm.vodDialog = null; vm.play(ctx, e) }
                NButton(if (vm.qualityRank(e) == -1) L.t("🔍 نسخة 4K / HD", "🔍 4K / HD version") else L.t("🔍 نسخ أخرى", "🔍 Other versions")) {
                    vm.vodDialog = null; vm.findBetter(e)
                }
                NButton(if (vm.isFav(e)) L.t("إزالة من المفضلة", "Unfavorite") else L.t("المفضلة", "Favorite"), Icons.Filled.Favorite) { vm.toggleFav(e) }
                if (!adminHidden()) NButton(L.t("تنزيل", "Download"), Icons.Filled.FiberManualRecord) { vm.recordNow(e, 600); vm.vodDialog = null }
            }
        },
        dismissButton = { TextButton(onClick = { vm.vodDialog = null }) { Text(L.t("إغلاق", "Close")) } },
    )
}

@Composable
fun SeriesScreen(vm: MainViewModel, e: MediaEntry) {
    val ctx = LocalContext.current
    var sel by remember(vm.seasons) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row {
            Box(Modifier.width(150.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Palette.Surface2)) {
                if (e.logo.isNotBlank()) AsyncImage(e.logo, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                val meta = listOfNotNull(e.year.takeIf { it.isNotBlank() }, e.rating.takeIf { it.isNotBlank() }?.let { "★ $it" }).joinToString("  •  ")
                if (meta.isNotBlank()) Text(meta, color = Palette.Gold)
                if (e.plot.isNotBlank()) Text(e.plot, color = Palette.Text2, maxLines = 5, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NButton(L.t("رجوع", "Back")) { vm.back() }
                    NButton(if (vm.isFav(e)) L.t("إزالة من المفضلة", "Unfavorite") else L.t("أضف للمفضلة", "Favorite"), Icons.Filled.Favorite) { vm.toggleFav(e) }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (vm.seasonsLoading) CircularProgressIndicator()
        val seasons = vm.seasons
        if (seasons.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(seasons) { i, s ->
                    FilterChip(selected = i == sel, onClick = { sel = i }, label = { Text(s.title) },
                        modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
                }
            }
            val season = seasons.getOrNull(sel) ?: seasons.first()
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                items(season.episodes) { ep ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp).tvClick { vm.playEpisode(ctx, e, season, ep) }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("E${ep.number}", color = Palette.Accent, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
                        if (ep.image.isNotBlank()) { Logo(ep.image, 64.dp, fallback = Icons.Filled.Movie); Spacer(Modifier.width(10.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(ep.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (ep.plot.isNotBlank()) Text(ep.plot, color = Palette.Text2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Filled.PlayArrow, null, tint = Palette.Text2)
                    }
                }
            }
        }
    }
}

// ============================================================================ EPG guide

@Composable
private fun GuideSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val list = if (vm.entriesKind == ContentKind.LIVE) vm.entries else emptyList()
    val wide = LocalWide.current
    WithCategories(vm, ContentKind.LIVE) {
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(if (wide) 290.dp else 230.dp).fillMaxHeight().padding(horizontal = 6.dp)) {
            items(list) { e ->
                val nowProg = vm.epg[e.id]?.firstOrNull { it.isNow }
                LaunchedEffect(e.id) { vm.loadEpg(e) }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp)
                        .tvClick(selected = vm.guideChannel?.id == e.id, onFocus = { vm.guideChannel = e }) { vm.guideChannel = e }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Logo(e.logo, 36.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        Text(nowProg?.title ?: "—", color = Palette.Text2, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        val ch = vm.guideChannel
        Column(Modifier.weight(1f).fillMaxHeight().background(Palette.Surface).padding(12.dp)) {
            if (ch == null) EmptyHint(L.t("اختر قناة لعرض جدول برامجها", "Pick a channel to see its schedule"))
            else GuidePrograms(vm, ch, list)
        }
    }
    }
}

@Composable
private fun GuidePrograms(vm: MainViewModel, ch: MediaEntry, list: List<MediaEntry>) {
    val ctx = LocalContext.current
    Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(ch.logo, 44.dp); Spacer(Modifier.width(10.dp))
                Text(ch.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                NButton(L.t("مشاهدة", "Watch"), Icons.Filled.PlayArrow, primary = true) { vm.play(ctx, ch, list) }
                Spacer(Modifier.width(6.dp))
                NButton(L.t("تحديث", "Reload"), Icons.Filled.Refresh) { vm.loadEpg(ch, force = true) }
            }
            val programs = vm.epg[ch.id]
            when {
                programs == null -> CircularProgressIndicator(Modifier.padding(16.dp))
                programs.isEmpty() -> EmptyHint(L.t("لا يوجد دليل برامج لهذه القناة", "No EPG for this channel"))
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    var lastDay = ""
                    programs.forEach { p ->
                        val day = L.day(p.start)
                        if (day != lastDay) {
                            lastDay = day
                            item { Text(day, color = Palette.Gold, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                        }
                        item { ProgramRow(vm, ch, p) }
                    }
                }
            }
    }
}

@Composable
private fun ProgramRow(vm: MainViewModel, ch: MediaEntry, p: EpgProgram) {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
            .background(if (p.isNow) Palette.Surface2 else Color.Transparent).padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${L.hm(p.start)} - ${L.hm(p.end)}", color = if (p.isNow) Palette.Accent else Palette.Text2, fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            if (p.isNow) Badge(L.t("يُعرض الآن", "ON NOW"))
            Spacer(Modifier.width(6.dp))
            Text("${(p.end - p.start) / 60000} " + L.t("د", "min"), color = Palette.Text2, fontSize = 11.sp)
        }
        Text(p.title, fontWeight = FontWeight.SemiBold)
        if (p.description.isNotBlank()) Text(p.description, color = Palette.Text2, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (p.isNow) LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        val canRecord = !adminHidden()
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                p.isNow -> {
                    NButton(L.t("مشاهدة", "Watch"), Icons.Filled.PlayArrow) { vm.play(ctx, ch) }
                    if (canRecord) NButton(L.t("تسجيل حتى النهاية", "Record to end"), Icons.Filled.FiberManualRecord) {
                        vm.recordNow(ch, (((p.end - System.currentTimeMillis()) / 60000).toInt() + 3).coerceAtLeast(5))
                    }
                    if (ch.catchupDays > 0) NButton(L.t("من البداية", "From start"), Icons.Filled.History) { vm.playCatchup(ctx, ch, p) }
                }
                p.isPast -> if (ch.catchupDays > 0) NButton(L.t("مشاهدة الإعادة", "Watch catch-up"), Icons.Filled.History) { vm.playCatchup(ctx, ch, p) }
                else -> {
                    val reminders by ProfileStore.reminders.collectAsState()
                    val has = remember(reminders, p) { vm.hasReminder(ch, p) }
                    if (has) Badge("⏰ " + L.t("تذكير مضبوط", "Reminder set"), Palette.Gold)
                    else NButton(L.t("ذكّرني", "Remind me"), Icons.Filled.Alarm) { vm.addReminder(ch, p) }
                    if (canRecord) NButton(L.t("جدولة تسجيل", "Schedule recording"), Icons.Filled.Schedule) { vm.scheduleRecording(ch, p) }
                }
            }
        }
    }
}

// ============================================================================ home page

/** Netflix-style home: continue watching, recent channels, favourites of all servers and samples of this server. */
@Composable
private fun HomeSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val history by ProfileStore.history.collectAsState()
    val favs by ProfileStore.favorites.collectAsState()
    val cont = remember(history) { vm.continueWatching(history) }
    val recent = remember(history) { vm.recentChannels(history) }
    val allFavs = remember(favs) { vm.allFavorites() }
    var menu by remember { mutableStateOf<WatchItem?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        if (vm.isAllServers) item {
            Text(L.t("🌐 وضع كل السيرفرات: المجموعات تظهر باسم سيرفرها، والمفضلة والتنقل يشملان الجميع",
                "🌐 All-servers mode: groups show their server name; favourites and zapping cover them all"),
                color = Palette.Gold, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
        }
        if (cont.isNotEmpty()) item {
            HomeRowTitle(L.t("▶ متابعة المشاهدة", "▶ Continue watching"))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(cont) { w ->
                    PosterCard(w.entry.title, w.entry.logo, w.progress, sub = vm.serverName(w.profileId),
                        onLong = { menu = w }) { vm.playHistory(ctx, w) }
                }
            }
        }
        if (recent.isNotEmpty()) item {
            HomeRowTitle(L.t("📺 شوهد مؤخراً", "📺 Recently watched"))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(recent) { w ->
                    ChannelCard(w.entry.title, w.entry.logo, vm.serverName(w.profileId), onLong = { menu = w }) { vm.playHistory(ctx, w) }
                }
            }
        }
        if (allFavs.isNotEmpty()) item {
            HomeRowTitle(L.t("⭐ المفضلة (كل السيرفرات)", "⭐ Favourites (all servers)"))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(allFavs) { f ->
                    if (f.entry.kind == ContentKind.LIVE) ChannelCard(f.entry.title, f.entry.logo, vm.serverName(f.profileId)) { vm.playFavorite(ctx, f, allFavs) }
                    else PosterCard(f.entry.title, f.entry.logo, 0f, sub = vm.serverName(f.profileId)) { vm.playFavorite(ctx, f, allFavs) }
                }
            }
        }
        for ((kind, title, sec) in listOf(
            Triple(ContentKind.LIVE, L.t("📡 قنوات", "📡 Channels"), Section.LIVE),
            Triple(ContentKind.VOD, L.t("🎬 أفلام", "🎬 Movies"), Section.VOD),
            Triple(ContentKind.SERIES, L.t("🎞 مسلسلات", "🎞 Series"), Section.SERIES),
        )) {
            val row = vm.homeRows[kind.name].orEmpty()
            if (row.isNotEmpty()) item(key = "row_" + kind.name) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HomeRowTitle(title, Modifier.weight(1f))
                    TextButton(onClick = { vm.selectSection(sec) }) { Text(L.t("عرض الكل ›", "See all ›")) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(row) { e ->
                        when (kind) {
                            ContentKind.LIVE -> ChannelCard(e.title, e.logo, null, onLong = { vm.itemMenu = e }) { vm.play(ctx, e, row) }
                            ContentKind.VOD -> PosterCard(e.title, e.logo, 0f, onLong = { vm.itemMenu = e }) { vm.vodDialog = e }
                            ContentKind.SERIES -> PosterCard(e.title, e.logo, 0f, onLong = { vm.itemMenu = e }) { vm.openSeries(e) }
                        }
                    }
                }
            }
        }
        if (cont.isEmpty() && recent.isEmpty() && allFavs.isEmpty() && vm.homeRows.values.all { it.isEmpty() }) item {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                Text(L.t("ابدأ المشاهدة من البث المباشر أو الأفلام — ستظهر هنا قنواتك الأخيرة وما تتابعه",
                    "Start watching from Live TV or Movies — your recent channels and progress will show here"), color = Palette.Text2)
            }
        }
        item { Spacer(Modifier.height(30.dp)) }
    }
    menu?.let { w ->
        AlertDialog(
            onDismissRequest = { menu = null },
            title = { Text(w.entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text(vm.serverName(w.profileId), color = Palette.Text2) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NButton(L.t("تشغيل", "Play"), Icons.Filled.PlayArrow, primary = true) { menu = null; vm.playHistory(ctx, w) }
                    NButton(L.t("إزالة", "Remove"), Icons.Filled.Delete) { menu = null; vm.removeHistory(w) }
                }
            },
            dismissButton = { TextButton(onClick = { menu = null }) { Text(L.t("إغلاق", "Close")) } },
        )
    }
}

@Composable
private fun HomeRowTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
private fun PosterCard(title: String, image: String, progress: Float, sub: String? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(Modifier.width(128.dp).tvClick(onLongClick = onLong, onClick = onClick).padding(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Palette.Surface2)) {
            Icon(Icons.Filled.Movie, null, tint = Palette.Text2, modifier = Modifier.align(Alignment.Center).size(32.dp))
            if (image.isNotBlank()) AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (progress > 0f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp))
        }
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        if (sub != null) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = Palette.Text2)
    }
}

@Composable
private fun ChannelCard(title: String, logo: String, sub: String?, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(Modifier.width(150.dp).tvClick(onLongClick = onLong, onClick = onClick).padding(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Palette.Surface2), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.LiveTv, null, tint = Palette.Text2, modifier = Modifier.size(30.dp))
            if (logo.isNotBlank()) AsyncImage(logo, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(8.dp))
        }
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        if (sub != null) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = Palette.Text2)
    }
}

// ============================================================================ favourites & search

@Composable
private fun EntryRow(vm: MainViewModel, e: MediaEntry, list: List<MediaEntry>) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).tvClick(onLongClick = { vm.itemMenu = e }) {
            when (e.kind) {
                ContentKind.LIVE -> vm.play(ctx, e, list.filter { it.kind == ContentKind.LIVE })
                ContentKind.VOD -> vm.vodDialog = e
                ContentKind.SERIES -> vm.openSeries(e)
            }
        }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Logo(e.logo, 44.dp, fallback = when (e.kind) {
            ContentKind.LIVE -> Icons.Filled.LiveTv; ContentKind.VOD -> Icons.Filled.Movie; ContentKind.SERIES -> Icons.Filled.VideoLibrary
        })
        Spacer(Modifier.width(10.dp))
        Text(e.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Badge(when (e.kind) {
            ContentKind.LIVE -> L.t("قناة", "Live"); ContentKind.VOD -> L.t("فيلم", "Movie"); ContentKind.SERIES -> L.t("مسلسل", "Series")
        })
        if (vm.isFav(e)) { Spacer(Modifier.width(6.dp)); Icon(Icons.Filled.Favorite, null, tint = Palette.Gold, modifier = Modifier.size(16.dp)) }
    }
}

/** Favourites of every server: playing one connects its server in the background if needed. */
@Composable
private fun FavoritesSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val favs by ProfileStore.favorites.collectAsState()
    val everything = remember(favs) { vm.allFavorites() }
    var favList by remember { mutableIntStateOf(0) }
    val all = remember(everything, favList) { everything.filter { it.list == favList } }
    val counts = remember(everything) { everything.groupingBy { it.list }.eachCount() }
    var menu by remember { mutableStateOf<com.newlife.tv.data.Favorite?>(null) }
    Column(Modifier.fillMaxSize()) {
    Box(Modifier.padding(horizontal = 12.dp)) { FavListTabs(vm, favList, counts) { favList = it } }
    if (all.isEmpty()) { EmptyHint(L.t("هذه القائمة فارغة — اضغط مطولاً على أي قناة أو فيلم ← قوائم المفضلة", "This list is empty — long-press any channel or movie → Favorite lists")); return@Column }
    val servers = remember(all) { all.map { it.profileId }.distinct() }
    var server by remember { mutableStateOf<String?>(null) }
    val list = remember(all, server) { if (server == null) all else all.filter { it.profileId == server } }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text(L.t("مفضلة كل السيرفرات — الأعلى/الأسفل في المشغل ينتقل بينها تلقائياً، وإذا تعطلت قناة يُجرَّب نفس الاسم في سيرفر آخر",
            "Favorites of all servers — up/down in the player moves across them, and a dead channel switches to the same name on another server"),
            color = Palette.Text2, fontSize = 12.sp)
        if (servers.size > 1) LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = server == null, onClick = { server = null }, label = { Text(L.t("الكل", "All") + " (${all.size})") },
                    modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
            }
            items(servers) { id ->
                FilterChip(selected = server == id, onClick = { server = id },
                    label = { Text(vm.serverName(id) + " (${all.count { it.profileId == id }})") },
                    modifier = Modifier.focusRing(RoundedCornerShape(8.dp)))
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list) { f -> FavRow(vm, f, all, servers.size > 1) { menu = f } }
        }
    }
    }
    menu?.let { f ->
        val close = { menu = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(f.entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Text(vm.serverName(f.profileId), color = Palette.Text2)
                    Spacer(Modifier.height(8.dp))
                    NButton(L.t("تشغيل", "Play"), Icons.Filled.PlayArrow, primary = true) { close(); vm.playFavorite(ctx, f, all) }
                    if (f.entry.kind == ContentKind.LIVE) {
                        Spacer(Modifier.height(6.dp))
                        NButton(L.t("فتح في الشاشات المتعددة", "Open in multi-view"), Icons.Filled.GridView) { close(); vm.addToMultiView(ctx, f.entry, f.profileId) }
                    }
                    Spacer(Modifier.height(6.dp))
                    NButton(L.t("إزالة من المفضلة", "Remove from favorites"), Icons.Filled.Delete) { close(); vm.removeFavorite(f) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = close) { Text(L.t("إغلاق", "Close")) } },
        )
    }
}

@Composable
private fun FavRow(vm: MainViewModel, f: com.newlife.tv.data.Favorite, all: List<com.newlife.tv.data.Favorite>, showServer: Boolean, onMenu: () -> Unit) {
    val ctx = LocalContext.current
    val e = f.entry
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).tvClick(onLongClick = onMenu) { vm.playFavorite(ctx, f, all) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Logo(e.logo, 44.dp, fallback = when (e.kind) {
            ContentKind.LIVE -> Icons.Filled.LiveTv; ContentKind.VOD -> Icons.Filled.Movie; ContentKind.SERIES -> Icons.Filled.VideoLibrary
        })
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (showServer || f.profileId != vm.activeProfile?.id)
                Text("⇄ " + vm.serverName(f.profileId), color = if (f.profileId == vm.activeProfile?.id) Palette.Text2 else Palette.Gold, fontSize = 11.sp, maxLines = 1)
        }
        Badge(when (e.kind) {
            ContentKind.LIVE -> L.t("قناة", "Live"); ContentKind.VOD -> L.t("فيلم", "Movie"); ContentKind.SERIES -> L.t("مسلسل", "Series")
        })
    }
}

@Composable
private fun SearchSection(vm: MainViewModel) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(L.t("ابحث في القنوات والأفلام والمسلسلات", "Search channels, movies and series"), vm.searchQuery, Modifier.weight(1f)) { vm.searchQuery = it }
            Spacer(Modifier.width(8.dp))
            val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
                val text = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!text.isNullOrBlank()) { vm.searchQuery = text; vm.search() }
            }
            val sctx = LocalContext.current
            NButton("", Icons.Filled.Mic) {
                val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, if (L.arabic) "ar" else "en")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, L.t("قل اسم القناة أو الفيلم", "Say a channel or movie name"))
                try { voice.launch(i) } catch (e: Exception) {
                    android.widget.Toast.makeText(sctx, L.t("البحث الصوتي غير متوفر على هذا الجهاز", "Voice search is not available on this device"), android.widget.Toast.LENGTH_LONG).show()
                }
            }
            Spacer(Modifier.width(8.dp))
            NButton(L.t("بحث", "Search"), Icons.Filled.Search, primary = true) { vm.search() }
        }
        if (vm.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.searchResults) { e -> EntryRow(vm, e, vm.searchResults) }
        }
    }
}

// ============================================================================ recordings

@Composable
private fun RecordingsSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val active by RecordingService.active.collectAsState()
    val schedules by ProfileStore.schedules.collectAsState()
    val settings by ProfileStore.settings.collectAsState()
    var files by remember { mutableStateOf(RecordingStore.list(ctx)) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(active.size, tick, settings.recordStorageIndex) { files = RecordingStore.list(ctx) }
    val volumes = remember { RecordingStore.volumes(ctx) }

    LazyColumn(Modifier.fillMaxSize().padding(14.dp)) {
        item {
            Text(L.t("مكان الحفظ", "Storage location"), color = Palette.Text2)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                volumes.forEachIndexed { i, f ->
                    val free = L.size(f.usableSpace)
                    FilterChip(
                        selected = settings.recordStorageIndex == i,
                        onClick = { ProfileStore.updateSettings { it.copy(recordStorageIndex = i) } },
                        label = { Text((if (i == 0) L.t("ذاكرة الجهاز", "Device storage") else L.t("بطاقة SD / USB $i", "SD card / USB $i")) + "  ($free " + L.t("متاح", "free") + ")") },
                        modifier = Modifier.focusRing(RoundedCornerShape(8.dp)),
                    )
                }
            }
            Text(RecordingStore.dir(ctx).absolutePath, color = Palette.Text2, fontSize = 11.sp)
            if (!RecordingScheduler.canExact(ctx) && Build.VERSION.SDK_INT >= 31) {
                Spacer(Modifier.height(6.dp))
                NButton(L.t("السماح بالتنبيهات الدقيقة لتسجيل المواعيد", "Allow exact alarms for scheduled recordings"), Icons.Filled.Schedule) {
                    runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName))) }
                }
            }
        }
        if (active.isNotEmpty()) {
            item { SectionTitle(L.t("قيد التسجيل الآن", "Recording now")) }
            items(active.values.toList()) { a ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.FiberManualRecord, null, tint = Palette.Rec, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${L.size(a.bytes)} • " + L.t("ينتهي ", "ends ") + L.hm(a.endsAt), color = Palette.Text2, fontSize = 12.sp)
                    }
                    NButton(L.t("إيقاف", "Stop"), Icons.Filled.Stop, danger = true) { RecordingService.stop(ctx, a.id) }
                }
            }
        }
        val upcoming = schedules.filter { it.status == ScheduledRecording.STATUS_SCHEDULED && it.endMs > System.currentTimeMillis() }
        val history = schedules.filter { it !in upcoming }.takeLast(10).reversed()
        if (upcoming.isNotEmpty()) {
            item { SectionTitle(L.t("تسجيلات مجدولة", "Scheduled recordings")) }
            items(upcoming.sortedBy { it.startMs }) { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Schedule, null, tint = Palette.Gold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${L.day(s.startMs)}  ${L.hm(s.startMs)} → ${L.hm(s.endMs)}", color = Palette.Text2, fontSize = 12.sp)
                    }
                    NButton(L.t("إلغاء", "Cancel"), Icons.Filled.Delete) { vm.cancelSchedule(s) }
                }
            }
        }
        if (history.isNotEmpty()) {
            item { SectionTitle(L.t("سجل الجدولة", "Schedule history")) }
            items(history) { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Palette.Text2)
                    Badge(s.status, if (s.status == ScheduledRecording.STATUS_DONE) Palette.Accent else Palette.Danger)
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { ProfileStore.removeSchedule(s.id) }) { Text("✕") }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(L.t("الملفات المسجلة", "Recorded files"), Modifier.weight(1f))
                NButton(L.t("تحديث", "Refresh"), Icons.Filled.Refresh) { tick++ }
            }
        }
        if (files.isEmpty()) item { Text(L.t("لا توجد تسجيلات بعد", "No recordings yet"), color = Palette.Text2) }
        items(files) { f -> RecordingFileRow(f) { tick++ } }
    }
}

@Composable
private fun RecordingFileRow(f: File, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).tvClick {
            PlayerActivity.start(ctx, PlayRequest(url = Uri.fromFile(f).toString(), title = f.nameWithoutExtension), null)
        }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Movie, null, tint = Palette.Text2)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${L.size(f.length())} • ${L.dateTime(f.lastModified())}", color = Palette.Text2, fontSize = 12.sp)
        }
        NButton(L.t("حذف", "Delete"), Icons.Filled.Delete, danger = true) { confirm = true }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(L.t("حذف التسجيل؟", "Delete recording?")) },
            text = { Text(f.name) },
            confirmButton = { TextButton(onClick = { f.delete(); confirm = false; onChanged() }) { Text(L.t("حذف", "Delete"), color = Palette.Danger) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.t("إلغاء", "Cancel")) } },
        )
    }
}

// ============================================================================ account

@Composable
private fun AccountSection(vm: MainViewModel) {
    val p = vm.activeProfile
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        SectionTitle(L.t("معلومات الاشتراك", "Subscription info"))
        val hide = adminHidden()
        vm.account?.fields?.filter { !(hide && it.first == "MAC") }?.forEach { (k, v) -> InfoRow(k, v) }
        if (hide) {
            SectionTitle(L.t("بيانات الجهاز", "This device"))
            InfoRow(L.t("MAC الجهاز", "Device MAC"), remember { DeviceIdentity.realDeviceMac() })
            InfoRow(L.t("الطراز", "Model"), android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
        } else if (p != null && p.mac.isNotBlank()) {
            SectionTitle(L.t("بيانات الجهاز المرسلة", "Device identity sent"))
            InfoRow("MAC", p.mac)
            InfoRow("Serial", p.serial)
            InfoRow("Device ID 1", p.deviceId1.take(24) + if (p.deviceId1.length > 24) "…" else "")
            InfoRow("Device ID 2", p.deviceId2.take(24) + if (p.deviceId2.length > 24) "…" else "")
            InfoRow("Model", p.stbModel)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NButton(L.t("اختبار الاتصال", "Test connection"), Icons.Filled.NetworkCheck, primary = true) { vm.testConnection() }
            NButton(L.t("تحديث القوائم", "Reload lists"), Icons.Filled.Refresh) { vm.refresh() }
            if (p != null && !hide) NButton(L.t("تعديل الاشتراك", "Edit subscription"), Icons.Filled.Edit) { vm.push(Screen.Edit(p)) }
            NButton(L.t("تسجيل الخروج", "Log out"), Icons.Filled.Logout, danger = true) { vm.logout() }
        }
    }
}

// ============================================================================ speed test

@Composable
private fun SpeedCard(title: String, ping: Long?, mbps: Double?, live: Double?, running: Boolean, note: String, modifier: Modifier, button: @Composable () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(16.dp)) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (note.isNotBlank()) Text(note, color = Palette.Text2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            val shown = if (running) live else mbps
            Text(shown?.let { "%.1f".format(it) } ?: "—", fontSize = 44.sp, fontWeight = FontWeight.Black,
                color = if (running) Palette.Gold else Palette.Accent)
            Spacer(Modifier.width(6.dp))
            Text("Mbps", color = Palette.Text2, modifier = Modifier.padding(bottom = 8.dp))
        }
        Text(L.t("زمن الاستجابة (Ping): ", "Latency (ping): ") + (ping?.let { "$it ms" } ?: "—"), color = Palette.Text2)
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Spacer(Modifier.height(10.dp))
        button()
    }
}

@Composable
private fun SpeedSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val network = remember { com.newlife.tv.net.SpeedTest.networkType(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (network.isNotBlank()) Text(L.t("نوع الاتصال: ", "Connection: ") + network, color = Palette.Text2)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SpeedCard(
                L.t("سرعة الإنترنت", "Internet speed"), vm.netPing, vm.netMbps, vm.speedLive, vm.speedRunning == "net",
                L.t("تنزيل من خوادم اختبار عالمية", "Download from public test servers"), Modifier.weight(1f),
            ) {
                if (vm.speedRunning == "net") NButton(L.t("إيقاف", "Stop"), Icons.Filled.Stop, danger = true) { vm.stopSpeedTest() }
                else NButton(L.t("ابدأ الاختبار", "Start test"), Icons.Filled.Speed, primary = true, enabled = vm.speedRunning == null) { vm.testInternet() }
            }
            SpeedCard(
                L.t("سرعة السيرفر (الاشتراك)", "Server (subscription) speed"), vm.srvPing, vm.srvMbps, vm.speedLive, vm.speedRunning == "srv",
                if (vm.srvChannel.isNotBlank()) L.t("القناة المختبرة: ", "Tested channel: ") + vm.srvChannel
                else L.t("يقيس سرعة وصول بث قناة حقيقية من السيرفر", "Measures how fast a real channel arrives from the server"),
                Modifier.weight(1f),
            ) {
                if (vm.speedRunning == "srv") NButton(L.t("إيقاف", "Stop"), Icons.Filled.Stop, danger = true) { vm.stopSpeedTest() }
                else NButton(L.t("ابدأ الاختبار", "Start test"), Icons.Filled.Speed, primary = true, enabled = vm.speedRunning == null && vm.activeProfile != null) { vm.testServer() }
            }
        }
        vm.speedError?.let { Text("⚠ $it", color = Palette.Danger, modifier = Modifier.padding(top = 10.dp)) }

        SectionTitle(L.t("ماذا تستطيع أن تشاهد؟", "What can you watch?"), Modifier.padding(top = 16.dp))
        val net = vm.netMbps
        val srv = vm.srvMbps
        val best = listOfNotNull(net, srv).minOrNull()
        listOf("SD" to 3.0, "HD 720p" to 6.0, "Full HD 1080p" to 10.0, "4K UHD" to 25.0, "8K" to 60.0).forEach { (q, need) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(q, Modifier.width(160.dp), fontWeight = FontWeight.SemiBold)
                Text(L.t("يحتاج ", "needs ") + "≥ ${need.toInt()} Mbps", color = Palette.Text2, modifier = Modifier.width(170.dp))
                when {
                    best == null -> Text("—", color = Palette.Text2)
                    net != null && net < need -> Text(L.t("✗ الإنترنت غير كافٍ", "✗ internet too slow"), color = Palette.Danger)
                    else -> Text("✓", color = Palette.Accent, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            L.t(
                "ملاحظة: سرعة السيرفر في البث المباشر تقارب معدل بث القناة نفسها (البث يُرسل بسرعته الطبيعية)، لذا قيمة 4–10 Mbps طبيعية لقناة HD. إذا كانت أقل من ذلك مع إنترنت سريع فالمشكلة غالباً من السيرفر.",
                "Note: for live channels the server speed is close to the channel bitrate (live streams arrive in real time), so 4–10 Mbps is normal for an HD channel. If it is lower while your internet is fast, the server is usually the bottleneck.",
            ),
            color = Palette.Text2, fontSize = 12.sp,
        )
    }
}


/** Other versions of a movie (4K / Full HD / HD first, 8K last). */
@Composable
private fun BetterDialog(vm: MainViewModel) {
    val ctx = LocalContext.current
    val list = vm.betterChoices ?: return
    val src = vm.betterFor
    AlertDialog(
        onDismissRequest = { vm.betterChoices = null },
        title = { Text(L.t("نسخ أخرى من: ", "Other versions of: ") + (src?.let { vm.baseTitle(it.title) } ?: "")) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                if (vm.betterSearching) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
                        Text(if (vm.betterFor?.kind == ContentKind.LIVE) L.t("جارٍ البحث في كل مجموعات القنوات…", "Searching all channel groups…")
                            else L.t("جارٍ البحث في كل المجموعات…", "Searching all groups…"))
                    }
                } else if (list.isEmpty()) {
                    Text(L.t("لم أجد نسخة أخرى. جرّب البحث 🔍 بجزء من الاسم.", "No other version found. Try 🔍 Search with part of the name."))
                }
                list.forEach { m ->
                    val r = vm.qualityRank(m)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp))
                            .tvClick { vm.betterChoices = null; vm.play(ctx, m) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(vm.qualityLabel(r), color = if (r == -1) Palette.Danger else Palette.Gold, fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(80.dp))
                        Text(m.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (list.any { vm.qualityRank(it) == -1 }) {
                    Text(L.t("⚠ نسخ 8K غالباً لا تظهر صورتها على هذا الجهاز.", "⚠ 8K versions usually show no picture on this device."),
                        color = Palette.Text2, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.betterChoices = null }) { Text(L.t("إغلاق", "Close")) } },
    )
}
