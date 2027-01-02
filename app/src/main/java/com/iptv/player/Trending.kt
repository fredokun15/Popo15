package com.iptv.player

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File

/* ---------------- Tendances (TMDB) ---------------- */
data class Art(val image: String = "", val overview: String = "")
data class TrendItem(val title: String, val year: String, val poster: String, val tv: Boolean = false, val art: Art = Art())

// "FR - Dune (2021) [4K]" -> "Dune" : titre propre, accents compris, pour la recherche d'image
private val RE_TITLE_PREFIX = Regex("^\\s*[|\\[(]?[A-Z]{2,4}[|\\])]?\\s*[-|:]\\s+")
private val RE_TITLE_NOISE = Regex("(?i)\\b(4k|uhd|2160p|fhd|1080p|720p|hdr|hevc|h\\.?26[45]|x26[45]|multi|truefrench|vostfr|vff|vfq|vf)\\b")
fun cleanTitle(name: String): String = name.substringBefore(" · ")
    .replace(Regex("\\[[^\\]]*\\]|\\([^)]*\\)"), " ").replace(RE_TITLE_PREFIX, " ").replace(RE_TITLE_NOISE, " ")
    .replace(Regex("\\s+"), " ").trim(' ', '-', '|', ':', '.').ifBlank { name.trim() }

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

    // Grande image + résumé d'un titre. Gardés 30 jours : une seule recherche par titre.
    private val arts = java.util.concurrent.ConcurrentHashMap<String, Art>()
    private fun artOf(o: JSONObject): Art {
        val b = o.optString("backdrop_path")
        return Art(if (b.isNotBlank() && b != "null") "https://image.tmdb.org/t/p/w1280$b" else "", o.optString("overview"))
    }
    fun cachedArt(title: String, tv: Boolean): Art? = arts["$tv|" + cleanTitle(title)]
    fun art(ctx: Context, key: String, title: String, tv: Boolean): Art {
        val t = cleanTitle(title); val id = "$tv|$t"
        arts[id]?.let { return it }
        if (key.isBlank() || t.isBlank()) return Art()
        return try {
            val f = File(ctx.catalogDir(), "art_" + id.hashCode() + ".json")
            val raw = DiskCache.read(f, Load.FRESH, 30L * 24 * 3600 * 1000) ?: get("https://api.themoviedb.org/3/search/" + (if (tv) "tv" else "movie") +
                "?api_key=$key&language=fr-FR&query=" + java.net.URLEncoder.encode(t, "UTF-8")).also { if (it.contains("\"results\"")) DiskCache.write(f, it) }
            val arr = JSONObject(raw).optJSONArray("results") ?: return Art()
            val k = normKey(t)
            // Titre identique exigé : mieux vaut le décor que l'image d'un autre film
            val hit = (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { o ->
                listOf("title", "name", "original_title", "original_name").any { o.optString(it).let { x -> x.isNotBlank() && normKey(x) == k } }
            }
            (if (hit != null) artOf(hit) else Art()).also { arts[id] = it }
        } catch (_: Exception) { Art() }
    }

    // Un titre : null = pas de réponse, objet vide = titre inconnu de TMDB
    fun find(key: String, title: String, tv: Boolean): JSONObject? = try {
        val k = normKey(title)
        JSONObject(get("https://api.themoviedb.org/3/search/" + (if (tv) "tv" else "movie") + "?api_key=$key&language=fr-FR&query=" + java.net.URLEncoder.encode(title, "UTF-8")))
            .optJSONArray("results")?.let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { o ->
                    listOf("title", "name", "original_title", "original_name").any { o.optString(it).let { x -> x.isNotBlank() && normKey(x) == k } }
                } ?: JSONObject()
            }
    } catch (_: Exception) { null }

    // Titres populaires d'un genre ; null = pas de réponse
    fun byGenre(ctx: Context, key: String, genre: Int, tv: Boolean, page: Int, ttl: Long): List<JSONObject>? = try {
        val type = if (tv) "tv" else "movie"
        val f = File(ctx.catalogDir(), "genre_${type}_${genre}_$page.json")
        val raw = DiskCache.read(f, Load.FRESH, ttl) ?: get("https://api.themoviedb.org/3/discover/$type?api_key=$key&language=fr-FR&sort_by=popularity.desc&vote_count.gte=200&include_adult=false&with_genres=$genre&page=$page")
            .also { if (it.contains("\"results\"")) DiskCache.write(f, it) }
        JSONObject(raw).optJSONArray("results")?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
    } catch (_: Exception) { null }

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
                if (title.isNotBlank()) out.add(TrendItem(title, date.take(4), poster, type == "tv", artOf(o)))
            }
        } catch (_: Exception) {}
        return out
    }
}
