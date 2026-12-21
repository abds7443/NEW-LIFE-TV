package com.newlife.tv.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** One problem seen by the app (crash, playback, connection…), kept for the Doctor report. */
data class LogEntry(
    val time: Long = 0L,
    /** crash, player, connect, play, network, memory */
    val area: String = "",
    val message: String = "",
    val detail: String = "",
    val server: String = "",
)

/** Small persistent journal of errors (last 150), read by the Doctor report. */
object ErrorLog {
    private const val MAX = 150
    private lateinit var prefs: SharedPreferences
    private val gson = Gson()
    val entries = MutableStateFlow<List<LogEntry>>(emptyList())

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("doctor", Context.MODE_PRIVATE)
        entries.value = runCatching {
            gson.fromJson<List<LogEntry>>(prefs.getString("log", "[]"), object : TypeToken<List<LogEntry>>() {}.type)
        }.getOrNull().orEmpty()
        // a crash is written to a file while the app dies: bring it into the journal at the next start
        runCatching {
            val f = File(ctx.filesDir, "last_crash.txt")
            if (f.exists() && f.lastModified() > prefs.getLong("crash_seen", 0L)) {
                val text = f.readText()
                val cause = text.lines().firstOrNull { it.contains("Exception") || it.contains("Error") }?.trim() ?: "Crash"
                add(LogEntry(f.lastModified(), "crash", cause.take(200), text.take(4000)))
                prefs.edit().putLong("crash_seen", f.lastModified()).apply()
            }
        }
    }

    fun log(area: String, message: String, detail: String = "", server: String = "") {
        if (!::prefs.isInitialized) return
        add(LogEntry(System.currentTimeMillis(), area, message.take(300), hideSecrets(detail).take(2000), server))
    }

    @Synchronized
    private fun add(e: LogEntry) {
        // the same problem repeated within a minute is counted once
        val last = entries.value.firstOrNull()
        if (last != null && last.area == e.area && last.message == e.message && e.time - last.time < 60_000) return
        entries.value = (listOf(e) + entries.value).take(MAX)
        runCatching { prefs.edit().putString("log", gson.toJson(entries.value)).apply() }
    }

    fun clear() {
        entries.value = emptyList()
        if (::prefs.isInitialized) prefs.edit().putString("log", "[]").apply()
    }

    /** Users / passwords / tokens inside links are replaced before saving or sharing. */
    fun hideSecrets(s: String): String = s
        .replace(Regex("(?i)(username|password|token|play_token|mac)=([^&\\s]+)"), "$1=***")
        .replace(Regex("(?i)/(live|movie|series|timeshift)/([^/\\s]+)/([^/\\s]+)/"), "/$1/***/***/")
}
