package com.newlife.tv.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.newlife.tv.data.AccountInfo
import com.newlife.tv.data.Category
import com.newlife.tv.data.ContentKind
import com.newlife.tv.data.EpgProgram
import com.newlife.tv.data.Episode
import com.newlife.tv.data.L
import com.newlife.tv.data.MediaEntry
import com.newlife.tv.data.PlayRequest
import com.newlife.tv.data.Profile
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.data.Pins
import com.newlife.tv.data.ProfileType
import com.newlife.tv.data.ScheduledRecording
import com.newlife.tv.data.Season
import com.newlife.tv.net.IptvProvider
import com.newlife.tv.net.ProviderFactory
import com.newlife.tv.net.ProviderPool
import com.newlife.tv.data.Favorite
import com.newlife.tv.data.LinkParser
import com.newlife.tv.data.BackupVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.newlife.tv.data.AllServers
import com.newlife.tv.data.WatchItem
import com.newlife.tv.data.Reminder
import com.newlife.tv.record.ReminderReceiver
import android.net.Uri
import com.newlife.tv.multi.MultiView
import com.newlife.tv.multi.MultiViewActivity
import com.newlife.tv.net.Session
import com.newlife.tv.net.SpeedTest
import com.newlife.tv.net.AppUpdater
import com.newlife.tv.net.StreamProbe
import com.newlife.tv.net.VpnManager
import com.newlife.tv.data.VpnConfig
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.newlife.tv.net.Xmltv
import com.newlife.tv.player.ExternalPlayer
import com.newlife.tv.player.PlayerActivity
import com.newlife.tv.record.RecordingScheduler
import com.newlife.tv.record.RecordingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Profiles : Screen
    data class Edit(val profile: Profile?) : Screen
    data object Home : Screen
    data class SeriesDetail(val entry: MediaEntry) : Screen
    data object Settings : Screen
    data class Relax(val sleep: Boolean) : Screen
    data object Doctor : Screen
    data object Gallery : Screen
}

/** A pending action waiting for the parental PIN (or the admin PIN when [admin]). */
class PinRequest(val title: String, val admin: Boolean = false, val onSuccess: () -> Unit)

