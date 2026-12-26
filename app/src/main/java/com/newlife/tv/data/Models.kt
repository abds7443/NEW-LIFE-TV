package com.newlife.tv.data

import java.util.TimeZone
import java.util.UUID

enum class ProfileType { STALKER, XTREAM, M3U, ARCHIVE }

enum class ContentKind { LIVE, VOD, SERIES }

/**
 * One subscription (portal). Every field has a default so Gson can use the
 * generated no-arg constructor and old backups keep working.
 */
data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val type: ProfileType = ProfileType.STALKER,
    val nickname: String = "",
    val portalUrl: String = "",
    val username: String = "",
    val password: String = "",
    // ---- STB / MAG identity (Stalker portals) ----
    val mac: String = "",
    val serial: String = "",
    val deviceId1: String = "",
    val deviceId2: String = "",
    val signature: String = "",
    val stbModel: String = "MAG250",
    val userAgent: String = DeviceIdentity.DEFAULT_STB_UA,
    val playerUserAgent: String = "",
    val timezone: String = TimeZone.getDefault().id,
    val language: String = "en",
    // ---- misc ----
    val epgUrl: String = "",
    val outputFormat: String = "ts",
    val lastUsed: Long = 0L,
) {
    fun displayName(): String = nickname.ifBlank { portalUrl.ifBlank { "Portal" } }
}

data class Category(val id: String, val title: String, val kind: ContentKind)

data class MediaEntry(
    val id: String = "",
    val title: String = "",
    val logo: String = "",
    val categoryId: String = "",
    val kind: ContentKind = ContentKind.LIVE,
    val number: Int = 0,
    val cmd: String = "",
    val epgId: String = "",
    val extension: String = "",
    val plot: String = "",
    val rating: String = "",
    val year: String = "",
    val catchupDays: Int = 0,
    val catchupType: String = "",
    val catchupSource: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val drmScheme: String = "",
    val drmLicense: String = "",
    /** Other links for the same item, tried one after another when [url] does not play. */
    val alternates: List<String> = emptyList(),
)

data class Season(
    val id: String,
    val title: String,
    val number: Int,
    val episodes: List<Episode>,
    val cmd: String = "",
)

data class Episode(
    val id: String,
    val title: String,
    val number: Int,
    val cmd: String = "",
    val extension: String = "",
    val plot: String = "",
    val image: String = "",
)

