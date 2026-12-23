package com.newlife.tv.player

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.media.AudioFormat
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import com.newlife.tv.data.L
import com.newlife.tv.data.AppSettings

/**
 * Who is running the app (phone / Android box / Android TV) and what it can do,
 * and the best settings for picture and sound on it.
 */
object DeviceProfile {
    const val MOBILE = "mobile"
    const val BOX = "box"
    const val TV = "tv"

    /** Guess from the device itself. */
    fun detect(ctx: Context): String {
        val pm = ctx.packageManager
        val ui = ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val tvMode = ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            pm.hasSystemFeature("android.software.leanback") || pm.hasSystemFeature("android.hardware.type.television")
        val touch = pm.hasSystemFeature("android.hardware.touchscreen")
        if (!tvMode && touch) return MOBILE
        if (!tvMode) return MOBILE
        // a TV set has its own panel / tuner; a box only sends HDMI out
        val tvMakers = listOf("samsung", "lg", "sony", "tcl", "hisense", "philips", "sharp", "panasonic", "xiaomi", "toshiba", "skyworth")
        val maker = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        val tuner = pm.hasSystemFeature("android.hardware.tv.tuner") || pm.hasSystemFeature("android.software.live_tv")
        val boxChip = listOf("allwinner", "amlogic", "rockchip", "realtek", "hisilicon", "sunxi").any { it in (maker + " " + Build.HARDWARE.lowercase() + " " + Build.BOARD.lowercase()) }
        return if (!boxChip && (tuner || tvMakers.any { it in maker })) TV else BOX
    }

    /** The mode in use: chosen in the settings, or detected. */
    fun mode(ctx: Context, s: AppSettings): String = if (s.deviceMode in listOf(MOBILE, BOX, TV)) s.deviceMode else detect(ctx)

    fun label(mode: String) = when (mode) {
        MOBILE -> L.t("📱 موبايل", "📱 Phone")
        TV -> L.t("📺 تلفزيون أندرويد", "📺 Android TV")
        else -> L.t("📦 بوكس أندرويد", "📦 Android box")
    }

    fun ramMb(ctx: Context): Long = runCatching {
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        mi.totalMem / 1048576
    }.getOrDefault(2048)

    /** Sound formats the HDMI receiver / TV accepts as they are (passthrough). */
    @OptIn(UnstableApi::class)
    fun passthrough(ctx: Context): List<String> = runCatching {
        val caps = AudioCapabilities.getCapabilities(ctx)
        buildList {
            if (caps.supportsEncoding(AudioFormat.ENCODING_AC3)) add("AC3")
            if (caps.supportsEncoding(AudioFormat.ENCODING_E_AC3)) add("E-AC3")
            if (Build.VERSION.SDK_INT >= 28 && caps.supportsEncoding(AudioFormat.ENCODING_E_AC3_JOC)) add("Atmos")
            if (caps.supportsEncoding(AudioFormat.ENCODING_DTS)) add("DTS")
            if (caps.supportsEncoding(AudioFormat.ENCODING_DTS_HD)) add("DTS-HD")
            if (Build.VERSION.SDK_INT >= 25 && caps.supportsEncoding(AudioFormat.ENCODING_DOLBY_TRUEHD)) add("TrueHD")
            add("${caps.maxChannelCount}ch")
        }
    }.getOrDefault(emptyList())

    private fun boxChip(): Boolean = listOf("allwinner", "amlogic", "rockchip", "sunxi", "realtek")
        .any { it in (Build.MANUFACTURER + Build.BRAND + Build.HARDWARE + Build.BOARD).lowercase() }

    /** Best settings for picture and sound on this device (only the playback related ones change). */
    fun optimal(ctx: Context, s: AppSettings, mode: String = mode(ctx, s)): AppSettings {
        val ram = ramMb(ctx)
        val free = runCatching { ctx.cacheDir.usableSpace / 1048576 }.getOrDefault(4000)
        val best = DeviceCaps.bestHeight(ctx)
        return s.copy(
            deviceMode = mode,
            // boxes of these chips show 4K / 8K reliably only through ExoPlayer's direct (tunneled) path
            playerEngine = "auto",
            // both made the picture black or small in a corner on Allwinner boxes: off by default,
            // the normal path (like MyTV / Vimu) is used
            tunnelUhd = false,
            autoFrameRate = false,
            // more memory -> longer buffer (fewer stops), small boxes keep it short
            bufferSeconds = when { ram >= 3500 -> 30; ram >= 1800 -> 20; else -> 10 },
            timeshift = free > 3000,
            timeshiftMinutes = when { free > 20000 -> 120; free > 8000 -> 90; free > 3000 -> 60; else -> 15 },
            touchGestures = mode == MOBILE,
            setupDone = true,
        )
    }

    /** One-screen summary of the device (Settings / Doctor / first start). */
    fun summary(ctx: Context, s: AppSettings): String {
        val m = mode(ctx, s)
        val pt = passthrough(ctx)
        return buildString {
            append(label(m)).append("  •  ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append("  •  Android ").append(Build.VERSION.RELEASE).append("  •  RAM ").append(ramMb(ctx)).append(" MB\n")
            append(DeviceCaps.profileText(ctx)).append('\n')
            append(L.t("الصوت عبر HDMI: ", "HDMI sound: ")).append(pt.joinToString(" • ").ifBlank { "PCM" })
        }
    }
}
