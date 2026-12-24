package com.newlife.tv.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow

/** Persists subscriptions, favourites, settings and scheduled recordings. */
object ProfileStore {
    private lateinit var prefs: SharedPreferences
    private lateinit var filesDir: java.io.File

    /** Folder of the playlists imported from TXT / M3U files. */
    fun playlistDir(): java.io.File = java.io.File(filesDir, "playlists").apply { mkdirs() }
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
    /** Names chosen by the user: "server|kind|ch|id" or "server|kind|cat|id" -> new name. */
    val names = MutableStateFlow<Map<String, String>>(emptyMap())

    @Synchronized
    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("newlife_tv", Context.MODE_PRIVATE)
        filesDir = ctx.applicationContext.filesDir
        profiles.value = read("profiles", object : TypeToken<List<Profile>>() {}) ?: emptyList()
        favorites.value = read("favorites", object : TypeToken<List<Favorite>>() {}) ?: emptyList()
        settings.value = read("settings", object : TypeToken<AppSettings>() {}) ?: AppSettings()
        schedules.value = read("schedules", object : TypeToken<List<ScheduledRecording>>() {}) ?: emptyList()
        parental.value = read("parental", object : TypeToken<Parental>() {}) ?: Parental()
        health.value = read("health", object : TypeToken<Map<String, Boolean>>() {}) ?: emptyMap()
        history.value = read("history", object : TypeToken<List<WatchItem>>() {}) ?: emptyList()
        reminders.value = (read("reminders", object : TypeToken<List<Reminder>>() {}) ?: emptyList())
            .filter { it.start > System.currentTimeMillis() - 3_600_000 }
        names.value = read("names", object : TypeToken<Map<String, String>>() {}) ?: emptyMap()
        L.arabic = settings.value.arabic
    }

    // ---------------- names chosen by the user ----------------
    fun nameFor(key: String): String? = names.value[key]
    fun setName(key: String, name: String?) {
        names.value = if (name.isNullOrBlank()) names.value - key else names.value + (key to name.trim())
        write("names", names.value)
    }

    private fun <T> read(key: String, type: TypeToken<T>): T? {
        val json = prefs.getString(key, null) ?: return null
        return runCatching { gson.fromJson<T>(json, type.type) }.getOrNull()
    }

    private fun write(key: String, value: Any) {
        prefs.edit().putString(key, gson.toJson(value)).apply()
        // servers, favourites and settings are copied to the safe backup automatically
        if (key == "profiles" || key == "favorites" || key == "settings") BackupVault.schedule()
    }

    // ---------------- profiles ----------------
    fun saveProfile(p0: Profile) {
        val p = cleanLogin(p0)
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

    /**
     * Fixes logins copied from provider messages: "username=abc" → "abc", spaces removed,
     * and for Xtream the server keeps only http(s)://host:port.
     */
    fun cleanLogin(p: Profile): Profile {
        fun strip(v: String, key: String): String {
            val t = v.trim()
            // "?username=abc&" or "…&password=xyz&type=…" pasted into the box: keep only the value
            Regex("(?i)(?:^|[?&\\s])$key\\s*[=:]\\s*([^&\\s]+)").find(t)?.let { return it.groupValues[1].trim() }
            return t.trim('?', '&', ' ')
        }
        var url = p.portalUrl.trim()
        if (p.type == ProfileType.XTREAM && url.isNotEmpty()) {
            if (!url.contains("://")) url = "http://$url"
            val scheme = url.substringBefore("://")
            url = scheme + "://" + url.substringAfter("://").substringBefore('/').substringBefore('?')
        }
        return p.copy(
            portalUrl = url,
            username = strip(strip(p.username, "username"), "user"),
            password = strip(strip(p.password, "password"), "pass"),
        )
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

    /** The favourite lists (0..15) [e] is in. */
    fun favoriteLists(profileId: String, e: MediaEntry): Set<Int> =
        favorites.value.filter { it.profileId == profileId && key(it.entry) == key(e) }.map { it.list }.toSet()

    /** Adds to / removes from one list ([list] = null: removes from every list, or adds to list 1). */
    fun toggleFavorite(profileId: String, e: MediaEntry, list: Int? = null): Boolean {
        val same = { f: Favorite -> f.profileId == profileId && key(f.entry) == key(e) && (list == null || f.list == list) }
        val exists = favorites.value.any(same)
        favorites.value = if (exists) favorites.value.filterNot(same)
        else favorites.value + Favorite(profileId, e, list ?: 0)
        write("favorites", favorites.value)
        return !exists
    }

    /** New name of a channel / movie shown in the favourites too. */
    fun renameInFavorites(profileId: String, e: MediaEntry, title: String) {
        favorites.value = favorites.value.map { if (it.profileId == profileId && key(it.entry) == key(e)) it.copy(entry = it.entry.copy(title = title)) else it }
        write("favorites", favorites.value)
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
    fun exportJson(): String {
        val dir = playlistDir().absolutePath
        val files = profiles.value.filter { it.portalUrl.startsWith(dir) }.mapNotNull { p ->
            val f = java.io.File(p.portalUrl)
            runCatching { f.name to f.readText() }.getOrNull()?.takeIf { it.second.length < 8_000_000 }
        }.toMap()
        return gson.toJson(Backup(profiles = profiles.value, favorites = favorites.value, settings = settings.value, files = files))
    }

    /** Merges a backup; returns number of profiles imported. */
    fun importJson(json: String): Int {
        val b = gson.fromJson(json, Backup::class.java) ?: return 0
        // imported playlists come back into this installation's folder
        val dir = playlistDir()
        b.files.orEmpty().forEach { (name, text) -> runCatching { java.io.File(dir, name.substringAfterLast('/')).writeText(text) } }
        var n = 0
        b.profiles.forEach { p ->
            val fixed = if (p.portalUrl.contains("/playlists/") && b.files.orEmpty().containsKey(p.portalUrl.substringAfterLast('/')))
                p.copy(portalUrl = java.io.File(dir, p.portalUrl.substringAfterLast('/')).absolutePath) else p
            saveProfile(fixed); n++
        }
        val merged = (favorites.value + b.favorites).distinctBy { it.profileId + key(it.entry) + "#" + it.list }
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