data class EpgProgram(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val start: Long = 0L,
    val end: Long = 0L,
) {
    val isNow: Boolean get() = System.currentTimeMillis() in start until end
    val isPast: Boolean get() = end <= System.currentTimeMillis()
    val progress: Float
        get() = if (end <= start) 0f
        else ((System.currentTimeMillis() - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}

data class AccountInfo(val fields: List<Pair<String, String>>)

data class PlayRequest(
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val userAgent: String = "",
    val title: String = "",
    val isLive: Boolean = false,
    val drmScheme: String = "",
    val drmLicense: String = "",
)

data class AppSettings(
    val arabic: Boolean = true,
    val autoPip: Boolean = true,
    val externalPlayer: Boolean = false,
    /** auto = ExoPlayer then VLC, exo, vlc, external */
    val playerEngine: String = "auto",
    /** package of the preferred external player ("" = ask every time) */
    val externalPackage: String = "",
    /** 4K / 8K channels and movies: "internal" (app player) or "external" (preferred external player, e.g. Vimu) */
    val uhdPlayer: String = "internal",
    /** TV profile: largest picture height the TV shows (0 = read from HDMI automatically) */
    val tvMaxHeight: Int = 0,
    /** TV HDR: "auto" (from HDMI), "yes", "no" */
    val tvHdr: String = "auto",
    /** Device kind: "auto" (detected), "mobile", "box", "tv" */
    val deviceMode: String = "auto",
    /** 4K / 8K through ExoPlayer's direct (tunneled) video path */
    val tunnelUhd: Boolean = false,
    /** Switch the HDMI output to the video's resolution (4K) while playing */
    val autoFrameRate: Boolean = false,
    /** Motion: "match" (screen Hz = multiple of the video fps), "max" (highest Hz always), "off" */
    val motionMode: String = "match",
    /** When the app's players show no picture: open the external players one after the other by itself */
    val autoExternal: Boolean = false,
    /** Touch gestures in the player (tap, double tap seek, swipe volume / brightness) */
    val touchGestures: Boolean = false,
    /** First start: the device setup was done */
    val setupDone: Boolean = false,
    // ---- parental control ----
    val parentalPin: String = "0000",
    val appLockEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    /** Admin (service) mode: when true the edit menus, recordings and the configured device identity are hidden. */
    val adminHidden: Boolean = false,
    /** What to do with channels found dead by the channel check: "mark" (✅/❌) or "hide". */
    val deadChannelMode: String = "mark",
    /** Small clock + date always visible on top of the video. */
    val playerClock: Boolean = true,
    // ---- VPN (WireGuard) ----
    val vpnConfigs: List<VpnConfig> = emptyList(),
    val vpnSelected: String = "",
    /** true = only NEW LIFE TV goes through the VPN, false = the whole device. */
    val vpnAppOnly: Boolean = true,
    val vpnAutoConnect: Boolean = false,
    val recordStorageIndex: Int = 0,
    val bufferSeconds: Int = 15,
    val resizeMode: Int = 0,
    /** Colour theme (index in [Themes]). */
    val theme: Int = 0,
    /** Kids mode: adult groups hidden, leaving it needs the parental PIN. */
    val kidsMode: Boolean = false,
    /** Resume movies and episodes where they were left. */
    val resumePlayback: Boolean = true,
    /** Pause live TV: keep saving the channel while paused, continue from the same moment */
    val timeshift: Boolean = true,
    /** Longest pause kept (minutes) */
    val timeshiftMinutes: Int = 60,
    /** Prepare the next/previous channel links in advance for faster zapping. */
    val fastZap: Boolean = true,
    /** Picture size kept for every channel (1 = 100%); < 1 shrinks for TVs that cut the edges. */
    val videoScale: Float = 1f,
    /** Names of the 16 favourite lists ("" = default name) */
    val favListNames: List<String> = emptyList(),
    /** Info line at the bottom of the player (version, decoder, frames) */
    val playerInfoLine: Boolean = true,
    /** Picture brightness in the player: 0.3 … 1.0 (dims the picture), 1.0 = normal */
    val videoBrightness: Float = 1f,
    /** Movies / series shown as "posters" (pictures) or "names" (list of names) */
    val vodView: String = "posters",
)

/** Something being watched: used for "continue watching" (movies, episodes) and "recently watched" channels. */
data class WatchItem(
    val profileId: String = "",
    val entry: MediaEntry = MediaEntry(),
    /** For an episode: its series, season number and episode id (entry then describes the episode). */
    val series: MediaEntry? = null,
    val seasonNumber: Int = 0,
    val episodeId: String = "",
    val position: Long = 0L,
    val duration: Long = 0L,
    val updated: Long = 0L,
) {
    val key: String get() = profileId + "|" + (series?.id?.let { "S$it|$seasonNumber|$episodeId" } ?: "${entry.kind}|${entry.id}")
    val progress: Float get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
}

/** A reminder set on a programme of the TV guide. */
data class Reminder(
    val id: Int = 0,
    val profileId: String = "",
    val channel: MediaEntry = MediaEntry(),
    val title: String = "",
    val start: Long = 0L,
)

/** "All servers" mode: a virtual subscription that shows every server's lists together. */
object AllServers {
    const val ID = "__all__"
    /** Separator between the server id and the original id inside the merged lists. */
    const val SEP = "§"
    fun profile() = Profile(id = ID, type = ProfileType.M3U, nickname = L.t("🌐 كل السيرفرات", "🌐 All servers"))
    fun wrap(profileId: String, id: String) = profileId + SEP + id
    fun owner(id: String): String? = if (id.contains(SEP)) id.substringBefore(SEP) else null
    fun inner(id: String): String = if (id.contains(SEP)) id.substringAfter(SEP) else id
    /** The original entry (as its own server knows it) and its server id. */
    fun unwrap(e: MediaEntry): Pair<String, MediaEntry>? {
        val owner = owner(e.id) ?: return null
        return owner to e.copy(id = inner(e.id), categoryId = inner(e.categoryId))
    }
}

/** [list] = which of the 16 favourite lists (0..15) it belongs to. */
data class Favorite(val profileId: String = "", val entry: MediaEntry = MediaEntry(), val list: Int = 0)

data class ScheduledRecording(
    val id: String = UUID.randomUUID().toString(),
    val profileId: String = "",
    val entry: MediaEntry = MediaEntry(),
    val title: String = "",
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val status: String = STATUS_SCHEDULED,
) {
    companion object {
        const val STATUS_SCHEDULED = "scheduled"
        const val STATUS_RECORDING = "recording"
        const val STATUS_DONE = "done"
        const val STATUS_FAILED = "failed"
        const val STATUS_STOPPED = "stopped"
    }
}

data class Backup(
    val app: String = "NEW LIFE TV",
    val version: Int = 1,
    val profiles: List<Profile> = emptyList(),
    val favorites: List<Favorite> = emptyList(),
    val settings: AppSettings = AppSettings(),
    /** Imported playlists (TXT / M3U files) by file name, so they come back with the servers. */
    val files: Map<String, String> = emptyMap(),
)

/** Locked / hidden groups and channels. Keys: "profileId|KIND|cat|id" or "profileId|KIND|ch|id". */
data class Parental(
    val locked: List<String> = emptyList(),
    val hidden: List<String> = emptyList(),
)

/** The fixed PINs are stored only as salted SHA-256 hashes, never as plain text. */
object Pins {
    /** Master PIN: opens every locked channel and group, and can reset the parental PIN. */
    private const val MASTER_HASH = "b7b1602ad8cc71146cf64fd452d427d715a957508154b4cb757350cb5580ed38"
    /** Admin PIN: shows / hides the edit menus, recordings and the device identity screens. */
    private const val ADMIN_HASH = "28a6c35f1c5b588b8122ae3787bad7c4c58fe2eb63463ef433e7d68db12524ed"

    private fun hash(pin: String) = DeviceIdentity.sha256("NewLifeTV:" + pin.trim())
    fun isMaster(pin: String) = hash(pin) == MASTER_HASH
    fun isAdmin(pin: String) = hash(pin) == ADMIN_HASH
}

/** A WireGuard configuration (wg-quick .conf text) imported by the user. */
data class VpnConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val text: String = "",
)
