package com.newlife.tv.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newlife.tv.data.Category
import com.newlife.tv.data.ContentKind
import com.newlife.tv.data.L
import com.newlife.tv.data.MediaEntry
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.net.IptvProvider

/** Small bar above a list: 🔍 (shows / hides the search box) and ✏️ Edit (all the editing tools in one place). */
@Composable
fun ListTools(vm: MainViewModel, title: String, total: Int, shown: Int, q: String, searchOpen: Boolean, onSearch: () -> Unit, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Palette.Gold, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
        NButton(if (searchOpen) L.t("✖ إغلاق البحث", "✖ Close search") else L.t("بحث", "Search"), Icons.Filled.Search) { onSearch() }
        NButton(L.t("تعديل", "Edit"), Icons.Filled.Edit) { onEdit() }
        Spacer(Modifier.weight(1f))
        val p = vm.checkProgress
        if (p != null) Text("⏳ ${p.first} / ${p.second}", color = Palette.Gold, fontSize = 12.sp)
        Text(if (q.isBlank()) "$total" else "$shown / $total", color = Palette.Text2, fontSize = 12.sp)
    }
}

/** ✏️ Edit: channel check, ✅/❌ mark, hide dead, rename, favourite lists — for the focused item and its group. */
@Composable
fun EditMenuDialog(vm: MainViewModel, kind: ContentKind, list: List<MediaEntry>, onClose: () -> Unit) {
    val settings by ProfileStore.settings.collectAsState()
    val target = (if (kind == ContentKind.LIVE) vm.focused else vm.editTarget)?.takeIf { it.kind == kind }
    val cat = vm.categories[kind]?.firstOrNull { it.id == vm.selectedCat[kind] }?.takeIf { it.id != IptvProvider.ALL }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(L.t("✏️ تعديل", "✏️ Edit")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (kind == ContentKind.LIVE) {
                    EditHeader(L.t("فحص القنوات", "Channel check"))
                    if (vm.checkProgress == null)
                        EditRow("📡 " + L.t("فحص قنوات هذه المجموعة", "Check the channels of this group")) { onClose(); vm.checkChannels(list) }
                    else EditRow("⏹ " + L.t("إيقاف الفحص", "Stop the check")) { onClose(); vm.stopCheck() }
                    EditRow((if (settings.deadChannelMode == "mark") "🟢 " else "⚪ ") + L.t("✅/❌ تمييز القنوات المتوقفة", "✅/❌ Mark dead channels")) { vm.setDeadMode("mark") }
                    EditRow((if (settings.deadChannelMode == "hide") "🟢 " else "⚪ ") + L.t("إخفاء القنوات المتوقفة", "Hide dead channels")) { vm.setDeadMode("hide") }
                    if (vm.isOrganized()) EditRow("♻ " + L.t("إظهار كل القنوات من جديد (مسح نتائج الفحص)", "Show every channel again (erase check results)")) { onClose(); vm.confirmUnorganize = "server" }
                }
                EditHeader(L.t("تغيير الاسم", "Rename"))
                if (target != null) EditRow("✏️ " + L.t("اسم: ", "Name of: ") + target.title) { onClose(); vm.renameEntryReq = target }
                else Text(L.t("ضع الإطار الأصفر على عنصر أولاً ثم افتح «تعديل»", "Put the yellow frame on an item first, then open Edit"), color = Palette.Text2, fontSize = 12.sp)
                if (cat != null) EditRow("📂 " + L.t("اسم المجموعة: ", "Group name: ") + vm.catTitle(kind, cat)) { onClose(); vm.renameCatReq = kind to cat }
                EditHeader(L.t("المفضلة", "Favorites"))
                if (target != null) EditRow("❤ " + L.t("إضافة / إزالة في قوائم المفضلة: ", "Add / remove in favorite lists: ") + target.title) { onClose(); vm.favPickReq = target }
                EditRow("🗂 " + L.t("قوائم المفضلة وأسماؤها (16 قائمة)", "Favorite lists and their names (16 lists)")) { onClose(); vm.selectSection(Section.FAVORITES) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text(L.t("إغلاق", "Close")) } },
    )
}

@Composable
private fun EditHeader(text: String) {
    Text(text, color = Palette.Gold, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
}

@Composable
private fun EditRow(text: String, onClick: () -> Unit) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 2.dp).tvClick(onClick = onClick).padding(10.dp),
        maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White)
}

/** Rename windows + favourite list picker (shown over every screen). */
@Composable
fun EditDialogs(vm: MainViewModel) {
    vm.renameEntryReq?.let { e ->
        RenameDialog(L.t("تغيير الاسم", "Rename"), e.title, { vm.renameEntryReq = null }) { vm.renameEntry(e, it) }
    }
    vm.renameCatReq?.let { (kind, c) ->
        RenameDialog(L.t("تغيير اسم المجموعة", "Rename group"), vm.catTitle(kind, c), { vm.renameCatReq = null }) { vm.renameCategory(kind, c, it) }
    }
    vm.favPickReq?.let { e -> FavListPicker(vm, e) { vm.favPickReq = null } }
    UnorganizeDialog(vm)
}

/** Text box with the current name; an empty name brings back the original one. */
@Composable
fun RenameDialog(title: String, current: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                Field(L.t("الاسم الجديد", "New name"), text, Modifier.fillMaxWidth()) { text = it }
                Spacer(Modifier.height(6.dp))
                Text(L.t("اترك الاسم فارغاً لإرجاع الاسم الأصلي", "Leave it empty to get the original name back"), color = Palette.Text2, fontSize = 12.sp)
            }
        },
        confirmButton = { NButton(L.t("حفظ", "Save"), primary = true) { onSave(text); onClose() } },
        dismissButton = { NButton(L.t("إلغاء", "Cancel")) { onClose() } },
    )
}

/** The 16 favourite lists with a tick on the ones holding [e]; OK adds / removes. */
@Composable
fun FavListPicker(vm: MainViewModel, e: MediaEntry, onClose: () -> Unit) {
    val favs by ProfileStore.favorites.collectAsState()
    val settings by ProfileStore.settings.collectAsState()
    val inLists = remember(favs, e) { vm.favListsOf(e) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("❤ " + e.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items((0 until 16).toList()) { i ->
                    val on = i in inLists
                    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).tvClick(selected = on) { vm.toggleFavIn(e, i) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (on) "✅" else "⬜", fontSize = 16.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(settings.let { vm.favListName(i) }, color = if (on) Palette.Sel else Color.White)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text(L.t("تم", "Done")) } },
    )
}

/** Chips of the 16 favourite lists; the chosen one is green, "✏️" renames it. */
@Composable
fun FavListTabs(vm: MainViewModel, current: Int, counts: Map<Int, Int>, onPick: (Int) -> Unit) {
    var renaming by remember { mutableStateOf<Int?>(null) }
    val settings by ProfileStore.settings.collectAsState()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        (0 until 16).forEach { i ->
            val n = counts[i] ?: 0
            Text(settings.let { vm.favListName(i) } + " ($n)",
                Modifier.tvClick(selected = i == current) { onPick(i) }.padding(horizontal = 12.dp, vertical = 8.dp),
                color = if (i == current) Palette.Sel else if (n > 0) Color.White else Palette.Text2, fontSize = 13.sp, maxLines = 1)
        }
        NButton(L.t("✏️ تسمية القائمة", "✏️ Name this list")) { renaming = current }
    }
    renaming?.let { i ->
        RenameDialog(L.t("اسم القائمة ", "Name of list ") + (i + 1), vm.favListName(i), { renaming = null }) { vm.renameFavList(i, it) }
    }
}
