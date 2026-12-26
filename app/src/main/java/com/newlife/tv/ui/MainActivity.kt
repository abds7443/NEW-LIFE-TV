package com.newlife.tv.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import com.newlife.tv.data.L
import com.newlife.tv.data.ProfileStore

class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()

    /**
     * Compose bug on some TV boxes: a remote key pressed while a screen / dialog is changing throws
     * "Dispatching key event while focus system is invalidated" and closed the app.
     * The key is simply ignored instead (the next press works normally).
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        try { super.dispatchKeyEvent(event) } catch (e: IllegalStateException) {
            if (e.message?.contains("focus", ignoreCase = true) == true) true else throw e
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ProfileStore.init(this)
        // menus at the screen's highest refresh rate (120 / 144 Hz phones and tablets)
        if (ProfileStore.settings.value.motionMode != "off") com.newlife.tv.player.Refresh.maxForUi(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // one-time fix: HDMI mode switching and the direct video path made 4K black or small in a
        // corner on Allwinner boxes -> turned off for everybody once (can be turned on again)
        runCatching {
            val mg = getSharedPreferences("migrations", MODE_PRIVATE)
            if (!mg.getBoolean("hevc10_v2", false)) {
                // saved players were chosen while the app refused 10-bit HEVC: start clean
                getSharedPreferences("play_memory", MODE_PRIVATE).edit().clear().apply()
                mg.edit().putBoolean("hevc10_v2", true).apply()
            }
            if (!mg.getBoolean("uhd_safe_v1", false)) {
                ProfileStore.updateSettings { it.copy(tunnelUhd = false, autoFrameRate = false) }
                getSharedPreferences("play_memory", MODE_PRIVATE).edit().clear().apply()
                mg.edit().putBoolean("uhd_safe_v1", true).apply()
            }
            if (!mg.getBoolean("play_memory_v3", false)) {
                // VLC / direct mode were remembered for 4K channels although the screen stayed black
                getSharedPreferences("play_memory", MODE_PRIVATE).edit().clear().apply()
                mg.edit().putBoolean("play_memory_v3", true).apply()
            }
        }
        // device answer remembered apart from the settings: put it back if a backup restore removed it
        runCatching {
            val sp = getSharedPreferences("device_setup", MODE_PRIVATE)
            val m = sp.getString("mode", null)
            if (sp.getBoolean("done", false) && m != null && !ProfileStore.settings.value.setupDone)
                ProfileStore.updateSettings { it.copy(deviceMode = m, setupDone = true) }
        }
        // phone: the app's TV-style layout is used in landscape
        if (com.newlife.tv.player.DeviceProfile.mode(this, ProfileStore.settings.value) == com.newlife.tv.player.DeviceProfile.MOBILE)
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        setContent { NewLifeTheme { AppRoot(vm) } }
        if (savedInstanceState == null) handleShare(intent)
        // Auto-connect the VPN if the user enabled it and already allowed the VPN permission.
        val st = ProfileStore.settings.value
        if (savedInstanceState == null && st.vpnAutoConnect && st.vpnConfigs.isNotEmpty() &&
            com.newlife.tv.net.VpnManager.permissionIntent(this) == null &&
            com.newlife.tv.net.VpnManager.state.value != com.newlife.tv.net.VpnManager.State.ON
        ) vm.vpnConnect()
    }

    override fun onResume() {
        super.onResume()
        vm.checkFindBetter()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** A link / text / TXT-M3U file shared to the app from another app: added as servers. */
    private fun handleShare(i: android.content.Intent?) {
        if (i?.action != android.content.Intent.ACTION_SEND) return
        val text = i.getStringExtra(android.content.Intent.EXTRA_TEXT)
        @Suppress("DEPRECATION")
        val stream = i.getParcelableExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM)
        when {
            !text.isNullOrBlank() -> vm.quickAdd(text, "", i.getStringExtra(android.content.Intent.EXTRA_SUBJECT).orEmpty())
            stream != null -> vm.importFile(stream, stream.lastPathSegment?.substringAfterLast('/') ?: "playlist")
        }
        i.action = null
    }
}

@Composable
fun AppRoot(vm: MainViewModel) {
    val ctx = LocalContext.current
    LaunchedEffect(vm.toast) {
        vm.toast?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.toast = null }
    }
    val dir = if (L.arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides dir) {
        Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
            // BACK never closes the app: only the Exit button does
            BackHandler {
                if (!vm.back()) vm.toast = L.t("للخروج من البرنامج استخدم زر ⏻ Exit", "Use the ⏻ Exit button to quit")
            }
            if (vm.appLocked) {
                LockScreen(vm)
            } else {
                if (vm.updateDialog) UpdateDialog(vm)
                val st by ProfileStore.settings.collectAsState()
                // asked once per device: the answer is remembered even if the settings are restored from a backup
                if (!st.setupDone && !deviceSetupRemembered(ctx)) DeviceSetupDialog()
                CrashReportDialog()
                when (val s = vm.screen) {
                    Screen.Profiles -> ProfilesScreen(vm)
                    is Screen.Edit -> ProfileEditor(vm, s.profile)
                    Screen.Home -> HomeScreen(vm)
                    is Screen.SeriesDetail -> SeriesScreen(vm, s.entry)
                    Screen.Settings -> SettingsPage(vm)
                    is Screen.Relax -> RelaxScreen(vm, s.sleep)
                    Screen.Doctor -> DoctorScreen(vm)
                    Screen.Gallery -> GalleryScreen(vm)
                }
                PinDialog(vm)
                ItemMenuDialog(vm)
                CategoryMenuDialog(vm)
                EditDialogs(vm)
            }
        }
    }
}

/** Shows the reason of the last crash (saved by NewLifeApp) with a button to copy it. */
@Composable
private fun CrashReportDialog() {
    val ctx = LocalContext.current
    val file = remember { java.io.File(ctx.filesDir, com.newlife.tv.NewLifeApp.CRASH_FILE) }
    var text by remember { mutableStateOf(if (file.exists()) runCatching { file.readText() }.getOrDefault("") else "") }
    if (text.isBlank()) return
    fun close() { file.delete(); text = "" }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { close() },
        title = { androidx.compose.material3.Text(L.t("أُغلق البرنامج بشكل مفاجئ في المرة السابقة", "The app closed unexpectedly last time")) },
        text = {
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
                androidx.compose.material3.Text(
                    L.t("انسخ التقرير وأرسله للمطوّر لإصلاح المشكلة:", "Copy this report and send it to the developer:"),
                    color = Palette.Text2,
                )
                androidx.compose.material3.Text(text.take(1500), fontSize = 11.sp)
            }
        },
        confirmButton = {
            NButton(L.t("نسخ التقرير", "Copy report"), primary = true) {
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("NEW LIFE TV crash", text))
                Toast.makeText(ctx, L.t("تم النسخ", "Copied"), Toast.LENGTH_SHORT).show()
                close()
            }
        },
        dismissButton = { NButton(L.t("إغلاق", "Close")) { close() } },
    )
}
