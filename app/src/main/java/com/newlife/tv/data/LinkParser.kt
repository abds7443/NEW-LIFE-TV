package com.newlife.tv.data

import java.net.URLDecoder

/**
 * Turns pasted text into subscriptions. Every line can be:
 *  - an Xtream link:  http://host:port/get.php?username=U&password=P&type=m3u_plus  (or player_api.php?…)
 *  - "host user pass" or "host|user|pass" (Xtream written by hand)
 *  - a MAG / Stalker portal:  http://host:port/c/  (+ a MAC on the same line or in the MAC box)
 *  - any other link (m3u / m3u8 / txt …) = M3U playlist
 */
object LinkParser {
    private val macRe = Regex("(?i)\\b([0-9a-f]{2}[:\\-]){5}[0-9a-f]{2}\\b")
    private val urlRe = Regex("(?i)\\b(https?|rtmp|rtsp)://[^\\s\"'<>|,;]+")

    data class Result(val profiles: List<Profile>, val skipped: List<String>)

    /** What a pasted text / imported TXT or M3U file contains. */
    data class Analysis(
        /** Subscriptions found (Xtream, portals, playlist links). */
        val servers: List<Profile>,
        /** Channels found as direct stream links, already written as an M3U playlist (null = none). */
        val playlist: String?,
        val channels: Int,
        val skipped: Int,
    )

    private val streamExt = Regex("(?i)\\.(m3u8|ts|mp4|mkv|avi|flv|mpd|mov|webm|mp3|aac)(\\?|$)")

    /** True for a link of one channel / video (not a subscription). */
    private fun isStream(url: String): Boolean {
        val l = url.lowercase()
        if (l.startsWith("rtmp") || l.startsWith("rtsp") || l.startsWith("udp") || l.startsWith("rtp")) return true
        if (l.contains("username=") || l.contains("/c/") || l.contains("portal.php") || l.contains("get.php")) return false
        return streamExt.containsMatchIn(l.substringBefore('#'))
    }

    /**
     * Reads a TXT / M3U text: a real M3U playlist is kept as it is; lines of "name, link" or bare
     * stream links become a playlist; Xtream / portal / playlist links become subscriptions.
     */
    /** A long link split over several lines when copied (lines starting / ending with ? & =) is joined again. */
    fun joinBroken(text: String): String {
        val out = ArrayList<String>()
        for (raw in text.lines()) {
            val l = raw.trim()
            val prev = out.lastOrNull()
            if (prev != null && l.isNotEmpty() && prev.contains("://") && !prev.contains(' ') &&
                (l[0] in "?&=" || prev.last() in "?&=/" ) && !l.contains("://")
            ) out[out.size - 1] = prev + l
            else out += l
        }
        return out.joinToString("\n")
    }

    /** Repairs links that lost letters when copied: "ttp://", "htp://", "http//", "hxxp://". */
    fun repair(text: String): String = text
        .replace(Regex("(?im)(^|[\\s,|;=])(?:ttps|htps|htttps)://"), "$1https://")
        .replace(Regex("(?im)(^|[\\s,|;=])(?:ttp|htp|httpp|hxxp|htttp|tp)://"), "$1http://")
        .replace(Regex("(?i)\\bhttp(s?)//"), "http$1://")

