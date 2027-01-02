package com.iptv.player

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.File

/* ---------------- Football (football-data.org) ---------------- */
data class FMatch(val comp: String, val home: String, val away: String, val ts: Long, val status: String, val hs: Int, val aws: Int) {
    val done get() = status == "FINISHED"
    val live get() = status == "IN_PLAY" || status == "PAUSED"
}
class FClub(val name: String, val words: List<String>)
class FResult(val matches: List<FMatch>, val error: String?)

object Foot {
    val COMPS = listOf("PL" to "Premier League", "PD" to "Liga", "CL" to "Ligue des champions")
    val CLUBS = listOf(
        FClub("Manchester City", listOf("MANCHESTER", "CITY")), FClub("Arsenal", listOf("ARSENAL")), FClub("Liverpool", listOf("LIVERPOOL")),
        FClub("Manchester United", listOf("MANCHESTER", "UNITED")), FClub("Chelsea", listOf("CHELSEA")), FClub("Tottenham", listOf("TOTTENHAM")),
        FClub("Real Madrid", listOf("REAL", "MADRID")), FClub("Barcelona", listOf("FC", "BARCELONA")), FClub("Atletico Madrid", listOf("ATLETICO", "MADRID")),
        FClub("Paris Saint-Germain", listOf("PARIS", "GERMAIN")), FClub("Bayern Munich", listOf("BAYERN")), FClub("Borussia Dortmund", listOf("DORTMUND")),
        FClub("Juventus", listOf("JUVENTUS")), FClub("Inter", listOf("INTERNAZIONALE")), FClub("Milan", listOf("AC", "MILAN"))
    )
    private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L // cache 6 h
    private const val DAY = 24 * 60 * 60 * 1000L

    fun token(ctx: Context): String = ctx.iptvPrefs().getString("fd_token", "") ?: ""
    fun saveToken(ctx: Context, t: String) { ctx.iptvPrefs().edit().putString("fd_token", t.trim()).apply() }
    // On retient les clubs décochés : tous cochés par défaut
    fun clubsOff(ctx: Context): Set<String> = (ctx.iptvPrefs().getString("fd_clubs_off", "") ?: "").split("|").filter { it.isNotBlank() }.toSet()
    fun saveClubsOff(ctx: Context, off: Set<String>) { ctx.iptvPrefs().edit().putString("fd_clubs_off", off.joinToString("|")).apply() }

    private fun words(s: String) = footKey(s).split(" ")
    private fun plays(m: FMatch, c: FClub) = listOf(m.home, m.away).any { t -> words(t).let { w -> c.words.all { it in w } } }
    fun nextOf(l: List<FMatch>, c: FClub, now: Long): FMatch? =
        l.filter { plays(it, c) && (it.live || (it.status in setOf("SCHEDULED", "TIMED") && it.ts > now - 3 * 60 * 60 * 1000L)) }.minByOrNull { it.ts }
    fun lastOf(l: List<FMatch>, c: FClub): FMatch? = l.filter { plays(it, c) && it.done }.maxByOrNull { it.ts }

    private val OTHER_SPORTS = listOf("F1", "NBA", "MOTO", "UFC", "RUGBY", "TENNIS", "GOLF")
    fun airs(comp: String, channel: String): Boolean {
        val n = footKey(channel)
        if (n.split(" ").any { w -> OTHER_SPORTS.any { w.startsWith(it) } }) return false
        return when (comp) {
            "PL" -> n.contains("CANAL") && listOf("PREMIER", "SPORT", "FOOT").any { n.contains(it) }
            "PD" -> n.contains("DAZN") || (n.contains("DISNEY") && (n.contains("PLUS") || channel.contains("+")))
            "CL" -> n.contains("CANAL") && n.contains("FOOT")
            else -> false
        }
    }