enum class Section(val kind: ContentKind?) {
    HOME(null), LIVE(ContentKind.LIVE), VOD(ContentKind.VOD), SERIES(ContentKind.SERIES), GUIDE(ContentKind.LIVE),
    FAVORITES(null), SEARCH(null), RECORDINGS(null), SPEED(null), ACCOUNT(null), SETTINGS(null)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    // ---------------- navigation ----------------
    val stack = mutableStateListOf<Screen>(Screen.Profiles)
    val screen: Screen get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    // ---------------- connection ----------------
    var connecting by mutableStateOf(false); private set
    var connectingName by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null)
    var account by mutableStateOf<AccountInfo?>(null); private set

    /** Keeps the subscription end date of each server, shown on the server cards. */
    private fun rememberExpiry(profileId: String, info: AccountInfo?) {
        val exp = info?.fields?.firstOrNull { it.first == "تاريخ الانتهاء" || it.first.equals("Expiry", true) || it.first.contains("exp", true) }
            ?.second?.substringBefore(' ')?.takeIf { it.isNotBlank() } ?: return
        if (ProfileStore.nameFor("expiry|$profileId") != exp) ProfileStore.setName("expiry|$profileId", exp)
    }
    var activeProfile by mutableStateOf<Profile?>(null); private set
    var toast by mutableStateOf<String?>(null)
    private var connectJob: Job? = null

    // ---------------- content ----------------
    var section by mutableStateOf(Section.LIVE); private set
    val categories = mutableStateMapOf<ContentKind, List<Category>>()
    val selectedCat = mutableStateMapOf<ContentKind, String>()
    var entries by mutableStateOf<List<MediaEntry>>(emptyList()); private set
    var entriesKind by mutableStateOf<ContentKind?>(null); private set
    var loading by mutableStateOf(false); private set
    var focused by mutableStateOf<MediaEntry?>(null)
    var guideChannel by mutableStateOf<MediaEntry?>(null)
    var vodDialog by mutableStateOf<MediaEntry?>(null)
    val epg = mutableStateMapOf<String, List<EpgProgram>>()
    var seasons by mutableStateOf<List<Season>>(emptyList()); private set
    var seasonsLoading by mutableStateOf(false); private set
    var favKeys by mutableStateOf<Set<String>>(emptySet()); private set
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<MediaEntry>>(emptyList()); private set
    var searching by mutableStateOf(false); private set

    /** Lists already loaded; the least recently used are dropped so memory stays low with many servers. */
    private val cache = object : LinkedHashMap<String, List<MediaEntry>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MediaEntry>>?): Boolean =
            size > 8 || (size > 2 && values.sumOf { it.size } > 80_000)
    }
    private var loadJob: Job? = null
    private var epgJob: Job? = null
    private val provider: IptvProvider? get() = Session.provider
    private val ctx: Context get() = getApplication()

    // =============================================================== profiles
    fun connect(profile: Profile) {
        connectJob?.cancel()
        error = null
        connecting = true
        connectingName = profile.displayName()
        connectJob = viewModelScope.launch {
            try {
                Session.uaOverride = null
                val p = ProviderFactory.create(ctx, profile)
                val info = p.connect()
                Session.provider = p
                ProviderPool.put(p)
                activeProfile = profile
                account = info
                rememberExpiry(profile.id, info)
                ProfileStore.touch(profile.id)
                resetContent()
                favKeys = favKeysFor(profile.id)
                stack.clear(); stack.add(Screen.Profiles); stack.add(Screen.Home)
                homeRows.clear()
                selectSection(Section.HOME)
                afterConnect?.let { afterConnect = null; it() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e.message ?: e.javaClass.simpleName)
                com.newlife.tv.data.ErrorLog.log("connect", error ?: "", e.javaClass.simpleName, profile.displayName())
            } finally {
                connecting = false
            }
        }
    }

    /** Runs once after the next successful connection (used when a favourite belongs to another server). */
    private var afterConnect: (() -> Unit)? = null

    /** Bottom bar of the start screen: log in to [profile] and open [s] (Live TV, Movies…). */
    fun connectThenOpen(profile: Profile, s: Section) {
        if (activeProfile?.id == profile.id && provider != null) { push(Screen.Home); enterSection(s); return }
        afterConnect = { enterSection(s) }
        connect(profile)
    }

    fun cancelConnect() {
        connectJob?.cancel()
        connecting = false
        error = L.t("تم إلغاء الاتصال", "Connection cancelled")
    }

    fun logout() {
        stopPreview()
        Session.provider = null
        activeProfile = null
        account = null
        resetContent()
        stack.clear(); stack.add(Screen.Profiles)
    }

    fun refresh() {
        val p = activeProfile ?: return
        Xmltv.clear()
        val keep = section
        connectJob?.cancel()
        connecting = true
        connectJob = viewModelScope.launch {
            try {
                val prov = ProviderFactory.create(ctx, p)
                account = prov.connect()
                rememberExpiry(p.id, account)
                Session.provider = prov
                ProviderPool.put(prov)
                resetContent()
                homeRows.clear()
                clearDisk()
                selectSection(keep)
                toast = L.t("تم التحديث", "Refreshed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast = L.t("فشل التحديث: ", "Refresh failed: ") + e.message
            } finally {
                connecting = false
            }
        }
    }

    fun testConnection() {
        val p = activeProfile ?: return
        viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            toast = try {
                val info = ProviderFactory.create(ctx, p).connect()
                account = info
                L.t("الاتصال ناجح", "Connection OK") + " (${System.currentTimeMillis() - t0} ms)"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                L.t("فشل الاتصال: ", "Connection failed: ") + e.message
            }
        }
    }

    private fun resetContent() {
        cache.clear(); categories.clear(); selectedCat.clear(); epg.clear()
        entries = emptyList(); entriesKind = null; focused = null; guideChannel = null
        searchResults = emptyList()
    }

    // ================================================================ content
    /** OK on the main menu: open the section and put the yellow frame in its groups column. */
    fun enterSection(s: Section) {
        selectSection(s)
        val k = s.kind
        if (k != null && wideLayout && s != Section.GUIDE) {
            contentFocusDone = contentFocus
            val i = visibleCategories(k).indexOfFirst { it.id == selectedCat[k] }
            pendingFocus[catsNavKey(k)] = i.coerceAtLeast(0)
        } else if (s != Section.HOME) contentFocus++
    }

    fun selectSection(s: Section) {
        if (s != Section.LIVE) stopPreview()
        section = s
        if (s == Section.HOME) { loadHomeRows(); return }
        val kind = s.kind ?: return
        viewModelScope.launch {
            if (categories[kind] == null) {
                val diskKey = "cats|$kind"
                val saved = readDisk<List<Category>>(diskKey, catType)
                if (saved != null && saved.isNotEmpty()) {
                    // instant: last known groups, refreshed quietly in the background
                    categories[kind] = saved
                    val p0 = provider
                    viewModelScope.launch {
                        val fresh = runCatching { p0?.categories(kind) }.getOrNull()
                        if (!fresh.isNullOrEmpty() && provider === p0) { categories[kind] = fresh; writeDisk(diskKey, fresh) }
                    }
                } else {
                    loading = true
                    val cats = runCatching { provider?.categories(kind) }.getOrNull().orEmpty()
                    categories[kind] = cats
                    if (cats.isNotEmpty()) writeDisk(diskKey, cats)
                    loading = false
                }
            }
            val cat = selectedCat[kind]?.takeIf { !isCatHidden(kind, it) } ?: visibleCategories(kind).firstOrNull()?.id ?: IptvProvider.ALL
            selectCategory(kind, cat)
        }
    }

    fun selectCategory(kind: ContentKind, id: String) {
        selectedCat[kind] = id
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val key = "$kind|$id"
            cache[key]?.let { setEntries(kind, it); return@launch }
            val p0 = provider
            val saved = readDisk<List<MediaEntry>>(key, entryType)
            if (saved != null && saved.isNotEmpty()) {
                // show the list saved last time at once, then update it from the server
                cache[key] = saved
                setEntries(kind, saved)
                val fresh = runCatching { p0?.entries(kind, id) }.getOrNull()
                if (!fresh.isNullOrEmpty() && provider === p0) {
                    cache[key] = fresh
                    if (selectedCat[kind] == id) setEntries(kind, fresh)
                    writeDisk(key, fresh)
                }
                return@launch
            }
            loading = true
            try {
                val list = p0?.entries(kind, id).orEmpty()
                cache[key] = list
                setEntries(kind, list)
                if (list.isNotEmpty()) writeDisk(key, list)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setEntries(kind, emptyList())
                toast = L.t("تعذر تحميل القائمة: ", "Failed to load list: ") + e.message
            } finally {
                loading = false
            }
        }
    }

    // ================================================================ lists saved on disk (fast start)
    private val diskGson = com.google.gson.Gson()
    private val catType = object : com.google.gson.reflect.TypeToken<List<Category>>() {}.type
    private val entryType = object : com.google.gson.reflect.TypeToken<List<MediaEntry>>() {}.type
    private val DISK_TTL = 24 * 3600_000L

    private fun diskFile(key: String): java.io.File? {
        val id = activeProfile?.id ?: return null
        val dir = java.io.File(ctx.cacheDir, "lists").apply { mkdirs() }
        return java.io.File(dir, (id + "|" + key).hashCode().toUInt().toString(16) + ".json")
    }

    private suspend fun <T> readDisk(key: String, type: java.lang.reflect.Type): T? = withContext(Dispatchers.IO) {
        runCatching {
            val f = diskFile(key)?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < DISK_TTL } ?: return@runCatching null
            f.bufferedReader().use { diskGson.fromJson<T>(it, type) }
        }.getOrNull()
    }

    private fun writeDisk(key: String, value: Any) {
        val f = diskFile(key) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val tmp = java.io.File(f.path + ".tmp")
                tmp.bufferedWriter().use { diskGson.toJson(value, it) }
                tmp.renameTo(f)
            }
        }
    }

    /** Forgets the lists saved on disk (after refresh / when a server changes). */
    private fun clearDisk() {
        runCatching { java.io.File(ctx.cacheDir, "lists").listFiles()?.forEach { it.delete() } }
    }

    // ================================================================ quick add / export
    // ---- list memory (where each list was, which row had the focus) ----
    val listPos = HashMap<String, Pair<Int, Int>>()
    val focusIndex = HashMap<String, Int>()
    val pendingFocus = mutableStateMapOf<String, Int>()

    var quickAddOpen by mutableStateOf(false)
    /** "Receive from phone" window (local web page + QR code). */
    var receiveOpen by mutableStateOf(false)
    var exportProfile by mutableStateOf<Profile?>(null)

    /**
     * Adds what pasted text or an imported TXT / M3U file contains: subscriptions (Xtream,
     * portal + MAC, playlist links) and/or channels (M3U playlist, "name, link" lines, bare stream links).
     * Returns the number of servers added.
     */
    fun quickAdd(text: String, mac: String, sourceName: String = ""): Int {
        val a = LinkParser.analyze(text, mac)
        val existing = ProfileStore.profiles.value
        val new = a.servers.filter { p -> existing.none { LinkParser.same(it, p) } }.toMutableList()
        val dup = a.servers.size - new.size
        a.playlist?.let { m3u ->
            val base = sourceName.substringBeforeLast('.').ifBlank { L.t("قائمة مستوردة", "Imported list") }.take(40)
            val safe = base.replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "_").trim().ifEmpty { "playlist" }
            val f = java.io.File(ProfileStore.playlistDir(), "${safe}_${System.currentTimeMillis()}.m3u")
            runCatching { f.writeText(m3u) }.onSuccess {
                new += Profile(type = ProfileType.M3U, nickname = "📄 $base", portalUrl = f.absolutePath)
            }
        }
        new.forEach { ProfileStore.saveProfile(it) }
        toast = when {
            new.isNotEmpty() -> L.t("تمت إضافة ${new.size} سيرفر", "Added ${new.size} server(s)") +
                (if (a.channels > 0) L.t(" — منها قائمة فيها ${a.channels} قناة", " — incl. a list of ${a.channels} channels") else "") +
                (if (dup > 0) L.t(" — $dup موجود مسبقاً", " — $dup already there") else "") +
                (if (a.skipped > 0) L.t(" — ${a.skipped} سطر غير مفهوم", " — ${a.skipped} line(s) not understood") else "")
            dup > 0 -> L.t("هذه السيرفرات موجودة مسبقاً", "These servers are already saved")
            else -> L.t("لم أجد روابط صالحة. للبورتال أضف MAC.", "No valid links found. Portals need a MAC.")
        }
        return new.size
    }

    /** Imports a TXT / M3U / M3U8 file chosen on the device (or USB). */
    fun importFile(uri: Uri, name: String, mac: String = "") {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        val bytes = inp.readBytes()
                        if (bytes.size > 40_000_000) throw IllegalStateException(L.t("الملف كبير جداً", "File too large"))
                        String(bytes, Charsets.UTF_8)
                    }
                }
            }
            text.onSuccess { t ->
                if (t.isNullOrBlank()) toast = L.t("الملف فارغ", "The file is empty")
                else if (quickAdd(t, mac, name) > 0) quickAddOpen = false
            }.onFailure { toast = L.t("تعذر قراءة الملف: ", "Cannot read the file: ") + it.message }
        }
    }

    // ================================================================ servers check / edit / delete
    data class ServerStatus(val ok: Boolean, val message: String, val expiry: String = "")

    /** Result of the last check of each server (profile id → status). */
    val serverStatus = mutableStateMapOf<String, ServerStatus>()
    var serversProgress by mutableStateOf<Pair<Int, Int>?>(null); private set
    var simpleEdit by mutableStateOf<Profile?>(null)
    var confirmDeleteDead by mutableStateOf(false)
    private var serversJob: Job? = null

    /** Tries to log in to every saved server (4 at a time) and marks which work, are expired or fail. */
    fun checkServers() {
        val list = ProfileStore.profiles.value.filter { it.type != ProfileType.ARCHIVE }
        if (list.isEmpty()) return
        serversJob?.cancel()
        serversProgress = 0 to list.size
        serversJob = viewModelScope.launch {
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            var done = 0
            list.map { p ->
                launch {
                    gate.acquire()
                    try {
                        serverStatus[p.id] = checkOne(p)
                    } finally {
                        gate.release()
                        done++
                        serversProgress = done to list.size
                    }
                }
            }.forEach { it.join() }
            serversProgress = null
            val bad = list.count { serverStatus[it.id]?.ok == false }
            toast = if (bad == 0) L.t("كل السيرفرات تعمل ✅", "All servers work ✅")
            else L.t("$bad سيرفر لا يعمل أو منتهي — يمكنك حذفها", "$bad server(s) down or expired — you can delete them")
        }
    }

    fun cancelServersCheck() { serversJob?.cancel(); serversProgress = null }

    private suspend fun checkOne(p: Profile): ServerStatus = withContext(Dispatchers.IO) {
        try {
            val info = kotlinx.coroutines.withTimeout(25_000) { ProviderFactory.create(ctx, p).connect() }
            val fields = info.fields
            val expiry = fields.firstOrNull { (k, _) ->
                k.contains("انتهاء") || k.contains("Expir", true) || k.contains("end", true)
            }?.second.orEmpty()
            val status = fields.firstOrNull { (k, _) -> k.contains("الحالة") || k.equals("Status", true) }?.second.orEmpty().lowercase()
            when {
                status.contains("expired") -> ServerStatus(false, L.t("⛔ منتهي الصلاحية", "⛔ Expired"), expiry)
                status.contains("banned") || status.contains("disabled") -> ServerStatus(false, L.t("⛔ موقوف من المزوّد", "⛔ Disabled by provider"), expiry)
                else -> ServerStatus(true, L.t("✅ يعمل", "✅ Working"), expiry)
            }
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) ServerStatus(false, L.t("❌ لا يستجيب (انتهت المهلة)", "❌ No answer (timeout)"))
            else throw e
        } catch (e: Exception) {
            ServerStatus(false, "❌ " + (e.message ?: e.javaClass.simpleName).take(90))
        }
    }

    fun deadServers(): List<Profile> = ProfileStore.profiles.value.filter { serverStatus[it.id]?.ok == false }

    fun deleteServers(list: List<Profile>) {
        list.forEach { p ->
            ProfileStore.deleteProfile(p.id)
            ProviderPool.remove(p.id)
            serverStatus.remove(p.id)
        }
        toast = L.t("تم حذف ${list.size} سيرفر", "Deleted ${list.size} server(s)")
    }

    /** Saves name / address / login changes made in the simple editor (device data untouched). */
    fun saveSimpleEdit(p: Profile) {
        ProfileStore.saveProfile(p)
        ProviderPool.remove(p.id)
        serverStatus.remove(p.id)
        simpleEdit = null
        toast = L.t("تم الحفظ ✓", "Saved ✓")
    }

    /** Text to give another IPTV app (TiviMate, Kodi PVR IPTV Simple, IPTV Smarters, OTT Navigator…). */
    fun exportText(p: Profile): String {
        val base = p.portalUrl.trimEnd('/')
        return when (p.type) {
            ProfileType.XTREAM -> buildString {
                appendLine("Xtream Codes")
                appendLine("Server: $base")
                appendLine("Username: ${p.username}")
                appendLine("Password: ${p.password}")
                appendLine("M3U: $base/get.php?username=${p.username}&password=${p.password}&type=m3u_plus&output=${p.outputFormat.ifBlank { "ts" }}")
                append("EPG: ${p.epgUrl.ifBlank { "$base/xmltv.php?username=${p.username}&password=${p.password}" }}")
            }
            ProfileType.STALKER -> buildString {
                appendLine("Stalker / MAG portal")
                appendLine("Portal: ${p.portalUrl}")
                append("MAC: ${p.mac}")
                if (p.epgUrl.isNotBlank()) append("\nEPG: ${p.epgUrl}")
            }
            ProfileType.M3U -> "M3U: ${p.portalUrl}" + (if (p.epgUrl.isNotBlank()) "\nEPG: ${p.epgUrl}" else "")
            ProfileType.ARCHIVE -> "Internet Archive (NEW LIFE TV)"
        }
    }

    /** Restores servers from a backup file the user picked. */
    fun restoreBackup(uri: Uri) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { runCatching { BackupVault.restoreFrom(uri) } }
            toast = n.fold({ L.t("تمت استعادة $it سيرفر ✅", "Restored $it server(s) ✅") }, { L.t("ملف غير صالح: ", "Invalid file: ") + it.message })
        }
    }

    fun focus(e: MediaEntry) {
        focused = e
        editTarget = e
        if (e.kind == ContentKind.LIVE) loadEpg(e, debounce = true)
    }

    fun loadEpg(e: MediaEntry, debounce: Boolean = false, force: Boolean = false) {
        if (!force && epg.containsKey(e.id)) return
        val p = provider ?: return
        if (debounce) epgJob?.cancel()
        val job = viewModelScope.launch {
            if (debounce) delay(300)
            val list = runCatching { p.epg(e) }.getOrDefault(emptyList())
            epg[e.id] = list
        }
        if (debounce) epgJob = job
    }

    fun loadSeasons(e: MediaEntry) {
        seasons = emptyList()
        seasonsLoading = true
        viewModelScope.launch {
            seasons = runCatching { provider?.seasons(e) }.getOrNull().orEmpty()
            seasonsLoading = false
            if (seasons.isEmpty()) toast = L.t("لا توجد حلقات", "No episodes found")
        }
    }

    fun openSeries(e: MediaEntry) {
        val key = needsPin(e)
        if (key != null) { withUnlock(key, L.t("هذا المسلسل مقفل", "This series is locked")) { openSeries(e) }; return }
        loadSeasons(e)
        push(Screen.SeriesDetail(e))
    }

    // ================================================================ favourites
    fun isFav(e: MediaEntry) = favKeys.contains(ProfileStore.keyOf(e))

    /** Favourite keys as the current list shows them (in "all servers" mode ids carry their server). */
    private fun favKeysFor(profileId: String): Set<String> =
        if (profileId == AllServers.ID) allFavorites().map { "${it.entry.kind}|" + AllServers.wrap(it.profileId, it.entry.id) }.toSet()
        else ProfileStore.favoriteKeys(profileId)

    /** Server and original item for [e] ("all servers" mode stores favourites under their real server). */
    private fun ownerOf(e: MediaEntry): Pair<String, MediaEntry>? {
        val pid = activeProfile?.id ?: return null
        return if (pid == AllServers.ID) AllServers.unwrap(e) else pid to e
    }

    // ---------------- names chosen by the user ----------------
    private fun nameKey(e: MediaEntry) = ProfileStore.chKey(pid, e)
    /** [e] with the name the user gave it (if any). */
    fun named(e: MediaEntry): MediaEntry = ProfileStore.nameFor(nameKey(e))?.let { e.copy(title = it) } ?: e
    /** Original server name of [e] (before renaming), shown in the rename window. */
    fun catTitle(kind: ContentKind, c: Category): String = ProfileStore.nameFor(catKey(kind, c.id)) ?: c.title
    fun renameEntry(e: MediaEntry, name: String) {
        ProfileStore.setName(nameKey(e), name)
        val (owner, inner) = ownerOf(e) ?: return
        ProfileStore.renameInFavorites(owner, inner, name.ifBlank { e.title })
        entriesKind?.let { k -> setEntries(k, rawEntries.map { if (it.id == e.id) it.copy(title = name.ifBlank { it.title }) else it }) }
        toast = L.t("تم تغيير الاسم", "Renamed")
    }
    fun renameCategory(kind: ContentKind, c: Category, name: String) {
        ProfileStore.setName(catKey(kind, c.id), name)
        categories[kind] = categories[kind].orEmpty().toList()   // redraw
        toast = L.t("تم تغيير اسم المجموعة", "Group renamed")
    }

    // ---------------- 16 favourite lists ----------------
    fun favListName(i: Int): String = ProfileStore.settings.value.favListNames.getOrNull(i)?.takeIf { it.isNotBlank() }
        ?: (L.t("المفضلة ", "Favorites ") + (i + 1))
    fun renameFavList(i: Int, name: String) = ProfileStore.updateSettings { s ->
        val l = (s.favListNames + List(16) { "" }).take(16).toMutableList(); l[i] = name.trim(); s.copy(favListNames = l)
    }
    fun favListsOf(e: MediaEntry): Set<Int> { val (o, inner) = ownerOf(e) ?: return emptySet(); return ProfileStore.favoriteLists(o, inner) }
    fun toggleFavIn(e: MediaEntry, list: Int) {
        val (owner, inner) = ownerOf(e) ?: return
        val added = ProfileStore.toggleFavorite(owner, inner, list)
        favKeys = favKeysFor(activeProfile?.id ?: owner)
        toast = (if (added) L.t("أضيفت إلى: ", "Added to: ") else L.t("أزيلت من: ", "Removed from: ")) + favListName(list)
    }

    fun toggleFav(e: MediaEntry) {
        val (owner, inner) = ownerOf(e) ?: return
        val added = ProfileStore.toggleFavorite(owner, inner)
        favKeys = favKeysFor(activeProfile?.id ?: owner)
        toast = if (added) L.t("أضيفت إلى المفضلة", "Added to favorites") else L.t("أزيلت من المفضلة", "Removed from favorites")
    }

    fun favorites(): List<MediaEntry> {
        val pid = activeProfile?.id ?: return emptyList()
        return ProfileStore.favorites.value.filter { it.profileId == pid }.map { it.entry }
    }

    /** Favourites of every server (servers that were deleted are skipped). */
    fun allFavorites(): List<Favorite> = ProfileStore.favorites.value.filter { ProfileStore.profile(it.profileId) != null }

    fun serverName(profileId: String): String = ProfileStore.profile(profileId)?.displayName() ?: "?"

    fun removeFavorite(f: Favorite) {
        ProfileStore.toggleFavorite(f.profileId, f.entry, f.list)
        activeProfile?.let { favKeys = favKeysFor(it.id) }
        toast = L.t("أزيلت من المفضلة", "Removed from favorites")
    }

    /**
     * Plays a favourite from any server. Live channels get a zap list made of the live favourites
     * of all servers, so up/down moves between servers automatically.
     */
    fun playFavorite(context: Context, f: Favorite, all: List<Favorite>) {
        val e = f.entry
        val key = needsPinFor(f.profileId, e)
        if (key != null) { withUnlock(key, L.t("هذه القناة مقفلة", "This item is locked")) { playFavorite(context, f, all) }; return }
        val sameServer = f.profileId == activeProfile?.id
        if (e.kind == ContentKind.SERIES) {
            if (sameServer) openSeries(e)
            else ProfileStore.profile(f.profileId)?.let { prof -> afterConnect = { selectSection(Section.SERIES); openSeries(e) }; connect(prof) }
            return
        }
        if (e.kind == ContentKind.VOD && sameServer) { vodDialog = e; return }
        viewModelScope.launch {
            try {
                toast = L.t("جارٍ الفتح من: ", "Opening from: ") + serverName(f.profileId)
                val req = ProviderPool.resolve(ctx, f.profileId, e)
                val st = ProfileStore.settings.value
                if (st.playerEngine == "external" || st.externalPlayer) { ExternalPlayer.open(context, req); return@launch }
                if (e.kind == ContentKind.LIVE) {
                    val lives = all.filter { it.entry.kind == ContentKind.LIVE && (needsPinFor(it.profileId, it.entry) == null || it == f) }
                    Session.zapList = lives.map { it.entry }
                    Session.zapOwners = lives.map { it.profileId }
                    PlayerActivity.start(context, req, e, lives.indexOf(f), f.profileId)
                } else {
                    Session.zapList = emptyList(); Session.zapOwners = emptyList()
                    PlayerActivity.start(context, req, e, -1, f.profileId)
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast = L.t("تعذر التشغيل: ", "Cannot play: ") + serverName(f.profileId) + " — " + ex.message
            }
        }
    }

    // ================================================================ home page
    /** Rows of the home page taken from the current server: "VOD", "SERIES", "LIVE". */
    val homeRows = mutableStateMapOf<String, List<MediaEntry>>()

    private fun loadHomeRows() {
        val p = provider ?: return
        for (kind in listOf(ContentKind.LIVE, ContentKind.VOD, ContentKind.SERIES)) {
            if (homeRows.containsKey(kind.name)) continue
            homeRows[kind.name] = emptyList()
            viewModelScope.launch {
                runCatching {
                    val cats = categories[kind] ?: p.categories(kind).also { categories[kind] = it }
                    val cat = visibleCategories(kind).firstOrNull { it.id != IptvProvider.ALL }?.id ?: IptvProvider.ALL
                    val key = "$kind|$cat"
                    val list = cache[key] ?: p.entries(kind, cat).also { cache[key] = it }
                    homeRows[kind.name] = list.filter { visibleEntry(kind, it) }.take(30)
                }
            }
        }
    }

    /** Movies and episodes in progress (all servers). */
    fun continueWatching(all: List<WatchItem>): List<WatchItem> =
        all.filter { it.entry.kind != ContentKind.LIVE && ProfileStore.profile(it.profileId) != null && kidsOk(it.entry.title) }

    /** Channels watched recently (all servers). */
    fun recentChannels(all: List<WatchItem>): List<WatchItem> =
        all.filter { it.entry.kind == ContentKind.LIVE && ProfileStore.profile(it.profileId) != null && kidsOk(it.entry.title) }

    fun removeHistory(w: WatchItem) { ProfileStore.removeHistory(w.key); toast = L.t("أزيل من القائمة", "Removed") }

    /** Plays an item of "continue watching" / "recently watched" from its own server. */
    fun playHistory(context: Context, w: WatchItem) {
        val key = needsPinFor(w.profileId, w.series ?: w.entry)
        if (key != null) { withUnlock(key, L.t("هذا العنصر مقفل", "This item is locked")) { playHistory(context, w) }; return }
        viewModelScope.launch {
            try {
                toast = L.t("جارٍ الفتح…", "Opening…")
                val st = ProfileStore.settings.value
                val series = w.series
                val req = if (series != null) {
                    val p = ProviderPool.get(ctx, w.profileId)
                    val season = p.seasons(series).firstOrNull { it.number == w.seasonNumber }
                        ?: throw IllegalStateException(L.t("الموسم غير موجود", "Season not found"))
                    val ep = season.episodes.firstOrNull { it.id == w.episodeId }
                        ?: throw IllegalStateException(L.t("الحلقة غير موجودة", "Episode not found"))
                    val r = p.resolveEpisode(series, season, ep)
                    r.copy(userAgent = r.userAgent.ifBlank { p.playerUa })
                } else ProviderPool.resolve(ctx, w.profileId, w.entry)
                if (st.playerEngine == "external" || st.externalPlayer) { ExternalPlayer.open(context, req); return@launch }
                if (w.entry.kind == ContentKind.LIVE) {
                    val lives = recentChannels(ProfileStore.history.value).filter { needsPinFor(it.profileId, it.entry) == null || it.key == w.key }
                    Session.zapList = lives.map { it.entry }
                    Session.zapOwners = lives.map { it.profileId }
                    PlayerActivity.start(context, req, w.entry, lives.indexOfFirst { it.key == w.key }, w.profileId)
                } else {
                    Session.zapList = emptyList(); Session.zapOwners = emptyList()
                    PlayerActivity.start(context, req, if (series == null) w.entry else null, -1, w.profileId, w)
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast = L.t("تعذر التشغيل: ", "Cannot play: ") + ex.message
            }
        }
    }

    // ================================================================ all servers
    /** Connects every saved server at once and shows their lists together. */
    fun connectAllServers() {
        if (ProfileStore.profiles.value.isEmpty()) { toast = L.t("أضف سيرفراً أولاً", "Add a server first"); return }
        connect(AllServers.profile())
    }

    val isAllServers: Boolean get() = activeProfile?.id == AllServers.ID

    /** Stops "all servers" mode: every server is disconnected and you pick one server again. */
    fun stopAllServers() {
        ProviderPool.clearExcept(null)
        Xmltv.clear()
        logout()
        toast = L.t("⏹ أُوقف تشغيل كل السيرفرات — اختر سيرفراً واحداً", "⏹ All servers stopped — pick one server")
    }

    // ================================================================ local files
    /** Plays a video / audio file chosen from the device, a USB stick or a memory card. */
    fun playLocal(context: Context, uri: Uri, name: String) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        Session.zapList = emptyList(); Session.zapOwners = emptyList()
        val entry = MediaEntry(id = uri.toString(), title = name, kind = ContentKind.VOD, cmd = uri.toString())
        PlayerActivity.start(context, PlayRequest(url = uri.toString(), title = name), entry, -1, null,
            WatchItem("local", entry))
    }

    // ================================================================ kids mode
    private val adultWords = Regex(
        "\\b(adult|adults|xxx|18\\+|\\+18|porn|porno|sex|sexy|erotic|erotica|playboy|hot\\s?club|for\\s?adults)\\b|للكبار|كبار فقط|\\+١٨|اباحي|إباحي",
        RegexOption.IGNORE_CASE)

    private fun kidsOk(title: String) = !ProfileStore.settings.value.kidsMode || !adultWords.containsMatchIn(title)

    fun setKidsMode(on: Boolean) {
        val doIt = {
            ProfileStore.updateSettings { it.copy(kidsMode = on) }
            refreshParental()
            homeRows.clear(); if (section == Section.HOME) loadHomeRows()
            toast = if (on) L.t("👶 وضع الأطفال مفعّل", "👶 Kids mode on") else L.t("وضع الأطفال متوقف", "Kids mode off")
        }
        // turning it on is free, turning it off needs the parental PIN
        if (on) doIt() else requireParental(L.t("الخروج من وضع الأطفال", "Leave kids mode")) { doIt() }
    }

    // ================================================================ reminders
    fun addReminder(e: MediaEntry, program: EpgProgram) {
        if (program.start <= System.currentTimeMillis()) { toast = L.t("البرنامج بدأ بالفعل", "The programme already started"); return }
        val (owner, inner) = ownerOf(e) ?: return
        val r = Reminder(
            id = (owner + inner.id + program.start).hashCode(), profileId = owner, channel = inner,
            title = program.title, start = program.start,
        )
        ProfileStore.addReminder(r)
        ReminderReceiver.schedule(ctx, r)
        toast = L.t("⏰ سيتم تذكيرك قبل البداية بدقيقتين: ", "⏰ Reminder set (2 min before): ") + "${L.hm(program.start)} ${program.title}"
    }

    fun hasReminder(e: MediaEntry, program: EpgProgram): Boolean {
        val (owner, inner) = ownerOf(e) ?: return false
        val id = (owner + inner.id + program.start).hashCode()
        return ProfileStore.reminders.value.any { it.id == id }
    }

    fun cancelReminder(r: Reminder) {
        ReminderReceiver.cancel(ctx, r)
        ProfileStore.removeReminder(r.id)
    }

    // ================================================================ multi-view
    /** Puts [e] (from server [profileId], default: the current one) in a multi-view window and opens it. */
    fun addToMultiView(context: Context, e: MediaEntry, profileId: String? = activeProfile?.id) {
        val pid = profileId ?: return
        if (needsPinFor(pid, e) != null) { toast = L.t("القناة مقفلة", "This channel is locked"); return }
        MultiView.add(Favorite(pid, e))
        openMultiView(context)
    }

    fun openMultiView(context: Context) {
        Session.multiSource = entries.filter { it.kind == ContentKind.LIVE && needsPin(it) == null }
        MultiView.sourceOwner = activeProfile?.id
        MultiView.allowed = { f -> needsPinFor(f.profileId, f.entry) == null }
        MultiViewActivity.start(context)
    }

    // ================================================================ search
    fun search() {
        val q = searchQuery.trim()
        if (q.length < 2) { toast = L.t("اكتب حرفين على الأقل", "Type at least 2 characters"); return }
        val p = provider ?: return
        searching = true
        viewModelScope.launch {
            val out = ArrayList<MediaEntry>()
            for (kind in ContentKind.entries) {
                val key = "$kind|${IptvProvider.ALL}"
                val all = cache[key] ?: runCatching { p.entries(kind, IptvProvider.ALL) }.getOrDefault(emptyList()).also { cache[key] = it }
                out += all.filter { it.title.contains(q, ignoreCase = true) && visibleEntry(kind, it) }.take(300)
            }
            searchResults = out
            searching = false
            if (out.isEmpty()) toast = L.t("لا توجد نتائج", "No results")
        }
    }

    // ================================================================ other versions of a movie
    /** Versions of a movie found by [findBetter] (null = dialog closed). */
    var betterChoices by mutableStateOf<List<MediaEntry>?>(null)
    var betterFor by mutableStateOf<MediaEntry?>(null)
    var betterSearching by mutableStateOf(false); private set

    private val qualityWords = Regex("(?i)\\b(8k|4k|uhd|fhd|hd|sd|hdr|hdr10|dv|top|multi|vip|1080p?|2160p?|720p?|4320p?|8192p?|x265|x264|hevc|remux|bluray|web[- ]?dl|webrip)\\b")

    /** "8K - The Prestige (2006)" -> "the prestige 2006" (prefix, quality words and signs removed). */
    fun baseTitle(t: String): String {
        var x = t
        // "AR-TN - name", "4K-TOP - name", "8K | name": drop a short prefix before the separator
        Regex("^\\s*([^\\-|:]{1,14})\\s*[-|:]\\s+").find(x)?.let { m -> if (m.groupValues[1].trim().length <= 12) x = x.substring(m.range.last + 1) }
        x = qualityWords.replace(x, " ")
        x = x.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        return x.replace(Regex("\\s+"), " ")
    }

    /** 3 = 4K, 2 = Full HD, 1 = HD, 0 = other, -1 = 8K (too big for most boxes). */
    fun qualityRank(e: MediaEntry, catTitle: String = ""): Int {
        val t = (e.title + " " + catTitle).lowercase()
        return when {
            Regex("\\b(8k|4320p?|8192p?)\\b").containsMatchIn(t) -> -1
            Regex("\\b(4k|uhd|2160p?)\\b").containsMatchIn(t) -> 3
            Regex("\\b(fhd|1080p?)\\b").containsMatchIn(t) -> 2
            Regex("\\b(hd|720p?)\\b").containsMatchIn(t) -> 1
            else -> 0
        }
    }

    fun qualityLabel(r: Int) = when (r) { 3 -> "4K"; 2 -> "Full HD"; 1 -> "HD"; -1 -> "8K"; else -> "SD / ?" }

    /** Looks for the same movie in every movie group and shows the versions found (best first, 8K last). */
    fun findBetter(e: MediaEntry) {
        val p = provider ?: run { toast = L.t("اتصل بالسيرفر أولاً", "Connect to the server first"); return }
        if (betterSearching) return
        betterFor = e
        betterSearching = true
        betterChoices = emptyList()
        viewModelScope.launch {
            try {
                val want = baseTitle(e.title)
                if (want.length < 2) { betterChoices = null; toast = L.t("اسم الفيلم قصير جداً للبحث", "Title too short to search"); return@launch }
                val key = "${e.kind}|${IptvProvider.ALL}"
                // heavy work (a list of 100 000 names) off the screen thread, with a time limit:
                // it froze the app before
                val found = kotlinx.coroutines.withTimeout(60_000) {
                    val all = cache[key] ?: p.entries(e.kind, IptvProvider.ALL).also { cache[key] = it }
                    val cats = runCatching { p.categories(e.kind) }.getOrDefault(emptyList()).associate { it.id to it.title }
                    withContext(Dispatchers.Default) {
                        all.asSequence()
                            .filter { it.id != e.id && it.title.length < 120 && baseTitle(it.title) == want && visibleEntry(e.kind, it) }
                            .take(60).toList()
                            .sortedByDescending { qualityRank(it, cats[it.categoryId].orEmpty()) }
                            .take(30)
                    }
                }
                betterChoices = found
                if (found.isEmpty()) toast = L.t("لم أجد نسخة أخرى بنفس الاسم", "No other version with the same name found")
            } catch (ex: kotlinx.coroutines.TimeoutCancellationException) {
                betterChoices = null
                toast = L.t("البحث استغرق وقتاً طويلاً — جرّب البحث 🔍 بالاسم", "Search took too long — try 🔍 Search by name")
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                betterChoices = null
                toast = L.t("تعذر البحث: ", "Search failed: ") + ex.message
            } finally {
                betterSearching = false
            }
        }
    }

    /** Called when the home screen comes back: the player may have asked for another version. */
    fun checkFindBetter() {
        val e = Session.findBetterFor ?: return
        Session.findBetterFor = null
        findBetter(e)
    }

    // ================================================================ playback
    private fun launchPlayer(context: Context, req: PlayRequest, entry: MediaEntry?, list: List<MediaEntry>, watch: WatchItem? = null) {
        PreviewRegistry.stopAll()   // free the hardware decoder now (not at the next screen refresh)
        stopPreview()
        val st = ProfileStore.settings.value
        // 4K / 8K in the preferred external player when chosen in the settings (Vimu shows them on every box)
        if (st.uhdPlayer == "external" && st.externalPackage.isNotBlank() &&
            Regex("(?i)\\b(4k|8k|uhd|2160p?|3840p?|4320p?|8192p?)\\b").containsMatchIn(req.title + " " + (entry?.title ?: ""))
        ) {
            ExternalPlayer.open(context, req); return
        }
        // movies always open in the app's own player (proven to work); channels follow the setting
        if ((st.playerEngine == "external" || st.externalPlayer) && (entry == null || entry.kind == ContentKind.LIVE)) {
            com.newlife.tv.data.ErrorLog.log("play", L.t("فُتح في مشغل خارجي", "Opened in an external player"))
            ExternalPlayer.open(context, req); return
        }
        Session.zapList = list.filter { needsPin(it) == null }
        Session.zapOwners = emptyList()
        PlayerActivity.start(context, req, entry, if (entry == null) -1 else Session.zapList.indexOf(entry), activeProfile?.id, watch)
    }

    fun play(context: Context, e: MediaEntry, list: List<MediaEntry> = listOf(e)) {
        val p = provider
        if (p == null) {
            // lists can still be on screen (saved copy) while the server is not connected: connect, then play
            val pidNow = activeProfile?.id
            com.newlife.tv.data.ErrorLog.log("play", L.t("السيرفر غير متصل عند التشغيل", "Server not connected when playing"), e.title)
            if (pidNow == null) { toast = L.t("اتصل بسيرفر أولاً (Log in)", "Connect to a server first (Log in)"); return }
            toast = L.t("جارٍ الاتصال بالسيرفر…", "Connecting to the server…")
            viewModelScope.launch {
                runCatching { ProviderPool.get(ctx, pidNow) }
                    .onSuccess { Session.provider = it; play(context, e, list) }
                    .onFailure { toast = L.t("تعذر الاتصال: ", "Cannot connect: ") + it.message }
            }
            return
        }
        val key = needsPin(e)
        if (key != null) {
            com.newlife.tv.data.ErrorLog.log("play", L.t("مقفل بالرقم السري: ", "Locked by PIN: ") + e.title)
            withUnlock(key, L.t("هذه القناة مقفلة", "This item is locked")) { play(context, e, list) }; return
        }
        if (e.kind != ContentKind.LIVE) toast = L.t("جارٍ فتح: ", "Opening: ") + e.title
        com.newlife.tv.data.ErrorLog.step("play ${e.kind}: ${e.title}")
        viewModelScope.launch {
            try {
                val req = kotlinx.coroutines.withTimeout(20_000) { p.resolve(e) }
                launchPlayer(context, req, e, if (e.kind == ContentKind.LIVE) list else emptyList())
            } catch (ex: kotlinx.coroutines.TimeoutCancellationException) {
                toast = L.t("الخادم لم يرد في الوقت المحدد", "The server did not answer in time")
                com.newlife.tv.data.ErrorLog.log("play", "timeout", e.title, activeProfile?.displayName() ?: "")
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast = L.t("تعذر التشغيل: ", "Cannot play: ") + ex.message
                com.newlife.tv.data.ErrorLog.log("play", ex.message ?: ex.javaClass.simpleName, e.title, activeProfile?.displayName() ?: "")
            }
        }
    }

    // ================================================================ TV-style list: preview then full screen
    /** Channel playing in the small preview of the right panel (wide screens). */
    var preview by mutableStateOf<Pair<MediaEntry, PlayRequest>?>(null)
    private var previewJob: Job? = null

    /**
     * OK on a channel: first press = small preview on the right (names stay visible),
     * second press on the same channel = full screen. Phones go straight to full screen.
     */
    fun channelOk(context: Context, e: MediaEntry, list: List<MediaEntry>, wide: Boolean) {
        if (!wide) { play(context, e, list); return }
        if (preview?.first?.id == e.id) {
            stopPreview()
            play(context, e, list)
            return
        }
        val p = provider ?: return
        val key = needsPin(e)
        if (key != null) { withUnlock(key, L.t("هذه القناة مقفلة", "This item is locked")) { channelOk(context, e, list, wide) }; return }
        previewJob?.cancel()
        preview = null
        previewJob = viewModelScope.launch {
            try {
                val r = p.resolve(e)
                preview = e to r.copy(userAgent = r.userAgent.ifBlank { p.playerUa })
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast = L.t("تعذر التشغيل: ", "Cannot play: ") + ex.message
            }
        }
    }

    fun stopPreview() { previewJob?.cancel(); preview = null }

    // ================================================================ remote: back / focus zones
    /** Where the remote focus is in the home screen: "rail", "cats" or "list". */
    var zone = "rail"
    /** Increased to ask the rail / the content list to take the focus. */
    var railFocus by mutableStateOf(0)
    var contentFocus by mutableStateOf(0)
    /** Last [contentFocus] request already carried out (a list opening later does not grab the focus again). */
    var contentFocusDone = 0
    var switchOpen by mutableStateOf(false)

    fun catsNavKey(kind: ContentKind) = "cats|$kind|" + (activeProfile?.id ?: "")

    /**
     * BACK in the home screen never leaves the server: channels → groups → main menu.
     * Leaving is only with Log out / Switch / Exit.
     */
    fun homeBack() {
        if (preview != null) { stopPreview(); return }
        val kind = section.kind
        when {
            zone == "list" && kind != null && wideLayout && section != Section.GUIDE -> {
                val i = visibleCategories(kind).indexOfFirst { it.id == selectedCat[kind] }
                if (i >= 0) pendingFocus[catsNavKey(kind)] = i else railFocus++
            }
            zone == "cats" || zone == "list" -> railFocus++
            else -> toast = L.t("للخروج من البرنامج: زر ⏻ Exit • لتغيير السيرفر: 🔄 Switch", "To quit: ⏻ Exit • to change server: 🔄 Switch")
        }
    }

    /** True when the groups are shown as a side column (wide TV screens). */
    var wideLayout = false

    fun playEpisode(context: Context, series: MediaEntry, season: Season, ep: Episode) {
        val p = provider ?: return
        viewModelScope.launch {
            try {
                val req = p.resolveEpisode(series, season, ep)
                val (owner, innerSeries) = ownerOf(series) ?: (pid to series)
                val epEntry = MediaEntry(
                    id = "${innerSeries.id}:${ep.id}", title = "${series.title} — ${season.title} — ${ep.title}",
                    logo = ep.image.ifBlank { series.logo }, kind = ContentKind.SERIES, plot = ep.plot,
                )
                launchPlayer(context, req, null, emptyList(),
                    WatchItem(owner, epEntry, series = innerSeries, seasonNumber = season.number, episodeId = ep.id))
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast = L.t("تعذر التشغيل: ", "Cannot play: ") + ex.message
            }
        }
    }

    fun playCatchup(context: Context, e: MediaEntry, program: EpgProgram) {
        val p = provider ?: return
        viewModelScope.launch {
            val req = runCatching { p.catchup(e, program) }.getOrNull()
            if (req == null) toast = L.t("الإعادة غير متاحة لهذا البرنامج", "Catch-up not available for this program")
            else launchPlayer(context, req, null, emptyList())
        }
    }

    // ================================================================ recording
    fun recordNow(e: MediaEntry, minutes: Int) {
        val p = provider ?: return
        viewModelScope.launch {
            try {
                val req = p.resolve(e)
                RecordingService.startNow(ctx, req, e.title, minutes)
                toast = L.t("بدأ تسجيل ${e.title}", "Recording ${e.title}")
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast = L.t("تعذر بدء التسجيل: ", "Cannot record: ") + ex.message
            }
        }
    }

    fun scheduleRecording(e: MediaEntry, program: EpgProgram) {
        val pid = activeProfile?.id ?: return
        val s = ScheduledRecording(
            profileId = pid, entry = e, title = "${e.title} - ${program.title}",
            startMs = program.start - 60_000, endMs = program.end + 120_000,
        )
        ProfileStore.addSchedule(s)
        RecordingScheduler.schedule(ctx, s)
        toast = L.t("تمت جدولة التسجيل: ", "Recording scheduled: ") + "${L.hm(program.start)} ${program.title}"
    }

    fun cancelSchedule(s: ScheduledRecording) {
        RecordingScheduler.cancel(ctx, s.id)
        RecordingService.stop(ctx, s.id)
        ProfileStore.removeSchedule(s.id)
    }

    // ================================================================ speed test
    var netPing by mutableStateOf<Long?>(null); private set
    var netMbps by mutableStateOf<Double?>(null); private set
    var srvPing by mutableStateOf<Long?>(null); private set
    var srvMbps by mutableStateOf<Double?>(null); private set
    var srvChannel by mutableStateOf(""); private set
    var speedLive by mutableStateOf(0.0); private set
    var speedRunning by mutableStateOf<String?>(null); private set
    var speedError by mutableStateOf<String?>(null); private set
    private var speedJob: Job? = null

    fun stopSpeedTest() { speedJob?.cancel(); speedRunning = null }

    fun testInternet() {
        speedJob?.cancel()
        speedError = null; netPing = null; netMbps = null; speedLive = 0.0
        speedRunning = "net"
        speedJob = viewModelScope.launch {
            try {
                netPing = SpeedTest.internetLatency()
                netMbps = SpeedTest.internetDownload(10_000) { speedLive = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                speedError = L.t("فشل اختبار الإنترنت: ", "Internet test failed: ") + e.message
            } finally {
                if (speedRunning == "net") speedRunning = null
            }
        }
    }

    fun testServer() {
        val p = provider ?: run { toast = L.t("سجّل الدخول إلى اشتراك أولاً", "Log in to a subscription first"); return }
        speedJob?.cancel()
        speedError = null; srvPing = null; srvMbps = null; speedLive = 0.0
        speedRunning = "srv"
        speedJob = viewModelScope.launch {
            try {
                val url = p.profile.portalUrl.trim().let { if (it.startsWith("http")) it else "http://$it" }
                url.toHttpUrlOrNull()?.let { h ->
                    srvPing = SpeedTest.latency("${h.scheme}://${h.host}:${h.port}/", mapOf("User-Agent" to p.playerUa))
                }
                val channel = focused?.takeIf { it.kind == ContentKind.LIVE }
                    ?: entries.firstOrNull { it.kind == ContentKind.LIVE }
                    ?: runCatching { p.entries(ContentKind.LIVE, IptvProvider.ALL).firstOrNull() }.getOrNull()
                if (channel == null) { speedError = L.t("لا توجد قناة لاختبارها", "No channel to test"); return@launch }
                srvChannel = channel.title
                val req = p.resolve(channel)
                srvMbps = SpeedTest.streamSpeed(req, 10_000) { speedLive = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                speedError = L.t("فشل اختبار السيرفر: ", "Server test failed: ") + e.message
            } finally {
                if (speedRunning == "srv") speedRunning = null
            }
        }
    }

    // ================================================================ app update
    var update by mutableStateOf<AppUpdater.Release?>(null); private set
    var updateDialog by mutableStateOf(false)
    var updateChecking by mutableStateOf(false); private set
    var updateProgress by mutableStateOf<Float?>(null); private set
    private var updateFile: java.io.File? = null

    init {
        checkUpdate(silent = true)
        val restored = com.newlife.tv.NewLifeApp.restoredServers
        if (restored > 0) {
            com.newlife.tv.NewLifeApp.restoredServers = 0
            toast = L.t("تمت استعادة $restored سيرفر تلقائياً من النسخة المحفوظة ✅", "$restored server(s) restored automatically from the saved copy ✅")
        }
    }

    fun checkUpdate(silent: Boolean) {
        if (updateChecking) return
        updateChecking = true
        viewModelScope.launch {
            try {
                val r = AppUpdater.latest()
                val current = AppUpdater.currentVersionCode(ctx)
                if (r != null && r.versionCode > current) {
                    update = r; updateDialog = true
                } else if (!silent) {
                    toast = L.t("لديك أحدث نسخة", "You have the latest version") + " (${AppUpdater.currentVersionName(ctx)})"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!silent) toast = L.t("تعذر التحقق من التحديثات: ", "Update check failed: ") + e.message
            } finally {
                updateChecking = false
            }
        }
    }

    fun downloadAndInstall(context: Context) {
        val r = update ?: return
        if (!AppUpdater.canInstall(context)) {
            toast = L.t("فعّل \"السماح بالتثبيت من هذا المصدر\" ثم اضغط تحديث مرة أخرى",
                "Allow \"install from this source\", then press Update again")
            AppUpdater.openInstallPermission(context)
            return
        }
        updateFile?.takeIf { it.exists() }?.let { AppUpdater.install(context, it); return }
        if (updateProgress != null) return
        updateProgress = 0f
        viewModelScope.launch {
            try {
                val f = AppUpdater.download(ctx, r) { updateProgress = it }
                updateFile = f
                AppUpdater.install(context, f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast = L.t("فشل تنزيل التحديث: ", "Update download failed: ") + e.message
            } finally {
                updateProgress = null
            }
        }
    }

    // ================================================================ parental control & admin mode
    var parental by mutableStateOf(ProfileStore.parental.value); private set
    var pinRequest by mutableStateOf<PinRequest?>(null)
    var itemMenu by mutableStateOf<MediaEntry?>(null)
    /** Item under the yellow frame in the movie / series grids (target of ✏️ Edit). */
    var editTarget by mutableStateOf<MediaEntry?>(null)
    var renameEntryReq by mutableStateOf<MediaEntry?>(null)
    var renameCatReq by mutableStateOf<Pair<ContentKind, Category>?>(null)
    var favPickReq by mutableStateOf<MediaEntry?>(null)
    var categoryMenu by mutableStateOf<Pair<ContentKind, Category>?>(null)
    var appLocked by mutableStateOf(ProfileStore.settings.value.appLockEnabled)
    private val unlocked = HashSet<String>()
    private var rawEntries: List<MediaEntry> = emptyList()
    private val pid: String get() = activeProfile?.id ?: ""

    private fun setEntries(kind: ContentKind, list: List<MediaEntry>) {
        rawEntries = if (ProfileStore.names.value.isEmpty()) list else list.map { named(it) }
        entriesKind = kind
        entries = list.filter { visibleEntry(kind, it) }
    }

    private fun visibleEntry(kind: ContentKind, e: MediaEntry): Boolean =
        !isCatHidden(kind, e.categoryId) && kidsOk(e.title) &&
            (!ProfileStore.settings.value.kidsMode || categories[kind]?.firstOrNull { it.id == e.categoryId }?.let { kidsOk(it.title) } != false) &&
            !(ProfileStore.settings.value.deadChannelMode == "hide" && health[ProfileStore.chKey(pid, e)] == false)

    private fun refreshParental() {
        parental = ProfileStore.parental.value
        entriesKind?.let { k -> entries = rawEntries.filter { visibleEntry(k, it) } }
    }

    fun catKey(kind: ContentKind, id: String) = ProfileStore.catKey(pid, kind, id)
    fun isCatLocked(kind: ContentKind, id: String) = parental.locked.contains(catKey(kind, id))
    fun isCatHidden(kind: ContentKind, id: String) = id.isNotEmpty() && parental.hidden.contains(catKey(kind, id))
    fun isChLocked(e: MediaEntry) = parental.locked.contains(ProfileStore.chKey(pid, e)) || isCatLocked(e.kind, e.categoryId)
    fun visibleCategories(kind: ContentKind) = categories[kind].orEmpty().filter { !isCatHidden(kind, it.id) && kidsOk(it.title) }

    /** Same as [needsPin] for an item of any server. */
    private fun needsPinFor(profileId: String, e: MediaEntry): String? {
        val ck = ProfileStore.chKey(profileId, e)
        val gk = ProfileStore.catKey(profileId, e.kind, e.categoryId)
        return when {
            parental.locked.contains(ck) && ck !in unlocked -> ck
            parental.locked.contains(gk) && gk !in unlocked -> gk
            else -> null
        }
    }

    /** Key that still needs the PIN before [e] can be opened, or null. */
    private fun needsPin(e: MediaEntry): String? {
        val ck = ProfileStore.chKey(pid, e)
        val gk = catKey(e.kind, e.categoryId)
        return when {
            parental.locked.contains(ck) && ck !in unlocked -> ck
            parental.locked.contains(gk) && gk !in unlocked -> gk
            else -> null
        }
    }

    private fun withUnlock(key: String?, title: String, action: () -> Unit) {
        if (key == null) action() else pinRequest = PinRequest(title) { unlocked += key; action() }
    }

    fun requireParental(title: String, action: () -> Unit) { pinRequest = PinRequest(title, onSuccess = action) }

    /** Returns false when the PIN is wrong. */
    fun submitPin(pin: String): Boolean {
        val r = pinRequest ?: return false
        val ok = if (r.admin) Pins.isAdmin(pin) else ProfileStore.checkParentalPin(pin)
        if (!ok) return false
        pinRequest = null
        r.onSuccess()
        return true
    }

    fun openCategory(kind: ContentKind, id: String) {
        val key = catKey(kind, id)
        withUnlock(if (isCatLocked(kind, id) && key !in unlocked) key else null, L.t("هذه المجموعة مقفلة", "This group is locked")) {
            selectCategory(kind, id)
            // OK on a group: the focus goes into its channels / posters
            contentFocus++
        }
    }

    fun toggleLockEntry(e: MediaEntry) {
        val k = ProfileStore.chKey(pid, e)
        if (parental.locked.contains(k)) {
            requireParental(L.t("إلغاء قفل: ", "Unlock: ") + e.title) { ProfileStore.setLocked(k, false); refreshParental() }
        } else {
            ProfileStore.setLocked(k, true); unlocked -= k; refreshParental()
            toast = L.t("تم قفل: ", "Locked: ") + e.title
        }
    }

    fun toggleLockCategory(kind: ContentKind, c: Category) {
        val k = catKey(kind, c.id)
        if (parental.locked.contains(k)) {
            requireParental(L.t("إلغاء قفل المجموعة: ", "Unlock group: ") + c.title) { ProfileStore.setLocked(k, false); refreshParental() }
        } else {
            ProfileStore.setLocked(k, true); unlocked -= k; refreshParental()
            toast = L.t("تم قفل المجموعة: ", "Group locked: ") + c.title
        }
    }

    fun hideCategory(kind: ContentKind, c: Category) {
        if (c.id == IptvProvider.ALL) return
        ProfileStore.setHidden(listOf(catKey(kind, c.id)), true)
        refreshParental()
        toast = L.t("تم إخفاء: ", "Hidden: ") + c.title
        if (selectedCat[kind] == c.id) selectCategory(kind, IptvProvider.ALL)
    }

    /** "Lock groups" window: locks exactly the chosen groups of one content type. */
    fun setLockedCategories(kind: ContentKind, lockedIds: Set<String>) {
        categories[kind].orEmpty().filter { it.id != IptvProvider.ALL }.forEach { c ->
            val k = catKey(kind, c.id)
            val want = c.id in lockedIds
            if (want != parental.locked.contains(k)) { ProfileStore.setLocked(k, want); if (want) unlocked -= k }
        }
        refreshParental()
        toast = L.t("تم حفظ أقفال المجموعات (${lockedIds.size})", "Group locks saved (${lockedIds.size})")
    }

    /** Names of one group, for the "Lock channels" window. */
    suspend fun entriesForLock(kind: ContentKind, catId: String): List<MediaEntry> =
        runCatching { provider?.entries(kind, catId).orEmpty().map { named(it) } }.getOrDefault(emptyList())

    fun isEntryLockedOnly(e: MediaEntry) = parental.locked.contains(ProfileStore.chKey(pid, e))

    /** "Lock channels" window: locks exactly the ticked channels / movies of the shown list. */
    fun setLockedEntries(list: List<MediaEntry>, lockedIds: Set<String>) {
        list.forEach { e ->
            val k = ProfileStore.chKey(pid, e)
            val want = e.id in lockedIds
            if (want != parental.locked.contains(k)) { ProfileStore.setLocked(k, want); if (want) unlocked -= k }
        }
        refreshParental()
        toast = L.t("تم حفظ أقفال القنوات", "Channel locks saved")
    }

    /** Applies the selection of the "hide groups" dialog for one content type. */
    fun setHiddenCategories(kind: ContentKind, hiddenIds: Set<String>) {
        val all = categories[kind].orEmpty().filter { it.id != IptvProvider.ALL }
        ProfileStore.setHidden(all.filter { it.id !in hiddenIds }.map { catKey(kind, it.id) }, false)
        ProfileStore.setHidden(all.filter { it.id in hiddenIds }.map { catKey(kind, it.id) }, true)
        refreshParental()
        if (selectedCat[kind] in hiddenIds) selectCategory(kind, IptvProvider.ALL)
    }

    fun ensureCategories(kind: ContentKind) {
        if (categories[kind] != null) return
        val p = provider ?: return
        viewModelScope.launch { categories[kind] = runCatching { p.categories(kind) }.getOrNull().orEmpty() }
    }

    fun unlockAllForSession() { unlocked += parental.locked }

    fun clearAllLocks() {
        requireParental(L.t("إلغاء كل الأقفال", "Remove all locks")) { ProfileStore.clearLocks(); refreshParental() }
    }

    /** Returns an error message, or null when the PIN was changed. */
    fun changePin(old: String, new: String, confirm: String): String? {
        if (!ProfileStore.checkParentalPin(old)) return L.t("الرقم السري الحالي غير صحيح", "Current PIN is wrong")
        if (new.length < 4 || !new.all { it.isDigit() }) return L.t("الرقم الجديد يجب أن يكون 4 أرقام على الأقل", "New PIN must be at least 4 digits")
        if (new != confirm) return L.t("التأكيد لا يطابق الرقم الجديد", "Confirmation does not match")
        ProfileStore.updateSettings { it.copy(parentalPin = new) }
        toast = L.t("تم تغيير الرقم السري", "PIN changed")
        return null
    }

    fun unlockApp(pin: String): Boolean = ProfileStore.checkParentalPin(pin).also { if (it) appLocked = false }

    fun setAppLock(enabled: Boolean) {
        requireParental(L.t("تأكيد بالرقم السري", "Confirm with PIN")) {
            ProfileStore.updateSettings { it.copy(appLockEnabled = enabled) }
        }
    }

    /** Admin (service) mode needs the admin PIN in both directions. */
    fun toggleAdminMode() {
        pinRequest = PinRequest("🔐  A / B", admin = true) {
            ProfileStore.updateSettings { it.copy(adminHidden = !it.adminHidden) }
            if (ProfileStore.settings.value.adminHidden && section == Section.RECORDINGS) section = Section.LIVE
            toast = if (ProfileStore.settings.value.adminHidden) "B ✓" else "A ✓"
        }
    }

    // ================================================================ free packages
    fun addArchivePackage() {
        if (ProfileStore.profiles.value.any { it.type == ProfileType.ARCHIVE }) { toast = L.t("هذه الباقة مضافة مسبقاً", "Already added"); return }
        ProfileStore.saveProfile(Profile(type = ProfileType.ARCHIVE, nickname = L.t("أفلام ومسلسلات مجانية", "Free movies & series"), portalUrl = "https://archive.org"))
        toast = L.t("تمت إضافة: أفلام ومسلسلات مجانية", "Added: Free movies & series")
    }

    fun addFreePackage(name: String, url: String) {
        if (ProfileStore.profiles.value.any { it.portalUrl == url }) { toast = L.t("هذه الباقة مضافة مسبقاً", "Already added"); return }
        ProfileStore.saveProfile(Profile(type = ProfileType.M3U, nickname = name, portalUrl = url))
        toast = L.t("تمت إضافة: ", "Added: ") + name
    }

    // ================================================================ channel check
    var health by mutableStateOf(ProfileStore.health.value); private set
    var checkProgress by mutableStateOf<Pair<Int, Int>?>(null); private set
    private var checkJob: Job? = null

    fun healthOf(e: MediaEntry): Boolean? = health[ProfileStore.chKey(pid, e)]

    /** Tries every channel of [list] (6 at a time) and records which ones answer with video. */
    fun checkChannels(all: List<MediaEntry>) {
        val p = provider ?: return
        if (all.isEmpty()) return
        // results are kept on the device: only channels never checked are tested
        val list = all.filter { health[ProfileStore.chKey(pid, it)] == null }
        if (list.isEmpty()) {
            toast = L.t("هذه القائمة مرتبة ومفحوصة مسبقاً ✅ — لإعادة الفحص اضغط star unorganized",
                "This list is already checked ✅ — press star unorganized to check again")
            return
        }
        checkJob?.cancel()
        checkProgress = 0 to list.size
        checkJob = viewModelScope.launch {
            val gate = Semaphore(6)
            var done = 0
            val results = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
            list.map { e ->
                async {
                    gate.withPermit {
                        val ok = runCatching { StreamProbe.isAlive(p.resolve(e)) }.getOrDefault(false)
                        results[ProfileStore.chKey(pid, e)] = ok
                        done++
                        checkProgress = done to list.size
                        if (done % 20 == 0) { ProfileStore.putHealth(results.toMap()); health = ProfileStore.health.value }
                    }
                }
            }.awaitAll()
            ProfileStore.putHealth(results)
            health = ProfileStore.health.value
            refreshParental()
            val dead = results.values.count { !it }
            toast = L.t("انتهى الفحص: ", "Check finished: ") + "${results.size - dead} ✅   $dead ❌" +
                if (ProfileStore.settings.value.deadChannelMode == "hide" && dead > 0) L.t(" (تم إخفاء المتوقفة)", " (dead ones hidden)") else ""
            checkProgress = null
        }
    }

    fun stopCheck() { checkJob?.cancel(); checkProgress = null; ProfileStore.putHealth(emptyMap()); health = ProfileStore.health.value; refreshParental() }

    fun setDeadMode(mode: String) {
        ProfileStore.updateSettings { it.copy(deadChannelMode = mode) }
        refreshParental()
    }

    /** True when the current server has saved check results. */
    fun isOrganized(): Boolean = health.keys.any { it.startsWith("$pid|") }

    var confirmUnorganize by mutableStateOf<String?>(null)

    /** "star unorganized": forgets the saved check results (current server, or all with [everything]). */
    fun clearHealth(everything: Boolean = false) {
        checkJob?.cancel(); checkProgress = null
        if (everything || pid.isEmpty()) ProfileStore.clearHealth() else ProfileStore.clearHealthFor(pid)
        health = ProfileStore.health.value
        refreshParental()
        toast = L.t("star unorganized ✓ — ظهرت كل القنوات، ويمكنك الفحص من جديد", "star unorganized ✓ — all channels shown, you can check again")
    }

    // ================================================================ VPN
    var vpnIp by mutableStateOf<String?>(null); private set

    fun addVpnConfig(name: String, text: String): String? {
        VpnManager.validate(text)?.let { return L.t("إعداد غير صالح: ", "Invalid configuration: ") + it }
        val cfg = VpnConfig(name = name.ifBlank { "VPN ${ProfileStore.settings.value.vpnConfigs.size + 1}" }, text = text.trim())
        ProfileStore.updateSettings { it.copy(vpnConfigs = it.vpnConfigs + cfg, vpnSelected = it.vpnSelected.ifBlank { cfg.id }) }
        toast = L.t("تمت إضافة: ", "Added: ") + cfg.name
        return null
    }

    fun removeVpnConfig(id: String) {
        ProfileStore.updateSettings { st ->
            val rest = st.vpnConfigs.filterNot { it.id == id }
            st.copy(vpnConfigs = rest, vpnSelected = if (st.vpnSelected == id) rest.firstOrNull()?.id ?: "" else st.vpnSelected)
        }
    }

    fun vpnConnect() {
        val st = ProfileStore.settings.value
        val cfg = st.vpnConfigs.firstOrNull { it.id == st.vpnSelected } ?: st.vpnConfigs.firstOrNull()
            ?: run { toast = L.t("أضف إعداد VPN أولاً", "Add a VPN configuration first"); return }
        viewModelScope.launch {
            VpnManager.connect(ctx, cfg, st.vpnAppOnly)
            vpnIp = null
            if (VpnManager.state.value == VpnManager.State.ON) checkVpnIp()
            else toast = L.t("فشل اتصال VPN: ", "VPN failed: ") + VpnManager.message.value
        }
    }

    fun vpnDisconnect() { viewModelScope.launch { VpnManager.disconnect(ctx); vpnIp = null } }

    fun checkVpnIp() { viewModelScope.launch { vpnIp = "…"; vpnIp = VpnManager.publicIp() } }
}
