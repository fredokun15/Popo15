package com.iptv.player

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File

/* ---------------- Tendances (TMDB) ---------------- */
data class TrendItem(val title: String, val year: String, val poster: String)

object Trending {
    private const val TTL = 24L * 60 * 60 * 1000 // 24 h

    // type : "movie" (films) ou "tv" (séries)
    fun fetch(ctx: Context, key: String, type: String): List<TrendItem> {
        if (key.isBlank()) return emptyList()
        val f = File(ctx.catalogDir(), "trend_$type.json")
        val raw = try {
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < TTL) f.readText()
            else {
                val u = "https://api.themoviedb.org/3/trending/$type/week?api_key=$key&language=fr-FR"
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 20000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", IPTV_UA)
                c.setRequestProperty("Accept", "application/json")
                val code = c.responseCode
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code in 200..299 && body.contains("\"results\"")) { try { f.writeText(body) } catch (_: Exception) {} ; body }
                else if (f.exists()) f.readText() else return emptyList()
            }
        } catch (_: Exception) { if (f.exists()) f.readText() else return emptyList() }
        return parse(raw, type)
    }

    // Recherche par acteur : renvoie les clés normalisées de sa filmographie (films + séries)
    fun actorTitles(ctx: Context, key: String, query: String): Set<String> {
        if (key.isBlank() || query.isBlank()) return emptySet()
        return try {
            val q = java.net.URLEncoder.encode(query, "UTF-8")
            val personRaw = get("https://api.themoviedb.org/3/search/person?api_key=$key&language=fr-FR&query=$q")
            val people = JSONObject(personRaw).optJSONArray("results") ?: return emptySet()
            if (people.length() == 0) return emptySet()
            val id = people.getJSONObject(0).optInt("id", -1)
            if (id < 0) return emptySet()
            val credRaw = get("https://api.themoviedb.org/3/person/$id/combined_credits?api_key=$key&language=fr-FR")
            val cast = JSONObject(credRaw).optJSONArray("cast") ?: return emptySet()
            val out = HashSet<String>()
            for (i in 0 until cast.length()) {
                val o = cast.getJSONObject(i)
                val t = o.optString("title").ifBlank { o.optString("name") }
                if (t.isNotBlank()) out.add(normKey(t))
            }
            out
        } catch (_: Exception) { emptySet() }
    }

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", IPTV_UA)
        c.setRequestProperty("Accept", "application/json")
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    private fun parse(raw: String, type: String): List<TrendItem> {
        val out = ArrayList<TrendItem>()
        try {
            val arr = JSONObject(raw).optJSONArray("results") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val title = if (type == "tv") o.optString("name") else o.optString("title")
                val date = if (type == "tv") o.optString("first_air_date") else o.optString("release_date")
                val p = o.optString("poster_path")
                val poster = if (p.isNotBlank() && p != "null") "https://image.tmdb.org/t/p/w342$p" else ""
                if (title.isNotBlank()) out.add(TrendItem(title, date.take(4), poster))
            }
        } catch (_: Exception) {}
        return out
    }
}
