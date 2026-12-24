package com.newlife.tv.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.newlife.tv.data.L
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One photo or video found on the device, a USB stick or a memory card. */
data class LocalMedia(val uri: Uri, val name: String, val folder: String, val video: Boolean, val date: Long, val durationMs: Long)

/** Reads every photo and video Android knows about (internal storage, SD card, USB) — newest first. */
private fun loadLocalMedia(ctx: Context): List<LocalMedia> {
    val out = ArrayList<LocalMedia>()
    val volumes = if (Build.VERSION.SDK_INT >= 29) runCatching { MediaStore.getExternalVolumeNames(ctx).toList() }.getOrDefault(listOf("external"))
                  else listOf("external")
    for (vol in volumes) {
        for (video in listOf(false, true)) {
            val base = if (video) MediaStore.Video.Media.getContentUri(vol) else MediaStore.Images.Media.getContentUri(vol)
            val proj = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED)
            if (video) proj += MediaStore.Video.VideoColumns.DURATION
            runCatching {
                ctx.contentResolver.query(base, proj.toTypedArray(), null, null, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")?.use { c ->
                    while (c.moveToNext() && out.size < 20_000) {
                        val id = c.getLong(0)
                        out += LocalMedia(ContentUris.withAppendedId(base, id), c.getString(1) ?: "", c.getString(2) ?: "—",
                            video, c.getLong(3), if (video) c.getLong(4) else 0L)
                    }
                }
            }
        }
    }
    return out.distinctBy { it.uri }.sortedByDescending { it.date }
}

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

/** 🖼 My photos & videos: folders, photos / videos tabs, full-screen photo viewer with slideshow, videos in the player. */
@Composable
fun GalleryScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(mediaPermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> granted = r.values.any { it } }
    var all by remember { mutableStateOf<List<LocalMedia>?>(null) }
    var tab by remember { mutableIntStateOf(0) }          // 0 photos, 1 videos
    var folder by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<Int?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.playLocal(ctx, uri, uri.lastPathSegment?.substringAfterLast('/') ?: "video")
    }

    LaunchedEffect(granted) {
        if (!granted) ask.launch(mediaPermissions())
        else all = withContext(Dispatchers.IO) { loadLocalMedia(ctx) }
    }
    BackHandler { if (viewer != null) viewer = null else vm.back() }

    val items = remember(all, tab, folder) { all.orEmpty().filter { it.video == (tab == 1) && (folder == null || it.folder == folder) } }
    val folders = remember(all, tab) { all.orEmpty().filter { it.video == (tab == 1) }.groupingBy { it.folder }.eachCount().toList().sortedByDescending { it.second } }

    viewer?.let { start -> PhotoViewer(items, start) { viewer = null }; return }

    Column(Modifier.fillMaxSize().background(Palette.Bg).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NButton(L.t("رجوع", "Back"), Icons.Filled.ArrowBack) { vm.back() }
            Text(L.t("🖼 صوري وفيديوهاتي", "🖼 My photos & videos"), fontSize = 20.sp, modifier = Modifier.weight(1f))
            NButton(L.t("فتح ملف…", "Open a file…"), Icons.Filled.FolderOpen) { pick.launch(arrayOf("video/*", "audio/*", "image/*")) }
        }
        if (!granted) {
            Text(L.t("اسمح للبرنامج بقراءة الصور والفيديوهات لعرضها هنا.", "Allow the app to read photos and videos to show them here."),
                color = Palette.Text2, modifier = Modifier.padding(vertical = 12.dp))
            NButton(L.t("السماح", "Allow"), primary = true) { ask.launch(mediaPermissions()) }
            return@Column
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(L.t("📷 الصور", "📷 Photos"), L.t("🎬 الفيديوهات", "🎬 Videos")).forEachIndexed { i, label ->
                Text(label + " (${all.orEmpty().count { it.video == (i == 1) }})",
                    Modifier.tvClick(selected = tab == i) { tab = i; folder = null }.padding(horizontal = 14.dp, vertical = 8.dp),
                    color = if (tab == i) Palette.Sel else Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Text(L.t("كل المجلدات", "All folders"), Modifier.tvClick(selected = folder == null) { folder = null }.padding(horizontal = 12.dp, vertical = 8.dp),
                color = if (folder == null) Palette.Sel else Color.White)
            folders.forEach { (f, n) ->
                Text("📁 $f ($n)", Modifier.tvClick(selected = folder == f) { folder = f }.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = if (folder == f) Palette.Sel else Color.White, maxLines = 1)
            }
        }
        when {
            all == null -> Text(L.t("جارٍ البحث في الجهاز والذاكرة…", "Searching the device and memory cards…"), color = Palette.Text2)
            items.isEmpty() -> Text(L.t("لا يوجد شيء هنا", "Nothing here"), color = Palette.Text2)
            else -> LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize()) {
                itemsIndexed(items) { i, m ->
                    Column(Modifier.padding(5.dp).tvClick {
                        if (m.video) vm.playLocal(ctx, m.uri, m.name) else viewer = i
                    }.padding(4.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(8.dp)).background(Palette.Surface2)) {
                            AsyncImage(m.uri, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (m.video) Text("▶ " + fmtDur(m.durationMs), Modifier.align(Alignment.BottomEnd).background(Color(0xAA000000)).padding(3.dp), fontSize = 11.sp)
                        }
                        Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun fmtDur(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

/** Full screen photo: ◀ ▶ (or the remote's left / right) to move, OK = slideshow on / off. */
@Composable
private fun PhotoViewer(list: List<LocalMedia>, start: Int, onClose: () -> Unit) {
    var i by remember { mutableIntStateOf(start.coerceIn(0, (list.size - 1).coerceAtLeast(0))) }
    var show by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(show, i) { if (show) { delay(5000); i = (i + 1) % list.size } }
    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).onKeyEvent { k ->
            if (k.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (k.key) {
                Key.DirectionRight, Key.MediaNext -> { i = (i + 1) % list.size; true }
                Key.DirectionLeft, Key.MediaPrevious -> { i = (i - 1 + list.size) % list.size; true }
                Key.DirectionCenter, Key.Enter, Key.MediaPlayPause -> { show = !show; true }
                Key.Back, Key.Escape -> { onClose(); true }
                else -> false
            }
        }.tvClick { show = !show },
    ) {
        list.getOrNull(i)?.let { AsyncImage(it.uri, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        Text("${i + 1} / ${list.size}  •  " + (list.getOrNull(i)?.name ?: "") + if (show) L.t("  •  ▶ عرض تلقائي", "  •  ▶ slideshow") else
            L.t("  •  OK = عرض تلقائي، ◀ ▶ للتنقل", "  •  OK = slideshow, ◀ ▶ to move"),
            Modifier.align(Alignment.BottomCenter).background(Color(0x88000000)).padding(8.dp), fontSize = 13.sp, maxLines = 1)
    }
}
