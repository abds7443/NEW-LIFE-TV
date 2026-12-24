package com.newlife.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newlife.tv.data.L
import com.newlife.tv.data.Profile
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.data.ProfileType

/** Colours of the modern start screen. */
object Glow {
    val Blue = listOf(Color(0xFF2F6BFF), Color(0xFF14318F))
    val Gold = listOf(Color(0xFFFFD43B), Color(0xFFF59E0B))
    val Red = listOf(Color(0xFFFF4D4D), Color(0xFFB91C1C))
    val Purple = listOf(Color(0xFFA855F7), Color(0xFF5B21B6))
    val Green = listOf(Color(0xFF34D058), Color(0xFF15803D))
    val Night = listOf(Color(0xFF1D3A8A), Color(0xFF0E1E52))
    val Cards = listOf(
        listOf(Color(0xFF1E5BFF), Color(0xFF0A1F66)),
        listOf(Color(0xFF8B2CF5), Color(0xFF3B0A8F)),
        listOf(Color(0xFF0EA5A4), Color(0xFF064E5B)),
        listOf(Color(0xFFF97316), Color(0xFF7C2D12)),
        listOf(Color(0xFFDB2777), Color(0xFF6B0F3F)),
    )
}

/** Shiny pill button: colour gradient, icon, optional ">" — yellow frame and slightly bigger when the remote is on it. */
@Composable
fun GlowButton(
    text: String,
    icon: ImageVector? = null,
    colors: List<Color> = Glow.Blue,
    modifier: Modifier = Modifier,
    chevron: Boolean = false,
    textColor: Color = Color.White,
    small: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .scale(if (focused) 1.06f else 1f)
            .clip(shape)
            .background(Brush.verticalGradient(if (enabled) colors else listOf(Color(0xFF3A4460), Color(0xFF262E45))))
            .border(if (focused) 3.dp else 1.dp, if (focused) Palette.Gold else Color.White.copy(alpha = 0.22f), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (small) 10.dp else 14.dp, vertical = if (small) 6.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = textColor, modifier = Modifier.size(if (small) 16.dp else 22.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = if (small) 13.sp else 15.sp, maxLines = 2)
        if (chevron) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Filled.ChevronRight, null, tint = textColor.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
        }
    }
}

/** App logo: a glowing play triangle with a golden swoosh (drawn, no picture file). */
@Composable
fun AppLogo(size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        drawCircle(Brush.radialGradient(listOf(Color(0x664FA3FF), Color.Transparent)), w * 0.5f)
        val tri = Path().apply { moveTo(w * 0.28f, h * 0.18f); lineTo(w * 0.86f, h * 0.5f); lineTo(w * 0.28f, h * 0.82f); close() }
        drawPath(tri, Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF2563EB)), Offset(0f, 0f), Offset(w, h)))
        drawPath(tri, Color.White.copy(alpha = 0.5f), style = Stroke(w * 0.03f))
        val swoosh = Path().apply { moveTo(w * 0.05f, h * 0.78f); quadraticBezierTo(w * 0.45f, h * 1.05f, w * 0.98f, h * 0.62f) }
        drawPath(swoosh, Brush.horizontalGradient(listOf(Color(0xFFF59E0B), Color(0xFFFFE08A))), style = Stroke(w * 0.07f))
    }
}

