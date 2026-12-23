package com.newlife.tv.player

import android.content.Context
import com.newlife.tv.data.PlayRequest

/**
 * Remembers, per channel / movie, the player that really showed the picture on this device
 * (ExoPlayer, ExoPlayer direct / tunneled, VLC or the external player), so the next time it
 * opens straight with the right one instead of trying again.
 */
object PlayMemory {
    const val EXO_TUNNEL = "exo_tunnel"
    const val EXTERNAL = "external"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("play_memory", Context.MODE_PRIVATE)

    /** Stable key: the link without user / password and without the file type. */
    private fun key(r: PlayRequest): String {
        val u = r.url.substringBefore('?')
        val tail = u.substringAfterLast('/').substringBefore('.')
        val kind = when { "/movie/" in u -> "m"; "/series/" in u -> "s"; else -> "l" }
        return "$kind:${u.substringAfter("://").substringBefore('/')}:$tail:${r.title.take(40)}"
    }

    fun get(ctx: Context, r: PlayRequest): String? = runCatching { prefs(ctx).getString(key(r), null) }.getOrNull()

    fun put(ctx: Context, r: PlayRequest, how: String) {
        if (r.url.startsWith("http://127.0.0.1")) return
        runCatching {
            val p = prefs(ctx)
            if (p.all.size > 3000) p.edit().clear().apply()
            p.edit().putString(key(r), how).apply()
        }
    }

    fun forget(ctx: Context, r: PlayRequest) { runCatching { prefs(ctx).edit().remove(key(r)).apply() } }

    fun clearAll(ctx: Context) { runCatching { prefs(ctx).edit().clear().apply() } }
}
