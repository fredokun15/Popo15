package com.iptv.player

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.File
import java.security.MessageDigest

/* ---------------- Football (planning 5 ligues majeures via TheSportsDB) ---------------- */
data class FMatch(val league: String, val home: String, val away: String, val ts: Long)

object Foot {
    // nom affiché -> id de ligue TheSportsDB (seulement les ligues des clubs suivis)
    val LEAGUES = listOf(
        "Premier League" to "4328",
        "La Liga" to "4335",
        "Bundesliga" to "4331"
    )
    // On ne garde que les matchs de ces clubs
    private val CLUBS = listOf(
        "MANCHESTER CITY", "ARSENAL", "LIVERPOOL", "MANCHESTER UNITED", "CHELSEA",
        "REAL MADRID", "BARCELONA", "BAYERN"
    )
    private const val KEY = "123" // clé gratuite publique
    private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L // cache 6 h

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 25000; c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", "IPTVPlayer/1.0")
        c.inputStream.bufferedReader().use { return it.readText() }
    }

    private fun parseTs(e: org.json.JSONObject): Long {
        val tsStr = e.optString("strTimestamp", "")
        if (tsStr.isNotBlank()) {
            for (fmt in listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss")) {
                try {
                    val sdf = java.text.SimpleDateFormat(fmt, java.util.Locale.US)
                    if (!fmt.endsWith("XXX")) sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
                    return sdf.parse(tsStr)?.time ?: continue
                } catch (_: Exception) {}
            }
        }
        val d = e.optString("dateEvent", "")
        val t = e.optString("strTime", "").ifBlank { "00:00:00" }.take(8)
        return try {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
            sdf.parse("$d $t")?.time ?: 0L
        } catch (_: Exception) { 0L }
    }

    private fun keep(m: FMatch): Boolean {
        val h = footKey(m.home); val a = footKey(m.away)
        return CLUBS.any { h.contains(it) || a.contains(it) }
    }
    // Renvoie les matchs des clubs suivis. Le filtre est appliqué à CHAQUE lecture
    // (le cache stocke toutes les rencontres des ligues, non filtrées).
    fun fixtures(ctx: Context, refresh: Boolean = false): List<FMatch> = rawFixtures(ctx, refresh).filter { keep(it) }

    private fun rawFixtures(ctx: Context, refresh: Boolean): List<FMatch> {
        val f = File(ctx.cacheDir, "foot_v2.json")
        if (!refresh && f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE_MS) {
            try { return parseCache(f.readText()) } catch (_: Exception) {}
        }
        val out = ArrayList<FMatch>()
        LEAGUES.forEach { (name, id) ->
            try {
                val arr = org.json.JSONObject(get("https://www.thesportsdb.com/api/v1/json/$KEY/eventsnextleague.php?id=$id"))
                    .optJSONArray("events") ?: return@forEach
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    out.add(FMatch(name, e.optString("strHomeTeam"), e.optString("strAwayTeam"), parseTs(e)))
                }
            } catch (_: Exception) {}
        }
        out.sortBy { it.ts }
        try {
            val jo = org.json.JSONArray()
            out.forEach { m -> jo.put(org.json.JSONObject().put("l", m.league).put("h", m.home).put("a", m.away).put("t", m.ts)) }
            f.writeText(jo.toString())
        } catch (_: Exception) {}
        return out
    }
    private fun parseCache(s: String): List<FMatch> {
        val arr = org.json.JSONArray(s); val out = ArrayList<FMatch>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(FMatch(o.optString("l"), o.optString("h"), o.optString("a"), o.optLong("t")))
        }
        return out
    }
}

// Normalise un nom (chaîne ou équipe) pour comparer : majuscules, sans accents ni ponctuation
fun footKey(s: String): String =
    s.uppercase().replace('É', 'E').replace('È', 'E').replace('Ê', 'E').replace('À', 'A')
        .replace('Â', 'A').replace('Ç', 'C').replace('Î', 'I').replace('Ô', 'O').replace('Û', 'U')
        .map { if (it.isLetterOrDigit() || it == ' ') it else ' ' }.joinToString("")

// Jetons distinctifs d'un nom d'équipe (mots de 4+ lettres, hors mots génériques)
fun teamTokens(name: String): List<String> {
    val junk = setOf("REAL", "ATLETICO", "CLUB", "FOOTBALL", "DEPORTIVO", "UNITED", "CITY", "SPORT", "CALCIO")
    return footKey(name).split(" ").filter { it.length >= 4 && it !in junk }.ifEmpty {
        footKey(name).split(" ").filter { it.length >= 3 }
    }
}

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

