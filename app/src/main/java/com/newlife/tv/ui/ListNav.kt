package com.newlife.tv.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newlife.tv.data.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Easier movement in long lists (groups, channels, posters):
 *  - every list remembers where it was (scroll + the row that had the focus), per group;
 *  - Start / Page back / Middle / Page forward / End buttons with "position / total";
 *  - remote keys CH+/CH−, Page Up/Down, ⏪/⏩ jump one page;
 *  - Up on the first row goes to the last one, Down on the last row goes back to the first.
 */
class ListNav(val vm: MainViewModel, val key: String, private val scope: CoroutineScope) {
    var list: LazyListState? = null
    var grid: LazyGridState? = null
    var count: Int = 0
    /** Channel number typed on the remote → position in the list (null = not found). */
    var indexOfNumber: ((Int) -> Int?)? = null
    private var digits = ""
    private var digitJob: kotlinx.coroutines.Job? = null

    private fun typeDigit(d: Int) {
        val find = indexOfNumber ?: return
        if (digits.length >= 5) digits = ""
        digits += d
        vm.toast = "▶ $digits"
        digitJob?.cancel()
        digitJob = scope.launch {
            delay(1300)
            val n = digits.toIntOrNull(); digits = ""
            val i = n?.let(find)
            if (i != null) jump(i) else vm.toast = L.t("لا توجد قناة بهذا الرقم", "No channel with this number")
        }
    }

    private val first: Int get() = list?.firstVisibleItemIndex ?: grid?.firstVisibleItemIndex ?: 0
    private val visible: Int
        get() = (list?.layoutInfo?.visibleItemsInfo?.size ?: grid?.layoutInfo?.visibleItemsInfo?.size ?: 1).coerceAtLeast(1)

    /** Scrolls to [index] and moves the focus there. */
    fun jump(index: Int) {
        if (count <= 0) return
        val i = index.coerceIn(0, count - 1)
        scope.launch {
            list?.scrollToItem(i)
            grid?.scrollToItem(i)
            vm.pendingFocus[key] = i
        }
    }

    fun page(dir: Int) {
        val from = vm.focusIndex[key] ?: first
        jump(from + dir * (visible - 1).coerceAtLeast(1))
    }

    /** Remote keys for the whole list (put on the list container). */
    val keys: Modifier = Modifier.onPreviewKeyEvent { ev ->
        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (ev.key) {
            Key.PageDown, Key.ChannelDown, Key.MediaFastForward -> { page(+1); true }
            Key.PageUp, Key.ChannelUp, Key.MediaRewind -> { page(-1); true }
            Key.MoveHome -> { jump(0); true }
            Key.MoveEnd -> { jump(count - 1); true }
            else -> {
                val d = digitOf(ev.key)
                if (d != null && indexOfNumber != null) { typeDigit(d); true } else false
            }
        }
    }
}

private fun digitOf(k: Key): Int? = when (k) {
    Key.Zero, Key.NumPad0 -> 0; Key.One, Key.NumPad1 -> 1; Key.Two, Key.NumPad2 -> 2; Key.Three, Key.NumPad3 -> 3
    Key.Four, Key.NumPad4 -> 4; Key.Five, Key.NumPad5 -> 5; Key.Six, Key.NumPad6 -> 6; Key.Seven, Key.NumPad7 -> 7
    Key.Eight, Key.NumPad8 -> 8; Key.Nine, Key.NumPad9 -> 9
    else -> null
}

@Composable
fun rememberListNav(vm: MainViewModel, key: String, count: Int): ListNav {
    val scope = rememberCoroutineScope()
    val nav = remember(key) { ListNav(vm, key, scope) }
    nav.count = count
    // coming back to this list: put the focus where it was
    LaunchedEffect(key) { vm.focusIndex[key]?.let { if (it < count) vm.pendingFocus[key] = it } }
    return nav
}

/** A LazyListState that starts where this list was left last time. */
@Composable
fun rememberSavedList(vm: MainViewModel, key: String): LazyListState {
    val state = remember(key) {
        val saved = vm.listPos[key]
        LazyListState(saved?.first ?: 0, saved?.second ?: 0)
    }
    DisposableEffect(key) { onDispose { vm.listPos[key] = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset } }
    return state
}

@Composable
fun rememberSavedGrid(vm: MainViewModel, key: String): LazyGridState {
    val state = remember(key) {
        val saved = vm.listPos[key]
        LazyGridState(saved?.first ?: 0, saved?.second ?: 0)
    }
    DisposableEffect(key) { onDispose { vm.listPos[key] = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset } }
    return state
}

/**
 * Put on each row (before tvClick): remembers the focused row, restores the focus when asked,
 * and wraps Up on the first row / Down on the last row (lists only, [wrap] = true).
 */
@Composable
fun Modifier.navItem(nav: ListNav, index: Int, wrap: Boolean = true, pageLeftRight: Boolean = wrap): Modifier {
    val req = remember { FocusRequester() }
    val target = nav.vm.pendingFocus[nav.key]
    if (target == index) LaunchedEffect(target) {
        delay(40)
        runCatching { req.requestFocus() }
        nav.vm.pendingFocus.remove(nav.key)
    }
    return this
        .focusRequester(req)
        .onFocusChanged { if (it.isFocused) nav.vm.focusIndex[nav.key] = index }
        .onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown || nav.count < 2) return@onPreviewKeyEvent false
            when {
                wrap && ev.key == Key.DirectionUp && index == 0 -> { nav.jump(nav.count - 1); true }
                wrap && ev.key == Key.DirectionDown && index == nav.count - 1 -> { nav.jump(0); true }
                // ► = next page, ◄ = previous page (while the names are shown)
                pageLeftRight && ev.key == Key.DirectionRight -> { nav.page(+1); true }
                pageLeftRight && ev.key == Key.DirectionLeft -> { nav.page(-1); true }
                else -> false
            }
        }
}

/** True on phones / tablets (touch); false on Android boxes and TVs driven by a remote. */
@Composable
fun touchUi(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val mode = com.newlife.tv.data.ProfileStore.settings.value.deviceMode
    return remember(mode) {
        val m = if (mode == "auto" || mode.isBlank()) com.newlife.tv.player.DeviceProfile.detect(ctx) else mode
        m == com.newlife.tv.player.DeviceProfile.MOBILE
    }
}

/** ⏮ Start • ⏪ Page • ◉ Middle • Page ⏩ • End ⏭  and "position / total". */
@Composable
fun ListNavBar(nav: ListNav, state: LazyListState? = null, grid: LazyGridState? = null) {
    // box / TV: the remote does it (◄ ► = one page, CH± too) — the buttons only on touch screens
    if (nav.count < 12 || !touchUi()) return
    val pos by remember(state, grid) {
        derivedStateOf { (state?.firstVisibleItemIndex ?: grid?.firstVisibleItemIndex ?: 0) + 1 }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        NavBtn(L.t("⏮ البداية", "⏮ Start")) { nav.jump(0) }
        NavBtn(L.t("⏪ صفحة", "⏪ Page")) { nav.page(-1) }
        NavBtn(L.t("◉ الوسط", "◉ Middle")) { nav.jump(nav.count / 2) }
        NavBtn(L.t("صفحة ⏩", "Page ⏩")) { nav.page(+1) }
        NavBtn(L.t("النهاية ⏭", "End ⏭")) { nav.jump(nav.count - 1) }
        Text("$pos / ${nav.count}", color = Palette.Text2, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun NavBtn(text: String, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.focusRing(RoundedCornerShape(8.dp))) { Text(text, fontSize = 13.sp, color = Palette.Accent) }
}
