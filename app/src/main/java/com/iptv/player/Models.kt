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
) {
    val nk: String by lazy(LazyThreadSafetyMode.PUBLICATION) { normKey(name) }   // titre normalisé, calculé une seule fois
}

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
    return normalizeFavs(s.split("\n").filter { it.isNotBlank() }.toSet())
}
// Dossier de cache durable (filesDir, non vidé par Android sous pression de stockage)
fun Context.catalogDir(): File = File(filesDir, "catalog").apply { if (!exists()) mkdirs() }

// Clé TMDB (tendances) — saisie par l'utilisateur, stockée chiffrée
fun saveTmdbKey(c: Context, k: String) { c.iptvPrefs().edit().putString("tmdb_key", k).apply() }
fun loadTmdbKey(c: Context): String = c.iptvPrefs().getString("tmdb_key", "") ?: ""

// Taille des sous-titres (multiplicateur)
fun saveSubScale(c: Context, s: Float) { c.iptvPrefs().edit().putFloat("sub_scale", s).apply() }
fun loadSubScale(c: Context): Float = c.iptvPrefs().getFloat("sub_scale", 1f)

fun loadTastes(c: Context): Pair<Set<String>, Set<String>> {
    val p = c.iptvPrefs()
    fun set(k: String) = (p.getString(k, "") ?: "").split("\n").filter { it.isNotBlank() }.toSet()
    return normalizeTastes(set("taste_like")) to normalizeTastes(set("taste_dislike"))
}
fun saveTastes(c: Context, liked: Set<String>, disliked: Set<String>) {
    c.iptvPrefs().edit()
        .putString("taste_like", liked.joinToString("\n"))
        .putString("taste_dislike", disliked.joinToString("\n")).apply()
}
// Lus récemment, par type (live / vod / series), plus récent en tête
data class Recent(val url: String, val name: String, val logo: String = "", val cmd: String = "", val src: String = "", val at: Long = 0L)
private fun flat(s: String) = s.replace('\t', ' ').replace('\n', ' ')
private fun writeRecents(c: Context, section: String, l: List<Recent>) {
    c.iptvPrefs().edit().putString("recents_$section",
        l.joinToString("\n") { listOf(it.url, it.name, it.logo, it.cmd, it.src, it.at.toString()).joinToString("\t") { f -> flat(f) } }).apply()
}
fun pushRecent(c: Context, section: String, ch: Ch, cfg: Cfg) {
    val r = Recent(ch.url ?: return, ch.name, ch.logo, ch.cmd, srcTag(cfg), System.currentTimeMillis())
    // Une série ne prend qu'une place : le dernier épisode lancé
    val serie = if (section == "series" && ch.name.contains(" · Saison")) ch.name.substringBefore(" · Saison") + " · Saison" else null
    writeRecents(c, section, (listOf(r) + loadRecents(c, section).filter { it.url != r.url && (serie == null || !it.name.startsWith(serie)) }).take(12))
}
fun loadRecents(c: Context, section: String): List<Recent> {
    val s = c.iptvPrefs().getString("recents_$section", "") ?: ""
    return s.split("\n").filter { it.contains("\t") }.map { l ->
        val p = l.split("\t"); Recent(p[0], p[1], p.getOrElse(2) { "" }, p.getOrElse(3) { "" }, p.getOrElse(4) { "" }, p.getOrElse(5) { "" }.toLongOrNull() ?: 0L)
    }
}
// Élément relançable, rattaché à sa playlist d'origine (null si elle est supprimée ou désactivée)
fun recentCh(r: Recent, sources: List<Cfg>): Ch? {
    val i = sources.indexOfFirst { if (r.src.isNotEmpty()) srcTag(it) == r.src else r.url.contains(it.host) }
    if (i < 0 || !sources[i].enabled) return null
    if (sources[i].kind == "stalker" && r.cmd.isBlank()) return null   // ancien format, sans la commande de lecture
    return Ch(r.name, r.logo, "", r.url, srcIdx = i, cmd = r.cmd)
}

/* ---------------- Séries suivies ---------------- */
fun saveFollows(c: Context, l: List<Follow>) {
    val arr = JSONArray()
    l.forEach { f ->
        arr.put(JSONObject().put("id", f.seriesId).put("src", f.src).put("name", f.name).put("cover", f.cover)
            .put("last", f.lastKey).put("next", f.next).put("date", f.nextDate).put("status", f.status)
            .put("checked", f.checkedAt).put("seen", f.seenAt))
    }
    c.iptvPrefs().edit().putString("follows", arr.toString()).apply()
}
fun loadFollows(c: Context): List<Follow> = try {
    val arr = JSONArray(c.iptvPrefs().getString("follows", "[]"))
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        Follow(o.optString("id"), o.optString("src"), o.optString("name"), o.optString("cover"), o.optString("last"),
            o.optString("next"), o.optString("date"), o.optString("status"), o.optLong("checked"), o.optLong("seen"))
    }
} catch (_: Exception) { emptyList() }

// Playlist éditée : favoris, reprises, récents et séries suivies sont reportés sur la nouvelle adresse
fun migrateSource(c: Context, old: Cfg, new: Cfg) {
    if (old.host == new.host && old.user == new.user && old.pass == new.pass && old.mac == new.mac) return
    val p = c.iptvPrefs()
    val to = srcTag(new); val from = srcTag(old)
    saveFavCh(c, loadFavCh(c).map { remapKey(it, old, new) }.toSet())
    listOf("live", "vod", "series", "home", "foot").forEach { s ->
        writeRecents(c, s, loadRecents(c, s).map { it.copy(url = remapUrl(it.url, old, new), src = if (it.src == from) to else it.src) })
    }
    saveFollows(c, loadFollows(c).map { if (it.src == from) it.copy(src = to, lastKey = remapKey(it.lastKey, old, new)) else it })
    val ed = p.edit()
    p.all.forEach { (k, v) ->
        if ((k.startsWith("pos_") || k.startsWith("pct_")) && v is Long) { val n = remapKey(k, old, new); if (n != k) { ed.putLong(n, v); ed.remove(k) } }
    }
    ed.apply()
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