    fun analyze(text: String, defaultMac: String = ""): Analysis {
        val clean0 = joinBroken(repair(text.removePrefix("\uFEFF")))
        // provider message written as  host / username=… / password=…  on separate lines
        val userM = Regex("(?im)^\\s*(?:username|user|اسم المستخدم)\\s*[=:]\\s*(\\S+)").find(clean0)
        val passM = Regex("(?im)^\\s*(?:password|pass|كلمة المرور)\\s*[=:]\\s*(\\S+)").find(clean0)
        val clean = if (userM != null && passM != null) {
            val host = urlRe.findAll(clean0).map { it.value }.firstOrNull { !it.contains("username=", true) }
            if (host != null) {
                val joined = host.trimEnd('/') + " " + userM.groupValues[1] + " " + passM.groupValues[1]
                clean0.lines().filterNot { l ->
                    l.trim() == host || l.trim().equals(userM.value.trim(), true) || l.trim().equals(passM.value.trim(), true)
                }.joinToString("\n") + "\n" + joined
            } else clean0
        } else clean0
        if (clean.contains("#EXTINF", ignoreCase = true)) {
            val n = Regex("(?i)#EXTINF").findAll(clean).count()
            return Analysis(emptyList(), clean, n, 0)
        }
        val lines = clean.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val bareStreams = lines.count { l -> urlRe.find(l)?.let { u -> l.trim() == u.value && isStream(u.value) } == true }
        val servers = ArrayList<Profile>()
        val channels = StringBuilder()
        var count = 0
        var skipped = 0
        var pendingName = ""
        for (line in lines) {
            if (line.startsWith("#")) continue
            val m = urlRe.find(line)
            if (m == null) { pendingName = line.take(80); continue } // a name on its own line, link on the next
            val url = m.value.trimEnd('.', ')', ']')
            val named = line.replace(m.value, "").trim(' ', ',', '|', ';', '-', ':', '=', '\t')
            // a lone ".m3u8" link with nothing else is usually a playlist; many of them are channels
            val asChannel = isStream(url) && (named.isNotEmpty() || pendingName.isNotEmpty() || bareStreams >= 3 ||
                !url.lowercase().substringBefore('?').endsWith(".m3u8"))
            if (asChannel) {
                count++
                val name = named.ifEmpty { pendingName }.ifEmpty { "Channel $count" }
                channels.append("#EXTINF:-1 group-title=\"Imported\",").append(name.replace(",", " ")).append('\n').append(url).append('\n')
            } else {
                val p = parseLine(line, defaultMac)
                if (p == null) skipped++ else if (servers.none { same(it, p) }) servers += p
            }
            pendingName = ""
        }
        return Analysis(servers, if (count > 0) "#EXTM3U\n$channels" else null, count, skipped)
    }

    fun parse(text: String, defaultMac: String = ""): Result {
        val out = ArrayList<Profile>()
        val skipped = ArrayList<String>()
        text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
            val p = parseLine(line, defaultMac)
            if (p == null) skipped += line else if (out.none { same(it, p) }) out += p
        }
        return Result(out, skipped)
    }

    fun same(a: Profile, b: Profile) =
        a.type == b.type && a.portalUrl.trimEnd('/').equals(b.portalUrl.trimEnd('/'), true) &&
            a.username == b.username && DeviceIdentity.normalizeMac(a.mac) == DeviceIdentity.normalizeMac(b.mac)

    private fun query(url: String, name: String): String? {
        val q = url.substringAfter('?', "")
        return q.split('&').firstOrNull { it.substringBefore('=').equals(name, true) }
            ?.substringAfter('=', "")
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            ?.takeIf { it.isNotBlank() }
    }

    private fun base(url: String): String {
        val scheme = url.substringBefore("://")
        val rest = url.substringAfter("://")
        return scheme + "://" + rest.substringBefore('/').substringBefore('?')
    }

    private fun host(url: String) = url.substringAfter("://").substringBefore('/').substringBefore('?')

    private fun parseLine(line: String, defaultMac: String): Profile? {
        val url = urlRe.find(line)?.value?.trimEnd('.', ')', ']')
        val mac = macRe.find(line)?.value ?: defaultMac
        if (url == null) return null
        val lower = url.lowercase()

        // Xtream link with username / password in it
        val user = query(url, "username")
        val pass = query(url, "password")
        if (user != null && pass != null && (lower.contains("get.php") || lower.contains("player_api.php") || lower.contains("xmltv.php") || lower.contains("panel_api.php"))) {
            return Profile(type = ProfileType.XTREAM, nickname = host(url), portalUrl = base(url), username = user, password = pass)
        }
        // "host user pass" written by hand
        val rest = line.replace(url, " ").split(Regex("[\\s|,;]+")).filter { it.isNotBlank() && !macRe.matches(it) }
        if (rest.size >= 2 && !lower.contains(".m3u")) {
            return Profile(type = ProfileType.XTREAM, nickname = host(url), portalUrl = base(url), username = rest[0], password = rest[1])
        }
        // MAG / Stalker portal
        val looksPortal = lower.contains("/c/") || lower.endsWith("/c") || lower.contains("stalker_portal") ||
            lower.contains("portal.php") || lower.contains("load.php") || lower.contains("/server/load")
        if (looksPortal || (mac.isNotBlank() && !lower.contains(".m3u"))) {
            val m = DeviceIdentity.normalizeMac(mac)
            if (!DeviceIdentity.isValidMac(m)) return null // a portal without a MAC cannot log in
            return Profile(type = ProfileType.STALKER, nickname = host(url), portalUrl = url, mac = m)
        }
        // everything else: playlist
        val name = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.').ifBlank { host(url) }
        return Profile(type = ProfileType.M3U, nickname = name.take(40), portalUrl = url)
    }
}
