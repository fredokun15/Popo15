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

/* ---------------- Données ---------------- */
data class Cfg(
    val host: String, val user: String, val pass: String, val ext: String, val name: String = "",
    val kind: String = "xtream",   // "xtream" ou "stalker"
    val mac: String = "",          // adresse MAC pour Stalker Portal
    val enabled: Boolean = true    // playlist activée/désactivée
)
data class Cat(val id: String, val name: String)
data class Ch(
    val name: String,
    val logo: String,
    val group: String,
    val url: String?,        // null pour une série (on ouvre ses épisodes)
    val seriesId: String? = null,
    val streamId: String? = null,  // id Xtream (pour fiche VOD / EPG Live)
    val srcIdx: Int = 0,           // index de la source (playlist) d'origine
    val sourceName: String = "",   // nom de la source, pour le choix de qualité
    val epgId: String = "",        // epg_channel_id (guide XMLTV)
    val rating: String = "",       // note (sur 10) pour films / séries
    val cmd: String = ""           // commande Stalker (à résoudre via create_link)
)

// Clé de regroupement : même contenu malgré les variantes de qualité / source
private val RE_BRACKETS = Regex("\\[[^\\]]*\\]")
private val RE_PARENS = Regex("\\([^)]*\\)")
private val RE_QUALITY = Regex("\\b(4k|uhd|2160p?|fhd|1080p?|hd|720p?|sd|h\\.?265|hevc|h\\.?264|multi|vf|vo|vostfr|fr)\\b")
private val RE_NONALNUM = Regex("[^a-z0-9]+")
fun normKey(name: String): String = name.lowercase()
    .replace(RE_BRACKETS, " ")
    .replace(RE_PARENS, " ")
    .replace(RE_QUALITY, " ")
    .replace(RE_NONALNUM, " ").trim()

// Étiquette d'une variante (qualité détectée + nom de la source)
fun qualityLabel(ch: Ch): String {
    val n = ch.name.lowercase()
    val q = when {
        Regex("\\b(4k|uhd|2160)").containsMatchIn(n) -> "4K"
        Regex("\\b(fhd|1080)").containsMatchIn(n) -> "FHD"
        Regex("\\b(hd|720)").containsMatchIn(n) -> "HD"
        Regex("\\bsd\\b").containsMatchIn(n) -> "SD"
        else -> ""
    }
    return listOfNotNull(q.ifEmpty { null }, ch.sourceName.ifEmpty { null })
        .joinToString(" · ").ifEmpty { ch.name }
}
data class VodInfo(
    val plot: String, val rating: String, val genre: String, val duration: String,
    val director: String, val cast: String, val image: String, val trailer: String
)

data class SeriesData(
    val name: String, val plot: String, val rating: String, val genre: String,
    val cover: String, val releaseDate: String, val cast: String,
    val seasons: List<String>, val episodesBySeason: Map<String, List<Ch>>
)

// Identifiant stable d'une playlist (pour nommer/vider son cache indépendamment)
fun srcTag(cfg: Cfg): String = (cfg.host + "|" + (if (cfg.kind == "stalker") cfg.mac else cfg.user)).hashCode().toString()
// Vide le cache disque d'UNE seule playlist (pour la recharger indépendamment)
fun clearSourceCache(c: Context, cfg: Cfg) {
    val tag = srcTag(cfg)
    try {
        c.catalogDir().listFiles()?.forEach { f ->
            val n = f.name
            if (n.startsWith("xt_${tag}_") || n.startsWith("stk_${tag}_") || n == "epg_$tag.xml") f.delete()
        }
    } catch (_: Exception) {}
}

