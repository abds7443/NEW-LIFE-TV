package com.newlife.tv.net

import android.content.Context
import com.newlife.tv.data.AccountInfo
import com.newlife.tv.data.AllServers
import com.newlife.tv.data.Category
import com.newlife.tv.data.ContentKind
import com.newlife.tv.data.EpgProgram
import com.newlife.tv.data.Episode
import com.newlife.tv.data.L
import com.newlife.tv.data.MediaEntry
import com.newlife.tv.data.PlayRequest
import com.newlife.tv.data.Profile
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.data.Season
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * "All servers" mode: every saved server is connected at the same time and their groups and
 * channels are shown together. Ids are prefixed with the server id ("server§id") so each item
 * is always played, guided and recorded by its own server.
 */
class AllServersProvider(private val ctx: Context) : IptvProvider {
    override val profile: Profile = AllServers.profile()

    private companion object {
        /** "All" group / search across servers: at most this many items from each server (memory). */
        const val PER_SERVER_ALL = 12_000
    }

    /** Servers that answered when connecting, in the user's order. */
    private var servers: List<Profile> = emptyList()

    private fun provider(id: String): IptvProvider =
        ProviderPool.peek(id) ?: throw IOException(L.t("السيرفر غير متصل", "Server not connected"))

    private fun wrap(pid: String, e: MediaEntry) =
        e.copy(id = AllServers.wrap(pid, e.id), categoryId = AllServers.wrap(pid, e.categoryId))

    private fun unwrap(e: MediaEntry): Pair<IptvProvider, MediaEntry> {
        val (pid, inner) = AllServers.unwrap(e) ?: throw IOException(L.t("عنصر غير معروف", "Unknown item"))
        return provider(pid) to inner
    }

    override suspend fun connect(): AccountInfo = coroutineScope {
        val all = ProfileStore.profiles.value
        if (all.isEmpty()) throw IOException(L.t("لا توجد سيرفرات محفوظة", "No saved servers"))
        val results = all.map { p ->
            async {
                val ok = withTimeoutOrNull(25_000) {
                    try {
                        ProviderPool.get(ctx, p.id, fresh = ProviderPool.peek(p.id) == null)
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                } ?: false
                p to ok
            }
        }.awaitAll()
        servers = results.filter { it.second }.map { it.first }
        if (servers.isEmpty()) throw IOException(L.t("تعذر الاتصال بأي سيرفر", "Could not connect to any server"))
        AccountInfo(
            listOf(L.t("السيرفرات المتصلة", "Connected servers") to "${servers.size} / ${all.size}") +
                results.map { (p, ok) -> p.displayName() to (if (ok) "✅" else "❌") }
        )
    }

    override suspend fun categories(kind: ContentKind): List<Category> = coroutineScope {
        servers.map { p ->
            async {
                val list = runCatching { provider(p.id).categories(kind) }.getOrDefault(emptyList())
                list.filter { it.id != IptvProvider.ALL }.map {
                    Category(AllServers.wrap(p.id, it.id), p.displayName() + " • " + it.title, kind)
                }
            }
        }.awaitAll().flatten()
    }

    override suspend fun entries(kind: ContentKind, categoryId: String): List<MediaEntry> {
        if (categoryId == IptvProvider.ALL) return coroutineScope {
            servers.map { p ->
                async {
                    runCatching { provider(p.id).entries(kind, IptvProvider.ALL) }.getOrDefault(emptyList()).take(PER_SERVER_ALL).map { wrap(p.id, it) }
                }
            }.awaitAll().flatten()
        }
        val pid = AllServers.owner(categoryId) ?: return emptyList()
        return provider(pid).entries(kind, AllServers.inner(categoryId)).map { wrap(pid, it) }
    }

    override suspend fun seasons(series: MediaEntry): List<Season> {
        val (p, inner) = unwrap(series)
        return p.seasons(inner)
    }

    override suspend fun resolve(entry: MediaEntry): PlayRequest {
        val (p, inner) = unwrap(entry)
        val r = p.resolve(inner)
        return r.copy(userAgent = r.userAgent.ifBlank { p.playerUa })
    }

    override suspend fun resolveEpisode(series: MediaEntry, season: Season, episode: Episode): PlayRequest {
        val (p, inner) = unwrap(series)
        val r = p.resolveEpisode(inner, season, episode)
        return r.copy(userAgent = r.userAgent.ifBlank { p.playerUa })
    }

    override suspend fun epg(entry: MediaEntry): List<EpgProgram> {
        val (p, inner) = unwrap(entry)
        return p.epg(inner)
    }

    override suspend fun catchup(entry: MediaEntry, program: EpgProgram): PlayRequest? {
        val (p, inner) = unwrap(entry)
        return p.catchup(inner, program)?.let { r -> r.copy(userAgent = r.userAgent.ifBlank { p.playerUa }) }
    }

    override suspend fun keepAlive() {
        servers.forEach { s -> runCatching { ProviderPool.peek(s.id)?.keepAlive() } }
    }
}
