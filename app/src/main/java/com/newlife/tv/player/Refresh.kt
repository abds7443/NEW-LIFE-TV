package com.newlife.tv.player

import android.app.Activity
import android.os.Build
import android.view.Display

/**
 * Screen refresh rate vs. video frame rate.
 * A TV channel is 25 / 30 fps (or 50 / 60 fields). The app cannot invent the missing frames,
 * but it can show every real frame evenly: the screen runs at an exact multiple of the video
 * (25 → 50 Hz, 30 → 60 Hz, 24 → 120/144 Hz) — no judder. Menus use the highest rate (120/144 Hz phones).
 */
object Refresh {
    private val standard = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 48f, 50f, 59.94f, 60f, 100f, 120f)

    /** Nearest standard frame rate, or 0 when the measurement is not usable. */
    fun normalize(fps: Float): Float {
        if (fps <= 1f) return 0f
        val best = standard.minByOrNull { kotlin.math.abs(it - fps) } ?: return 0f
        return if (kotlin.math.abs(best - fps) / best < 0.08f) best else 0f
    }

    private fun modes(a: Activity): Pair<Display.Mode, List<Display.Mode>>? {
        if (Build.VERSION.SDK_INT < 23) return null
        @Suppress("DEPRECATION") val d = a.windowManager.defaultDisplay ?: return null
        val wantId = a.window.attributes.preferredDisplayModeId
        val base = d.supportedModes.firstOrNull { it.modeId == wantId } ?: d.mode
        val same = d.supportedModes.filter { it.physicalWidth == base.physicalWidth && it.physicalHeight == base.physicalHeight }
        return base to same
    }

    /** Menus / phones: the highest refresh rate at the current resolution. */
    fun maxForUi(a: Activity) {
        runCatching {
            val (base, same) = modes(a) ?: return
            val top = same.maxByOrNull { it.refreshRate } ?: return
            if (top.modeId != base.modeId || a.window.attributes.preferredDisplayModeId == 0)
                a.window.attributes = a.window.attributes.also { it.preferredDisplayModeId = top.modeId }
        }
    }

    /**
     * Video: highest rate that is an exact multiple of [fps] (fallback: highest rate).
     * Returns the chosen Hz when the screen mode was changed, else null.
     */
    fun forVideo(a: Activity, fps: Float, max: Boolean): Float? = runCatching {
        val (base, same) = modes(a) ?: return null
        val top = same.maxByOrNull { it.refreshRate } ?: return null
        val pick = if (max || fps <= 0f) top else same.filter {
            val k = it.refreshRate / fps
            k >= 0.97f && kotlin.math.abs(k - kotlin.math.round(k)) < 0.03f
        }.maxByOrNull { it.refreshRate } ?: top
        @Suppress("DEPRECATION") val cur = a.windowManager.defaultDisplay.mode
        if (pick.modeId == cur.modeId && pick.modeId == a.window.attributes.preferredDisplayModeId) return null
        a.window.attributes = a.window.attributes.also { it.preferredDisplayModeId = pick.modeId }
        if (pick.modeId == cur.modeId) null else pick.refreshRate
    }.getOrNull()

    fun currentHz(a: Activity): Float = runCatching {
        @Suppress("DEPRECATION") a.windowManager.defaultDisplay.refreshRate
    }.getOrDefault(0f)
}