/* ---------------- Préférences (liste de sources) ---------------- */
fun saveSources(c: Context, list: List<Cfg>) {
    val arr = JSONArray()
    list.forEach {
        arr.put(org.json.JSONObject()
            .put("host", it.host).put("user", it.user).put("pass", it.pass)
            .put("ext", it.ext).put("name", it.name)
            .put("kind", it.kind).put("mac", it.mac).put("enabled", it.enabled))
    }
    c.iptvPrefs().edit().putString("sources", arr.toString()).apply()
}
fun saveHidden(c: Context, section: String, hidden: Set<String>) {
    c.iptvPrefs().edit().putString("hidden_$section", hidden.joinToString("\n")).apply()
}
fun loadHidden(c: Context, section: String): Set<String> {
    val s = c.iptvPrefs().getString("hidden_$section", "") ?: ""
    return s.split("\n").filter { it.isNotBlank() }.toSet()
}
fun saveFavCats(c: Context, section: String, fav: Set<String>) {
    c.iptvPrefs().edit().putString("favcat_$section", fav.joinToString("\n")).apply()
}
fun loadFavCats(c: Context, section: String): Set<String> {
    val s = c.iptvPrefs().getString("favcat_$section", "") ?: ""
    return s.split("\n").filter { it.isNotBlank() }.toSet()
}
// Ordre personnalisé des catégories (par section)
fun saveCatOrder(c: Context, section: String, order: List<String>) {
    c.iptvPrefs().edit().putString("catorder_$section", order.joinToString("\n")).apply()
}
fun loadCatOrder(c: Context, section: String): List<String> {
    val s = c.iptvPrefs().getString("catorder_$section", "") ?: ""
    return s.split("\n").filter { it.isNotBlank() }
}
// Nom de catégorie lisible : retire les décorations en début/fin (symboles, tirets)
fun catLabel(s: String): String {
    val t = s.trim().replace(Regex("^[^\\p{L}\\p{N}]+"), "").replace(Regex("[^\\p{L}\\p{N}]+$"), "")
    return t.ifBlank { s.trim() }
}
// Favoris de chaînes/films (par URL, toutes sections)
fun saveFavCh(c: Context, fav: Set<String>) {
    c.iptvPrefs().edit().putString("favch", fav.joinToString("\n")).apply()
}
fun loadFavCh(c: Context): Set<String> {
    val s = c.iptvPrefs().getString("favch", "") ?: ""
    return s.split("\n").filter { it.isNotBlank() }.toSet()
}
// Dossier de cache durable (filesDir, non vidé par Android sous pression de stockage)
fun Context.catalogDir(): File = File(filesDir, "catalog").apply { if (!exists()) mkdirs() }

// Clé TMDB (tendances) — saisie par l'utilisateur, stockée chiffrée
fun saveTmdbKey(c: Context, k: String) { c.iptvPrefs().edit().putString("tmdb_key", k).apply() }
fun loadTmdbKey(c: Context): String = c.iptvPrefs().getString("tmdb_key", "") ?: ""

// Taille des sous-titres (multiplicateur)
fun saveSubScale(c: Context, s: Float) { c.iptvPrefs().edit().putFloat("sub_scale", s).apply() }
fun loadSubScale(c: Context): Float = c.iptvPrefs().getFloat("sub_scale", 1f)

// Clé stable par contenu : favoris et reprises survivent à un changement d'identifiants/URL
fun favKey(ch: Ch): String = ch.streamId?.takeIf { it.isNotBlank() } ?: ch.seriesId?.takeIf { it.isNotBlank() } ?: normKey(ch.name)
// Goûts pour la découverte : films aimés / pas pour moi (clé stable par contenu)
fun tasteKey(ch: Ch): String = ch.streamId?.takeIf { it.isNotBlank() } ?: normKey(ch.name)
fun loadTastes(c: Context): Pair<Set<String>, Set<String>> {
    val p = c.iptvPrefs()
    fun set(k: String) = (p.getString(k, "") ?: "").split("\n").filter { it.isNotBlank() }.toSet()
    return set("taste_like") to set("taste_dislike")
}
fun saveTastes(c: Context, liked: Set<String>, disliked: Set<String>) {
    c.iptvPrefs().edit()
        .putString("taste_like", liked.joinToString("\n"))
        .putString("taste_dislike", disliked.joinToString("\n")).apply()
}
// Lus récemment, par section : liste de "url\tnom", plus récent en tête
fun pushRecent(c: Context, section: String, url: String, name: String) {
    val cur = loadRecents(c, section).filter { it.first != url }
    val list = (listOf(url to name) + cur).take(12)
    c.iptvPrefs().edit()
        .putString("recents_$section", list.joinToString("\n") { it.first + "\t" + it.second }).apply()
}
fun loadRecents(c: Context, section: String): List<Pair<String, String>> {
    val s = c.iptvPrefs().getString("recents_$section", "") ?: ""
    return s.split("\n").filter { it.contains("\t") }.map { val p = it.split("\t", limit = 2); p[0] to p[1] }
}
fun loadSources(c: Context): List<Cfg> {
    val p = c.iptvPrefs()
    val s = p.getString("sources", null)
    if (s == null) {
        // Migration depuis l'ancienne source unique
        val h = p.getString("host", null) ?: return emptyList()
        return listOf(Cfg(h, p.getString("user", "")!!, p.getString("pass", "")!!, p.getString("ext", "m3u8")!!, ""))
    }
    return try {
        val arr = JSONArray(s); val out = ArrayList<Cfg>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(Cfg(o.optString("host"), o.optString("user"), o.optString("pass"), o.optString("ext", "m3u8"), o.optString("name"),
                o.optString("kind", "xtream"), o.optString("mac"), o.optBoolean("enabled", true)))
        }
        out
    } catch (e: Exception) { emptyList() }
}