    private class Refused(msg: String) : Exception(msg)
    private fun get(u: String, token: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 25000
        c.setRequestProperty("X-Auth-Token", token)
        val code = c.responseCode
        if (code in 200..299) return c.inputStream.bufferedReader().use { it.readText() }
        val body = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        throw Refused(when {
            code == 429 -> "Trop de demandes : réessaie dans une minute."
            code == 401 || code == 403 || (code == 400 && body.contains("token", true)) -> "Clé refusée."
            else -> "Planning indisponible pour le moment."
        })
    }
    private fun parse(comp: String, raw: String): List<FMatch> {
        val arr = JSONObject(raw).getJSONArray("matches")
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ft = o.optJSONObject("score")?.optJSONObject("fullTime")
            FMatch(comp, o.optJSONObject("homeTeam")?.optString("name").orEmpty(), o.optJSONObject("awayTeam")?.optString("name").orEmpty(),
                try { sdf.parse(o.optString("utcDate"))?.time ?: 0L } catch (_: Exception) { 0L }, o.optString("status"), ft?.optInt("home", -1) ?: -1, ft?.optInt("away", -1) ?: -1)
        }
    }
    // Une requête par compétition au plus toutes les 6 h ; en cas d'échec, le dernier planning connu reste affiché
    fun load(ctx: Context): FResult {
        val token = token(ctx)
        if (token.isBlank()) return FResult(emptyList(), null)
        val out = ArrayList<FMatch>(); var error: String? = null
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val now = System.currentTimeMillis()
        val range = "dateFrom=${day.format(java.util.Date(now - 8 * DAY))}&dateTo=${day.format(java.util.Date(now + 15 * DAY))}"
        for ((code, _) in COMPS) {
            val f = File(ctx.cacheDir, "fd_$code.json")
            try {
                val fresh = DiskCache.read(f, Load.FRESH, MAX_AGE_MS)
                if (fresh != null) { out.addAll(parse(code, fresh)); continue }
                if (error == null) {
                    val raw = get("https://api.football-data.org/v4/competitions/$code/matches?$range", token)
                    out.addAll(parse(code, raw)); DiskCache.write(f, raw); continue
                }
            } catch (e: Refused) { error = e.message } catch (_: Exception) { error = "Planning indisponible pour le moment." }
            try { if (f.exists()) out.addAll(parse(code, f.readText())) } catch (_: Exception) {}
        }
        return FResult(out, error)
    }
}

// Normalise un nom (chaîne ou équipe) pour comparer : majuscules, sans accents ni ponctuation
fun footKey(s: String): String =
    s.uppercase().replace('É', 'E').replace('È', 'E').replace('Ê', 'E').replace('À', 'A')
        .replace('Â', 'A').replace('Ç', 'C').replace('Î', 'I').replace('Ô', 'O').replace('Û', 'U')
        .map { if (it.isLetterOrDigit() || it == ' ') it else ' ' }.joinToString("")

/* ---------------- Statut des séries (TVmaze, gratuit, sans clé) ---------------- */
object Tv {
    data class Info(val status: String, val nextDate: String)

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000; c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", "IPTVPlayer/1.0")
        c.inputStream.bufferedReader().use { return it.readText() }
    }
    private fun clean(n: String): String {
        var s = n
        s = s.replace(Regex("^\\s*[A-Za-z]{2,3}\\s*[|\\-:]\\s*"), "")   // préfixe pays (FR -, EN |…)
        s = s.replace(Regex("\\([^)]*\\)"), " ")                         // (2026), (US), (FR)…
        s = s.replace(Regex("\\[[^\\]]*\\]"), " ")                       // [tags]
        s = s.replace(Regex("\\b(19|20)\\d{2}\\b"), " ")                // année isolée
        s = s.replace(Regex("\\b(4K|UHD|FHD|HD|HEVC|VF|VOSTFR|VOST|MULTI|FR|EN|US|VOD)\\b", RegexOption.IGNORE_CASE), " ")
        s = s.replace("|", " ").replace(Regex("[_]+"), " ").replace(Regex("\\s+"), " ").trim()
        return s
    }
    // Cache mémoire simple (par nom nettoyé) pour éviter de refrapper TVmaze
    private val cache = HashMap<String, Info?>()
    fun lookup(name: String): Info? {
        val q = clean(name).ifBlank { return null }
        cache[q]?.let { return it }
        if (cache.containsKey(q)) return null
        val res = try {
            val o = org.json.JSONObject(get("https://api.tvmaze.com/singlesearch/shows?q=" + URLEncoder.encode(q, "UTF-8")))
            val status = o.optString("status", "")
            var next = ""
            val href = o.optJSONObject("_links")?.optJSONObject("nextepisode")?.optString("href", "") ?: ""
            if (href.isNotBlank()) {
                try { next = org.json.JSONObject(get(href)).optString("airdate", "") } catch (_: Exception) {}
            }
            Info(status, next)
        } catch (_: Exception) { null }
        cache[q] = res
        return res
    }
}

