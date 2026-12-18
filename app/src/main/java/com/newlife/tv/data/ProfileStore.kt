package com.newlife.tv.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow

/** Persists subscriptions, favourites, settings and scheduled recordings. */
object ProfileStore {
    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    val favorites = MutableStateFlow<List<Favorite>>(emptyList())
    val settings = MutableStateFlow(AppSettings())
    val schedules = MutableStateFlow<List<ScheduledRecording>>(emptyList())
    val parental = MutableStateFlow(Parental())
    /** Channel check results: channel key -> true (works) / false (dead). */
    val health = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** Movies / episodes in progress and recently watched channels (newest first). */
    val history = MutableStateFlow<List<WatchItem>>(emptyList())
    val reminders = MutableStateFlow<List<Reminder>>(emptyList())

    @Synchronized
    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("newlife_tv", Context.MODE_PRIVATE)
        profiles.value = read("profiles", object : TypeToken<List<Profile>>() {}) ?: emptyList()
        favorites.value = read("favorites", object : TypeToken<List<Favorite>>() {}) ?: emptyList()
        settings.value = read("settings", object : TypeToken<AppSettings>() {}) ?: AppSettings()
        schedules.value = read("schedules", object : TypeToken<List<ScheduledRecording>>() {}) ?: emptyList()
        parental.value = read("parental", object : TypeToken<Parental>() {}) ?: Parental()
        health.value = read("health", object : TypeToken<Map<String, Boolean>>() {}) ?: emptyMap()
        history.value = read("history", object : TypeToken<List<WatchItem>>() {}) ?: emptyList()
        reminders.value = (read("reminders", object : TypeToken<List<Reminder>>() {}) ?: emptyList())
            .filter { it.start > System.currentTimeMillis() - 3_600_000 }
        L.arabic = settings.value.arabic
    }

    private fun <T> read(key: String, type: TypeToken<T>): T? {
        val json = prefs.getString(key, null) ?: return null
        return runCatching { gson.fromJson<T>(json, type.type) }.getOrNull()
    }

    private fun write(key: String, value: Any) {
        prefs.edit().putString(key, gson.toJson(value)).apply()
    }

    // ---------------- profiles ----------------
    fun saveProfile(p: Profile) {
        val list = profiles.value.toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list[i] = p else list.add(p)
        profiles.value = list
        write("profiles", list)
    }

    fun deleteProfile(id: String) {
        profiles.value = profiles.value.filterNot { it.id == id }
        favorites.value = favorites.value.filterNot { it.profileId == id }
        history.value = history.value.filterNot { it.profileId == id }
        write("history", history.value)
        health.value = health.value.filterKeys { !it.startsWith("$id|") }
        write("health", health.value)
        write("profiles", profiles.value)
        write("favorites", favorites.value)
    }

    fun touch(id: String) {
        profiles.value.firstOrNull { it.id == id }?.let { saveProfile(it.copy(lastUsed = System.currentTimeMillis())) }
    }

    fun profile(id: String): Profile? =
        if (id == AllServers.ID) AllServers.profile() else profiles.value.firstOrNull { it.id == id }

    // ---------------- history (continue watching / recent channels) ----------------
    /** Saves [item]; movies watched past 95% leave "continue watching". */
    fun putHistory(item: WatchItem) {
        val done = item.entry.kind != ContentKind.LIVE && item.duration > 0 && item.position > item.duration * 0.95
        val rest = history.value.filterNot { it.key == item.key }
        val list = if (done) rest else listOf(item.copy(updated = System.currentTimeMillis())) + rest
        // keep at most 40 channels and 60 movies/episodes
        val live = list.filter { it.entry.kind == ContentKind.LIVE }.take(40)
        val other = list.filter { it.entry.kind != ContentKind.LIVE }.take(60)
        history.value = list.filter { it in live || it in other }
        write("history", history.value)
    }

    fun findHistory(key: String): WatchItem? = history.value.firstOrNull { it.key == key }

    fun removeHistory(key: String) {
        history.value = history.value.filterNot { it.key == key }
        write("history", history.value)
    }

    fun clearHistory() {
        history.value = emptyList()
        write("history", history.value)
    }

    // ---------------- programme reminders ----------------
    fun addReminder(r: Reminder) {
        reminders.value = reminders.value.filterNot { it.id == r.id } + r
        write("reminders", reminders.value)
    }

    fun removeReminder(id: Int) {
        reminders.value = reminders.value.filterNot { it.id == id }
        write("reminders", reminders.value)
    }

    // ---------------- favourites ----------------
    private fun key(e: MediaEntry) = "${e.kind}|${e.id}"

    fun favoriteKeys(profileId: String): Set<String> =
        favorites.value.filter { it.profileId == profileId }.map { key(it.entry) }.toSet()

    fun isFavorite(profileId: String, e: MediaEntry) = favorites.value.any { it.profileId == profileId && key(it.entry) == key(e) }

    fun toggleFavorite(profileId: String, e: MediaEntry): Boolean {
        val exists = isFavorite(profileId, e)
        favorites.value = if (exists) favorites.value.filterNot { it.profileId == profileId && key(it.entry) == key(e) }
        else favorites.value + Favorite(profileId, e)
        write("favorites", favorites.value)
        return !exists
    }

    fun keyOf(e: MediaEntry) = key(e)

    // ---------------- settings ----------------
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settings.value = transform(settings.value)
        L.arabic = settings.value.arabic
        write("settings", settings.value)
    }

    // ---------------- schedules ----------------
    fun addSchedule(s: ScheduledRecording) {
        schedules.value = schedules.value + s
        write("schedules", schedules.value)
    }

    fun updateSchedule(id: String, status: String) {
        schedules.value = schedules.value.map { if (it.id == id) it.copy(status = status) else it }
        write("schedules", schedules.value)
    }

    fun removeSchedule(id: String) {
        schedules.value = schedules.value.filterNot { it.id == id }
        write("schedules", schedules.value)
    }

    // ---------------- backup ----------------
    fun exportJson(): String =
        gson.toJson(Backup(profiles = profiles.value, favorites = favorites.value, settings = settings.value))

    /** Merges a backup; returns number of profiles imported. */
    fun importJson(json: String): Int {
        val b = gson.fromJson(json, Backup::class.java) ?: return 0
        var n = 0
        b.profiles.forEach { saveProfile(it); n++ }
        val merged = (favorites.value + b.favorites).distinctBy { it.profileId + key(it.entry) }
        favorites.value = merged
        write("favorites", merged)
        return n
    }

    // ---------------- parental control ----------------
    fun catKey(profileId: String, kind: ContentKind, id: String) = "$profileId|$kind|cat|$id"
    fun chKey(profileId: String, e: MediaEntry) = "$profileId|${e.kind}|ch|${e.id}"

    fun checkParentalPin(pin: String) = pin == settings.value.parentalPin || Pins.isMaster(pin)

    fun setLocked(key: String, locked: Boolean) {
        val p = parental.value
        parental.value = p.copy(locked = if (locked) (p.locked + key).distinct() else p.locked - key)
        write("parental", parental.value)
    }

    fun setHidden(keys: Collection<String>, hidden: Boolean) {
        val p = parental.value
        parental.value = p.copy(hidden = if (hidden) (p.hidden + keys).distinct() else p.hidden - keys.toSet())
        write("parental", parental.value)
    }

    fun putHealth(results: Map<String, Boolean>) {
        health.value = health.value + results
        write("health", health.value)
    }

    /** Forgets the check results of one server (its channels show again, unchecked). */
    fun clearHealthFor(profileId: String) {
        health.value = health.value.filterKeys { !it.startsWith("$profileId|") }
        write("health", health.value)
    }

    fun clearHealth(keys: Collection<String>? = null) {
        health.value = if (keys == null) emptyMap() else health.value - keys.toSet()
        write("health", health.value)
    }

    fun clearLocks() {
        parental.value = parental.value.copy(locked = emptyList())
        write("parental", parental.value)
    }
}