/** Top banner: logo, NEW LIFE TV, sub-title and the clock box. */
@Composable
fun ModernHeader(now: Long, subtitle: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF0A1433), Color(0xFF11286B), Color(0xFF0A1433))))
            .border(1.dp, Color(0x332F6BFF), RoundedCornerShape(18.dp))
    ) {
        // soft light behind, like the globe glow
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Brush.radialGradient(listOf(Color(0x553B82F6), Color.Transparent), Offset(size.width * 0.62f, size.height * 0.5f), size.height * 1.4f),
                size.height * 1.4f, Offset(size.width * 0.62f, size.height * 0.5f))
            drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFFF59E0B), Color(0xFF60A5FA), Color.Transparent)),
                Offset(0f, size.height - 3f), Offset(size.width, size.height - 3f), strokeWidth = 3f)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppLogo(64.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NEW LIFE ", fontSize = 32.sp, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, color = Color.White)
                    Text("TV", fontSize = 32.sp, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, color = Palette.Gold)
                }
                Text(subtitle, color = Color(0xFFCBD5F5), fontStyle = FontStyle.Italic, fontSize = 14.sp)
            }
            Box(Modifier.width(2.dp).height(54.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Gold, Color.Transparent))))
            Spacer(Modifier.width(12.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AccessTime, null, tint = Palette.Gold, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(L.hm(now), fontSize = 28.sp, fontWeight = FontWeight.Black, color = Color.White)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CalendarMonth, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(L.fullDate(now), fontSize = 12.sp, color = Color.White)
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Icon(Icons.Filled.Star, null, tint = Palette.Gold, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** Subscription card: coloured glass, big icon on the left, details with small icons, Log in / Edit / Delete. */
@Composable
fun ModernProfileCard(
    p: Profile, index: Int, vm: MainViewModel, hideId: Boolean,
    onDelete: () -> Unit, extraButtons: @Composable () -> Unit = {},
) {
    val colors = Glow.Cards[index % Glow.Cards.size]
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(colors[0].copy(alpha = 0.85f), colors[1].copy(alpha = 0.9f))))
            .border(1.5.dp, colors[0].copy(alpha = 0.9f), shape)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // icon
        Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(Brush.radialGradient(listOf(Color(0x99FFFFFF), Color.Transparent)), size.width * 0.5f)
                drawCircle(Brush.horizontalGradient(listOf(Color(0xFFF59E0B), Color(0xFF60A5FA))), size.width * 0.46f, style = Stroke(4f))
            }
            Text(if (index % 2 == 0) "🌐" else "📺", fontSize = 44.sp)
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width(1.dp).height(80.dp).background(Color.White.copy(alpha = 0.35f)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.displayName(), fontSize = 20.sp, fontWeight = FontWeight.Black, color = Color.White, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val type = when (p.type) { ProfileType.STALKER -> "MAG"; ProfileType.XTREAM -> "Xtream Codes"; ProfileType.M3U -> "M3U"; ProfileType.ARCHIVE -> "Archive" }
                Text(type, fontSize = 11.sp, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x33FFFFFF)).padding(horizontal = 8.dp, vertical = 3.dp))
            }
            InfoLine(Icons.Filled.Link, p.portalUrl)
            val user = when (p.type) {
                ProfileType.STALKER -> if (hideId) "" else "MAC: ${p.mac}"
                ProfileType.XTREAM -> L.t("المستخدم: ", "User: ") + p.username
                else -> ""
            }
            if (user.isNotBlank()) InfoLine(Icons.Filled.Person, user)
            val exp = vm.serverStatus[p.id]?.expiry?.takeIf { it.isNotBlank() } ?: ProfileStore.nameFor("expiry|" + p.id)
            if (exp != null) InfoLine(Icons.Filled.CalendarMonth, L.t("ينتهي الاشتراك: ", "Subscription ends: ") + exp, Palette.Gold)
            vm.serverStatus[p.id]?.let { st ->
                Text(st.message, color = if (st.ok) Color(0xFF86EFAC) else Color(0xFFFCA5A5), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton(L.t("دخول", "Log in"), Icons.Filled.Login, Glow.Green, small = true, enabled = !vm.connecting) { vm.connect(p) }
                GlowButton(L.t("تعديل الاسم والبيانات", "Edit name & details"), Icons.Filled.Edit, Glow.Night, small = true) {
                    if (hideId) vm.simpleEdit = p else vm.push(Screen.Edit(p))
                }
                extraButtons()
                GlowButton(L.t("حذف", "Delete"), Icons.Filled.Delete, Glow.Red, small = true) { onDelete() }
            }
        }
    }
}

@Composable
private fun InfoLine(icon: ImageVector, text: String, color: Color = Color.White) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Icon(icon, null, tint = color.copy(alpha = 0.85f), modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (color == Palette.Gold) FontWeight.Bold else FontWeight.Normal)
    }
}

/** Bottom bar: Home • Live TV • Movies • Series • Favourites • Settings • About. */
@Composable
fun ModernBottomBar(vm: MainViewModel) {
    var about by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val profiles = ProfileStore.profiles.value
    fun open(s: Section) {
        val p = profiles.maxByOrNull { it.lastUsed }
        if (p == null) vm.toast = L.t("أضف اشتراكاً أولاً", "Add a subscription first") else vm.connectThenOpen(p, s)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF0B1A47), Color(0xFF13286E), Color(0xFF0B1A47))))
            .border(1.dp, Color(0x553B82F6), RoundedCornerShape(16.dp))
            .horizontalScroll(rememberScrollState()).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        GlowButton(L.t("الرئيسية", "Home"), Icons.Filled.Home, Glow.Blue, small = true) { }
        GlowButton(L.t("البث المباشر", "Live TV"), Icons.Filled.Tv, listOf(Color.Transparent, Color.Transparent), small = true) { open(Section.LIVE) }
        GlowButton(L.t("الأفلام", "Movies"), Icons.Filled.Movie, listOf(Color.Transparent, Color.Transparent), small = true) { open(Section.VOD) }
        GlowButton(L.t("المسلسلات", "Series"), Icons.Filled.VideoLibrary, listOf(Color.Transparent, Color.Transparent), small = true) { open(Section.SERIES) }
        GlowButton(L.t("المفضلة", "Favourites"), Icons.Filled.Favorite, listOf(Color.Transparent, Color.Transparent), small = true) { open(Section.FAVORITES) }
        GlowButton(L.t("الإعدادات", "Settings"), Icons.Filled.Settings, listOf(Color.Transparent, Color.Transparent), small = true) { vm.push(Screen.Settings) }
        GlowButton(L.t("حول البرنامج", "About"), Icons.Filled.Info, listOf(Color.Transparent, Color.Transparent), small = true) { about = true }
    }
    if (about) {
        val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?" }
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text("NEW LIFE TV") },
            text = { Text(L.t("الإصدار ", "Version ") + ver + "\n" + L.t("للاستخدام الشخصي", "For personal use")) },
            confirmButton = { TextButton(onClick = { about = false }) { Text("OK") } },
        )
    }
}
