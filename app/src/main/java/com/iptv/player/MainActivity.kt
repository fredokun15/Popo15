package com.iptv.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.File
import java.security.MessageDigest

/* ---------------- Données ---------------- */
data class Cfg(
    val host: String, val user: String, val pass: String, val ext: String, val name: String = "",
    val kind: String = "xtream",   // "xtream" ou "stalker"
    val mac: String = ""           // adresse MAC pour Stalker Portal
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
fun normKey(name: String): String = name.lowercase()
    .replace(Regex("\\[[^\\]]*\\]"), " ")
    .replace(Regex("\\([^)]*\\)"), " ")
    .replace(Regex("\\b(4k|uhd|2160p?|fhd|1080p?|hd|720p?|sd|h\\.?265|hevc|h\\.?264|multi|vf|vo|vostfr|fr)\\b"), " ")
    .replace(Regex("[^a-z0-9]+"), " ").trim()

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

/* ---------------- Préférences (liste de sources) ---------------- */
fun saveSources(c: Context, list: List<Cfg>) {
    val arr = JSONArray()
    list.forEach {
        arr.put(org.json.JSONObject()
            .put("host", it.host).put("user", it.user).put("pass", it.pass)
            .put("ext", it.ext).put("name", it.name)
            .put("kind", it.kind).put("mac", it.mac))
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
                o.optString("kind", "xtream"), o.optString("mac")))
        }
        out
    } catch (e: Exception) { emptyList() }
}

/* ---------------- API Xtream ---------------- */
object Api {
    private const val MAX_AGE_MS = 12 * 60 * 60 * 1000L // 12 h de cache disque
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun httpGet(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 25000; c.requestMethod = "GET"
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", IPTV_UA)
        c.setRequestProperty("Accept", "application/json,text/plain,*/*")
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401 || code == 403) throw ApiException("Identifiant refusé. Vérifie l'adresse, l'utilisateur et le mot de passe.")
            if (code == 404) throw ApiException("Serveur introuvable. Vérifie l'adresse de la playlist.")
            if (code !in 200..299) throw ApiException("Le serveur a répondu $code.")
            if (body.isBlank()) throw ApiException("Le serveur a répondu vide.")
            if (body.trimStart().startsWith("<")) throw ApiException("Le serveur n'a pas renvoyé le catalogue.")
            return body
        } catch (e: ApiException) {
            throw e
        } catch (_: java.net.SocketTimeoutException) {
            throw ApiException("Le serveur ne répond pas. Réessaie dans un moment.")
        } catch (_: java.net.UnknownHostException) {
            throw ApiException("Adresse du serveur introuvable. Vérifie l'URL ou le Wi-Fi.")
        } catch (e: Exception) {
            throw ApiException(e.message ?: "Connexion impossible.")
        } finally {
            c.disconnect()
        }
    }
    private fun cacheName(cfg: Cfg, tag: String) =
        "xt_" + (cfg.host + "|" + cfg.user + "|" + tag).hashCode() + ".json"
    // Récupère une réponse de l'API, depuis le cache disque si récent (sauf refresh)
    private fun api(ctx: Context, cfg: Cfg, action: String, extra: String = "", refresh: Boolean): String {
        val f = File(ctx.cacheDir, cacheName(cfg, action + extra))
        if (!refresh && f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE_MS) {
            try { return f.readText() } catch (_: Exception) {}
        }
        val data = httpGet("${cfg.host}/player_api.php?username=${enc(cfg.user)}&password=${enc(cfg.pass)}&action=$action$extra")
        try { f.writeText(data) } catch (_: Exception) {}
        return data
    }

    fun loadLive(ctx: Context, cfg: Cfg, refresh: Boolean): Pair<List<Cat>, List<Ch>> {
        val cm = HashMap<String, String>()
        val cats = JSONArray(api(ctx, cfg, "get_live_categories", refresh = refresh))
        for (i in 0 until cats.length()) {
            val o = cats.getJSONObject(i); cm[o.optString("category_id")] = o.optString("category_name")
        }
        val arr = JSONArray(api(ctx, cfg, "get_live_streams", refresh = refresh))
        val list = ArrayList<Ch>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val id = o.optString("stream_id")
            list.add(Ch(o.optString("name"), o.optString("stream_icon"),
                cm[o.optString("category_id")] ?: "Autres",
                "${cfg.host}/live/${enc(cfg.user)}/${enc(cfg.pass)}/$id.${cfg.ext}", streamId = id,
                epgId = o.optString("epg_channel_id")))
        }
        return cats(cm) to list
    }
    fun loadVod(ctx: Context, cfg: Cfg, refresh: Boolean): Pair<List<Cat>, List<Ch>> {
        val cm = HashMap<String, String>()
        val cats = JSONArray(api(ctx, cfg, "get_vod_categories", refresh = refresh))
        for (i in 0 until cats.length()) {
            val o = cats.getJSONObject(i); cm[o.optString("category_id")] = o.optString("category_name")
        }
        val arr = JSONArray(api(ctx, cfg, "get_vod_streams", refresh = refresh))
        val list = ArrayList<Ch>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val id = o.optString("stream_id")
            val cont = o.optString("container_extension", "mp4")
            list.add(Ch(o.optString("name"), o.optString("stream_icon"),
                cm[o.optString("category_id")] ?: "Autres",
                "${cfg.host}/movie/${enc(cfg.user)}/${enc(cfg.pass)}/$id.$cont", streamId = id,
                rating = o.optString("rating", "")))
        }
        return cats(cm) to list
    }
    fun loadSeries(ctx: Context, cfg: Cfg, refresh: Boolean): Pair<List<Cat>, List<Ch>> {
        val cm = HashMap<String, String>()
        val cats = JSONArray(api(ctx, cfg, "get_series_categories", refresh = refresh))
        for (i in 0 until cats.length()) {
            val o = cats.getJSONObject(i); cm[o.optString("category_id")] = o.optString("category_name")
        }
        val arr = JSONArray(api(ctx, cfg, "get_series", refresh = refresh))
        val list = ArrayList<Ch>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(Ch(o.optString("name"), o.optString("cover"),
                cm[o.optString("category_id")] ?: "Autres", null, o.optString("series_id"),
                rating = o.optString("rating", "")))
        }
        return cats(cm) to list
    }
    // Chargement paresseux : la liste des catégories, sans charger les titres
    fun categoryList(ctx: Context, cfg: Cfg, section: String, refresh: Boolean): List<Cat> {
        val action = if (section == "series") "get_series_categories" else "get_vod_categories"
        val arr = JSONArray(api(ctx, cfg, action, refresh = refresh))
        val out = ArrayList<Cat>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("category_id"); val name = o.optString("category_name")
            if (id.isNotBlank() && name.isNotBlank()) out.add(Cat(id, name))
        }
        return out.sortedBy { it.name.lowercase() }
    }
    // Les titres d'une seule catégorie (à la demande)
    fun streamsFor(ctx: Context, cfg: Cfg, section: String, cat: Cat, refresh: Boolean): List<Ch> {
        val action = if (section == "series") "get_series" else "get_vod_streams"
        val extra = "&category_id=" + enc(cat.id)
        val arr = JSONArray(api(ctx, cfg, action, extra, refresh))
        val list = ArrayList<Ch>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (section == "series") {
                list.add(Ch(o.optString("name"), o.optString("cover"), cat.name, null, o.optString("series_id"), rating = o.optString("rating", "")))
            } else {
                val id = o.optString("stream_id"); val cont = o.optString("container_extension", "mp4")
                list.add(Ch(o.optString("name"), o.optString("stream_icon"), cat.name,
                    "${cfg.host}/movie/${enc(cfg.user)}/${enc(cfg.pass)}/$id.$cont", streamId = id, rating = o.optString("rating", "")))
            }
        }
        return list
    }
    fun seriesInfo(cfg: Cfg, seriesId: String, name: String, fallbackRating: String = ""): SeriesData {
        val root = org.json.JSONObject(httpGet("${cfg.host}/player_api.php?username=${enc(cfg.user)}&password=${enc(cfg.pass)}&action=get_series_info&series_id=$seriesId"))
        val info = root.optJSONObject("info") ?: org.json.JSONObject()
        val epsObj = root.optJSONObject("episodes") ?: org.json.JSONObject()
        val seasons = epsObj.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }
        val map = LinkedHashMap<String, List<Ch>>()
        for (se in seasons) {
            val a = epsObj.optJSONArray(se) ?: continue
            val list = ArrayList<Ch>()
            for (i in 0 until a.length()) {
                val e = a.getJSONObject(i); val id = e.optString("id")
                val cont = e.optString("container_extension", "mp4")
                val num = e.optString("episode_num")
                val eInfo = e.optJSONObject("info")
                val title = e.optString("title").ifBlank { eInfo?.optString("name") ?: "" }
                val still = eInfo?.optString("movie_image", "") ?: ""
                list.add(Ch("E$num · $title", still, "Saison $se",
                    "${cfg.host}/series/${enc(cfg.user)}/${enc(cfg.pass)}/$id.$cont"))
            }
            map[se] = list
        }
        return SeriesData(
            name,
            info.optString("plot", info.optString("description", "")),
            info.optString("rating", fallbackRating),
            info.optString("genre", ""),
            info.optString("cover", info.optString("cover_big", "")),
            info.optString("releaseDate", info.optString("releasedate", "")),
            info.optString("cast", info.optString("actors", "")),
            seasons, map
        )
    }
    private fun cats(cm: Map<String, String>): List<Cat> =
        listOf(Cat("", "Tous")) + cm.entries.map { Cat(it.key, it.value) }.sortedBy { it.name }

    fun vodInfo(cfg: Cfg, vodId: String): VodInfo {
        val o = org.json.JSONObject(httpGet("${cfg.host}/player_api.php?username=${enc(cfg.user)}&password=${enc(cfg.pass)}&action=get_vod_info&vod_id=$vodId"))
        val i = o.optJSONObject("info") ?: org.json.JSONObject()
        return VodInfo(
            i.optString("plot", i.optString("description", "")),
            i.optString("rating", ""),
            i.optString("genre", ""),
            i.optString("duration", ""),
            i.optString("director", ""),
            i.optString("cast", i.optString("actors", "")),
            i.optString("movie_image", i.optString("cover_big", "")),
            i.optString("youtube_trailer", "")
        )
    }

    fun shortEpg(cfg: Cfg, streamId: String): Pair<String?, String?> {
        return try {
            val o = org.json.JSONObject(httpGet("${cfg.host}/player_api.php?username=${enc(cfg.user)}&password=${enc(cfg.pass)}&action=get_short_epg&stream_id=$streamId&limit=2"))
            val arr = o.optJSONArray("epg_listings") ?: return null to null
            fun dec(idx: Int): String? {
                if (idx >= arr.length()) return null
                val t = arr.getJSONObject(idx).optString("title", "")
                return try { String(Base64.decode(t, Base64.DEFAULT)).trim().ifEmpty { null } } catch (e: Exception) { t.ifEmpty { null } }
            }
            dec(0) to dec(1)
        } catch (e: Exception) { null to null }
    }
}

/* ---------------- Stalker Portal (MAC) ---------------- */
object Stalker {
    private data class Tok(val ep: String, val token: String, val at: Long)
    private val cache = HashMap<String, Tok>()
    private fun key(cfg: Cfg) = cfg.host + "|" + cfg.mac
    private fun base(host: String): String {
        var h = host.trim().trimEnd('/')
        if (!h.startsWith("http")) h = "http://$h"
        // retire un éventuel /c ou /portal.php final pour retrouver la racine
        h = h.removeSuffix("/portal.php").removeSuffix("/c").trimEnd('/')
        return h
    }
    private fun endpoints(host: String): List<String> {
        val b = base(host)
        return listOf("$b/portal.php", "$b/server/load.php", "$b/stalker_portal/server/load.php", "$b/c/portal.php")
    }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }
    private fun sha256(s: String) = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
    private fun md5(s: String) = hex(MessageDigest.getInstance("MD5").digest(s.toByteArray()))
    private fun serial(mac: String) = md5(mac).substring(0, 13)
    private fun deviceId(mac: String) = sha256(mac.uppercase())

    private fun req(ep: String, cfg: Cfg, token: String?, query: String): String {
        val c = URL("$ep?$query").openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 25000; c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG250 stbapp ver: 2 rev: 369 Safari/533.3")
        c.setRequestProperty("X-User-Agent", "Model: MAG250; Link: WiFi")
        c.setRequestProperty("Cookie", "mac=${cfg.mac}; stb_lang=fr; timezone=Europe/Paris")
        c.setRequestProperty("Referer", base(cfg.host) + "/c/")
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        c.inputStream.bufferedReader().use { return it.readText() }
    }
    // Profil MAG complet (SN + device_id + signature) — améliore la compatibilité des portails exigeants
    private fun getProfile(ep: String, cfg: Cfg, token: String) {
        val mac = cfg.mac.uppercase()
        val sn = serial(mac)
        val dev = deviceId(mac)
        val sig = sha256(sn + mac)
        val metrics = URLEncoder.encode("{\"mac\":\"$mac\",\"sn\":\"$sn\",\"model\":\"MAG250\",\"type\":\"STB\",\"uid\":\"$dev\",\"random\":\"\"}", "UTF-8")
        val q = "type=stb&action=get_profile&hd=1&ver=ImageDescription:%200.2.18-r23;%20ImageDate:%20Wed%20Aug%2029;%20PORTAL%20version:%205.6.2;%20API%20Version:%20JS%20API%20version:%20343;%20STB%20API%20version:%20146;%20Player%20Engine%20version:%200x58c" +
            "&num_banks=2&sn=$sn&stb_type=MAG250&client_type=STB&image_version=218&video_out=hdmi" +
            "&device_id=$dev&device_id2=$dev&signature=$sig&auth_second_step=0&hw_version=1.7-BD-00" +
            "&not_valid_token=0&metrics=$metrics&hw_version_2=${sha256(mac).lowercase()}&api_signature=262&prehash=0&JsHttpRequest=1-xml"
        try { req(ep, cfg, token, q) } catch (_: Exception) {}
    }
    private fun handshake(cfg: Cfg): Tok {
        for (ep in endpoints(cfg.host)) {
            try {
                val r = req(ep, cfg, null, "type=stb&action=handshake&token=&prehash=0&JsHttpRequest=1-xml")
                val tok = org.json.JSONObject(r).optJSONObject("js")?.optString("token", "") ?: ""
                if (tok.isNotBlank()) {
                    getProfile(ep, cfg, tok)
                    return Tok(ep, tok, System.currentTimeMillis())
                }
            } catch (_: Exception) {}
        }
        throw Exception("Stalker : handshake échoué (portail ou MAC invalide)")
    }
    private fun auth(cfg: Cfg, force: Boolean = false): Tok {
        val k = key(cfg); val c = cache[k]
        if (!force && c != null && System.currentTimeMillis() - c.at < 3 * 60 * 1000L) return c
        val t = handshake(cfg); cache[k] = t; return t
    }
    // Requête de catalogue avec cache disque (pas d'appel réseau si le cache est frais)
    private const val CAT_TTL = 24 * 60 * 60 * 1000L // 24 h
    private fun cachedReq(ctx: Context, cfg: Cfg, query: String, ttl: Long = CAT_TTL): String {
        val f = File(ctx.cacheDir, "stk_" + (cfg.host + "|" + cfg.mac + "|" + query).hashCode() + ".json")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < ttl) {
            try { return f.readText() } catch (_: Exception) {}
        }
        val t = auth(cfg)
        val data = req(t.ep, cfg, t.token, query)
        try { f.writeText(data) } catch (_: Exception) {}
        return data
    }
    private fun parseGenres(json: String): HashMap<String, String> {
        val gm = HashMap<String, String>()
        try {
            val jsG = org.json.JSONObject(json).opt("js")
            val ga = when (jsG) { is JSONArray -> jsG; is org.json.JSONObject -> jsG.optJSONArray("data"); else -> null }
            if (ga != null) for (i in 0 until ga.length()) {
                val o = ga.getJSONObject(i); gm[o.optString("id")] = o.optString("title").ifBlank { o.optString("name") }
            }
        } catch (_: Exception) {}
        return gm
    }

    fun loadLive(ctx: Context, cfg: Cfg): Pair<List<Cat>, List<Ch>> {
        val gm = parseGenres(cachedReq(ctx, cfg, "type=itv&action=get_genres&JsHttpRequest=1-xml"))
        val list = ArrayList<Ch>()
        val data = org.json.JSONObject(cachedReq(ctx, cfg, "type=itv&action=get_all_channels&JsHttpRequest=1-xml"))
            .optJSONObject("js")?.optJSONArray("data") ?: JSONArray()
        for (i in 0 until data.length()) {
            val o = data.getJSONObject(i)
            val id = o.optString("id"); val cmd = o.optString("cmd")
            val genre = gm[o.optString("tv_genre_id")] ?: "Autres"
            var logo = o.optString("logo")
            if (logo.isNotBlank() && !logo.startsWith("http")) logo = base(cfg.host) + "/stalker_portal/misc/logos/320/" + logo
            list.add(Ch(o.optString("name"), logo, genre, "stalker://${cfg.host}#$id", cmd = cmd))
        }
        return emptyList<Cat>() to list
    }
    fun clearCache(ctx: Context) {
        try { ctx.cacheDir.listFiles()?.forEach { if (it.name.startsWith("stk_")) it.delete() } } catch (_: Exception) {}
    }
    fun createLink(cfg: Cfg, cmd: String, type: String = "itv"): String {
        if (cmd.isBlank()) return ""
        fun ask(t: Tok): String {
            val r = req(t.ep, cfg, t.token, "type=$type&action=create_link&cmd=" + URLEncoder.encode(cmd, "UTF-8") + "&JsHttpRequest=1-xml")
            return org.json.JSONObject(r).optJSONObject("js")?.optString("cmd", "") ?: ""
        }
        var out = try { ask(auth(cfg)) } catch (_: Exception) { "" }
        if (out.isBlank()) out = try { ask(auth(cfg, force = true)) } catch (_: Exception) { "" }
        // souvent préfixé par "ffmpeg " / "auto " + parfois un id en tête
        out = out.removePrefix("ffmpeg ").removePrefix("auto ").trim()
        // certains renvoient "<id> http://..." : on garde le segment http
        if (out.contains(" ")) out.split(" ").lastOrNull { it.startsWith("http") }?.let { out = it }
        return out
    }

    // Saisons + épisodes d'une série Stalker
    fun seriesInfo(ctx: Context, cfg: Cfg, seriesId: String, name: String, cover: String): SeriesData {
        val id = seriesId.removePrefix("stk:")
        val map = LinkedHashMap<String, List<Ch>>()
        val order = ArrayList<String>()
        var p = 1
        while (p <= 30) {
            val js = try {
                org.json.JSONObject(cachedReq(ctx, cfg, "type=series&action=get_ordered_list&movie_id=$id&category=0&p=$p&JsHttpRequest=1-xml")).optJSONObject("js")
            } catch (_: Exception) { null } ?: break
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break
            for (i in 0 until data.length()) {
                val o = data.getJSONObject(i)
                val cmd = o.optString("cmd")
                var still = o.optString("screenshot_uri")
                if (still.isNotBlank() && !still.startsWith("http")) still = base(cfg.host) + still
                val seriesArr = o.optJSONArray("series")
                if (seriesArr != null && seriesArr.length() > 0) {
                    val label = "Saison ${order.size + 1}"
                    val eps = ArrayList<Ch>()
                    for (j in 0 until seriesArr.length()) {
                        val n = seriesArr.optInt(j, j + 1)
                        eps.add(Ch("E$n", still, label, "stalkerseries://${cfg.host}#$id#ep=$n", cmd = cmd))
                    }
                    map[label] = eps; order.add(label)
                } else {
                    val label = "Épisodes"
                    val cur = (map[label]?.toMutableList() ?: ArrayList())
                    cur.add(Ch(o.optString("name").ifBlank { "Épisode ${cur.size + 1}" }, still, label, "stalkerseries://${cfg.host}#$id#c${cur.size}", cmd = cmd))
                    map[label] = cur; if (label !in order) order.add(label)
                }
            }
            val per = js.optInt("max_page_items", 14).coerceAtLeast(1)
            if (data.length() < per) break
            p++
        }
        return SeriesData(name, "", "", "", cover, "", "", order, map)
    }

    fun createLinkSeries(cfg: Cfg, cmd: String, episode: String): String {
        if (cmd.isBlank()) return ""
        fun ask(t: Tok): String {
            val r = req(t.ep, cfg, t.token, "type=vod&action=create_link&cmd=" + URLEncoder.encode(cmd, "UTF-8") + "&series=$episode&JsHttpRequest=1-xml")
            return org.json.JSONObject(r).optJSONObject("js")?.optString("cmd", "") ?: ""
        }
        var out = try { ask(auth(cfg)) } catch (_: Exception) { "" }
        if (out.isBlank()) out = try { ask(auth(cfg, force = true)) } catch (_: Exception) { "" }
        out = out.removePrefix("ffmpeg ").removePrefix("auto ").trim()
        if (out.contains(" ")) out.split(" ").lastOrNull { it.startsWith("http") }?.let { out = it }
        return out
    }

    // ---- Chargement à la demande par catégorie (hybride) ----
    fun categories(ctx: Context, cfg: Cfg, type: String): List<Pair<String, String>> {
        return parseGenres(cachedReq(ctx, cfg, "type=$type&action=get_categories&JsHttpRequest=1-xml"))
            .entries.map { it.key to it.value }.sortedBy { it.second.lowercase() }
    }
    private fun loadCat(ctx: Context, cfg: Cfg, type: String, catId: String, catTitle: String, onProgress: (List<Ch>) -> Unit): List<Ch> {
        val list = ArrayList<Ch>()
        var p = 1; var total = Int.MAX_VALUE; var per = 14
        while (list.size < 2000 && p <= 80) {
            val js = try {
                org.json.JSONObject(cachedReq(ctx, cfg, "type=$type&action=get_ordered_list&category=$catId&p=$p&JsHttpRequest=1-xml")).optJSONObject("js")
            } catch (_: Exception) { null } ?: break
            total = js.optInt("total_items", list.size)
            per = js.optInt("max_page_items", 14).coerceAtLeast(1)
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break
            for (i in 0 until data.length()) {
                val o = data.getJSONObject(i)
                val id = o.optString("id"); val cmd = o.optString("cmd")
                var logo = o.optString("screenshot_uri").ifBlank { o.optString("cover").ifBlank { o.optString("pic") } }
                if (logo.isNotBlank() && !logo.startsWith("http")) logo = base(cfg.host) + logo
                val rating = o.optString("rating_imdb").ifBlank { o.optString("rating") }
                if (type == "series")
                    list.add(Ch(o.optString("name"), logo, catTitle, null, seriesId = "stk:$id", rating = rating))
                else
                    list.add(Ch(o.optString("name"), logo, catTitle, "stalkervod://${cfg.host}#$id", cmd = cmd, rating = rating))
            }
            onProgress(list.toList())
            if (list.size >= total || data.length() < per) break
            p++
        }
        return list
    }
    fun loadVodCategory(ctx: Context, cfg: Cfg, catId: String, catTitle: String, onProgress: (List<Ch>) -> Unit = {}) = loadCat(ctx, cfg, "vod", catId, catTitle, onProgress)
    fun loadSeriesCategory(ctx: Context, cfg: Cfg, catId: String, catTitle: String, onProgress: (List<Ch>) -> Unit = {}) = loadCat(ctx, cfg, "series", catId, catTitle, onProgress)

    // Télécharge et met en cache tout le catalogue (à l'ajout de la playlist)
    fun prefetchAll(ctx: Context, cfg: Cfg, onProgress: (String) -> Unit) {
        onProgress("Chaînes en direct…")
        try { loadLive(ctx, cfg) } catch (_: Exception) {}
        listOf("vod" to "Films", "series" to "Séries").forEach { (type, label) ->
            val cats = try { categories(ctx, cfg, type) } catch (_: Exception) { emptyList() }
            cats.forEachIndexed { i, (cid, title) ->
                onProgress("$label : ${i + 1}/${cats.size}")
                try { loadCat(ctx, cfg, type, cid, title) {} } catch (_: Exception) {}
            }
        }
        onProgress("Terminé")
    }
}

/* ---------------- Guide EPG complet (XMLTV, en cache) ---------------- */
object EpgStore {
    data class Prog(val start: Long, val stop: Long, val title: String)
    private val loaded = HashMap<Int, Map<String, List<Prog>>>()
    private val busy = HashSet<Int>()

    fun isLoaded(src: Int) = loaded.containsKey(src)

    fun nowNext(src: Int, epgId: String): Pair<String?, String?> {
        if (epgId.isBlank()) return null to null
        val list = loaded[src]?.get(epgId) ?: return null to null
        val now = System.currentTimeMillis()
        var cur: Prog? = null
        var nxt: Prog? = null
        for (p in list) {
            if (p.start <= now && now < p.stop) cur = p
            else if (p.start >= now && (nxt == null || p.start < nxt.start)) nxt = p
        }
        return cur?.title to nxt?.title
    }

    suspend fun ensure(ctx: Context, cfg: Cfg, src: Int, force: Boolean) {
        if (!force && loaded.containsKey(src)) return
        synchronized(busy) { if (src in busy) return; busy.add(src) }
        try {
            val f = File(ctx.cacheDir, "epg_" + (cfg.host + "|" + cfg.user).hashCode() + ".xml")
            val stale = force || !f.exists() || System.currentTimeMillis() - f.lastModified() > 24L * 3600 * 1000
            if (stale) {
                try {
                    val u = cfg.host + "/xmltv.php?username=" + URLEncoder.encode(cfg.user, "UTF-8") +
                        "&password=" + URLEncoder.encode(cfg.pass, "UTF-8")
                    val c = URL(u).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 60000
                    c.inputStream.use { input -> f.outputStream().use { out -> input.copyTo(out) } }
                } catch (_: Exception) {}
            }
            if (f.exists()) loaded[src] = parse(f)
        } catch (_: Exception) {
        } finally {
            synchronized(busy) { busy.remove(src) }
        }
    }

    fun clear() { loaded.clear() }

    private fun parse(f: File): Map<String, List<Prog>> {
        val map = HashMap<String, MutableList<Prog>>()
        val now = System.currentTimeMillis()
        val lo = now - 3L * 3600 * 1000
        val hi = now + 30L * 3600 * 1000
        try {
            val p = android.util.Xml.newPullParser()
            f.inputStream().use { ins ->
                p.setInput(ins, null)
                var ch: String? = null
                var st = 0L; var sp = 0L
                var inTitle = false
                val title = StringBuilder()
                var ev = p.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                            "programme" -> {
                                ch = p.getAttributeValue(null, "channel")
                                st = parseTime(p.getAttributeValue(null, "start"))
                                sp = parseTime(p.getAttributeValue(null, "stop"))
                                title.setLength(0)
                            }
                            "title" -> inTitle = true
                        }
                        org.xmlpull.v1.XmlPullParser.TEXT -> if (inTitle) title.append(p.text)
                        org.xmlpull.v1.XmlPullParser.END_TAG -> when (p.name) {
                            "title" -> inTitle = false
                            "programme" -> {
                                val id = ch
                                if (id != null && sp > lo && st < hi) {
                                    map.getOrPut(id) { ArrayList() }.add(Prog(st, sp, title.toString().trim()))
                                }
                            }
                        }
                    }
                    ev = p.next()
                }
            }
        } catch (_: Exception) {}
        return map
    }

    private fun parseTime(s: String?): Long {
        if (s == null || s.length < 14) return 0
        return try {
            java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US).parse(s.trim())?.time ?: 0
        } catch (_: Exception) {
            try { java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).parse(s.substring(0, 14))?.time ?: 0 }
            catch (_: Exception) { 0 }
        }
    }
}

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

/* ---------------- Activity ---------------- */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF22E5FF),
                    onPrimary = Color(0xFF05080F),
                    secondary = Color(0xFFFF3D8B),
                    tertiary = Color(0xFFF5F547),
                    background = Color(0xFF07080F),
                    surface = Color(0xFF0E1320)
                )
            ) { App() }
        }
    }
}

/* ---------------- UI ---------------- */
@Composable
fun App() {
    val ctx = LocalContextSafe()
    var sources by remember { mutableStateOf(loadSources(ctx)) }
    var screen by remember { mutableStateOf(if (sources.isEmpty()) "setup" else "main") }
    when (screen) {
        "setup" -> SetupScreen(
            canCancel = sources.isNotEmpty(),
            onAdded = { cfg -> val ns = sources + cfg; saveSources(ctx, ns); sources = ns; screen = "main" },
            onCancel = { screen = "main" }
        )
        "sources" -> SourcesScreen(
            sources = sources,
            onAdd = { screen = "setup" },
            onDelete = { idx ->
                val ns = sources.toMutableList().also { it.removeAt(idx) }
                saveSources(ctx, ns); sources = ns
                if (ns.isEmpty()) screen = "setup"
            },
            onRename = { idx, newName ->
                val ns = sources.toMutableList()
                ns[idx] = ns[idx].copy(name = newName)
                saveSources(ctx, ns); sources = ns
            },
            onBack = { screen = "main" }
        )
        else -> MainScreen(sources) { screen = "sources" }
    }
}

@Composable
fun LocalContextSafe(): Context = androidx.compose.ui.platform.LocalContext.current

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

@Composable
fun SetupScreen(canCancel: Boolean, onAdded: (Cfg) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContextSafe()
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("http://") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var ext by remember { mutableStateOf("m3u8") }
    var kind by remember { mutableStateOf("xtream") }
    var mac by remember { mutableStateOf("00:1A:79:") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Text(if (canCancel) "Ajouter une playlist" else "Mon lecteur IPTV", color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(16.dp))
        Row {
            FilterChip(kind == "xtream", { kind = "xtream" }, { Text("Xtream Codes") })
            Spacer(Modifier.width(8.dp))
            FilterChip(kind == "stalker", { kind = "stalker" }, { Text("Stalker (MAC)") })
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(name, { name = it }, label = { Text("Nom de la playlist (optionnel)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(host, { host = it },
            label = { Text(if (kind == "stalker") "URL du portail (ex: http://serveur:port/c/)" else "Hôte (ex: http://mon-serveur.com:8080)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        if (kind == "stalker") {
            OutlinedTextField(mac, { mac = it }, label = { Text("Adresse MAC (ex: 00:1A:79:xx:xx:xx)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
        } else {
            OutlinedTextField(user, { user = it }, label = { Text("Nom d'utilisateur") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions.Default, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Row {
                FilterChip(ext == "m3u8", { ext = "m3u8" }, { Text("HLS (.m3u8)") })
                Spacer(Modifier.width(8.dp))
                FilterChip(ext == "ts", { ext = "ts" }, { Text("MPEG-TS (.ts)") })
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                loading = true; error = ""
                if (kind == "stalker") {
                    if (host.isBlank() || mac.isBlank()) { error = "Indique le portail et la MAC."; loading = false; return@Button }
                    val c = Cfg(host.trim().trimEnd('/'), "", "", "ts", name.trim(), kind = "stalker", mac = mac.trim().uppercase())
                    scope.launch {
                        try {
                            val (_, chs) = withContext(Dispatchers.IO) { Stalker.loadLive(ctx, c) }
                            if (chs.isEmpty()) { error = "Connecté, mais aucune chaîne reçue."; loading = false; return@launch }
                            // Préchargement complet du catalogue (mise en cache)
                            withContext(Dispatchers.IO) { Stalker.prefetchAll(ctx, c) { msg -> scope.launch(Dispatchers.Main) { progress = msg } } }
                            onAdded(c)
                        } catch (e: Exception) { error = "Échec : ${e.message ?: e}" } finally { loading = false; progress = "" }
                    }
                } else {
                    if (host.isBlank() || user.isBlank() || pass.isBlank()) { error = "Remplis tous les champs."; loading = false; return@Button }
                    val c = Cfg(host.trim().trimEnd('/'), user.trim(), pass.trim(), ext, name.trim())
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                Api.loadLive(ctx, c, refresh = true)
                                scope.launch(Dispatchers.Main) { progress = "Films…" }
                                try { Api.loadVod(ctx, c, refresh = true) } catch (_: Exception) {}
                                scope.launch(Dispatchers.Main) { progress = "Séries…" }
                                try { Api.loadSeries(ctx, c, refresh = true) } catch (_: Exception) {}
                            }
                            onAdded(c)
                        } catch (e: Exception) { error = "Échec : ${e.message ?: e}" } finally { loading = false; progress = "" }
                    }
                }
            },
            enabled = !loading, modifier = Modifier.fillMaxWidth()
        ) { Text(if (loading) (if (progress.isNotBlank()) "Téléchargement… $progress" else "Connexion…") else "Valider la playlist") }
        if (loading) { Spacer(Modifier.height(8.dp)); Text("Le catalogue est téléchargé et mis en cache (ça peut prendre quelques minutes).", color = Color(0xFF8B98A9), fontSize = 12.sp) }
        if (canCancel) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Annuler") }
        }
        if (error.isNotEmpty()) { Spacer(Modifier.height(12.dp)); Text(error, color = Color(0xFFF85149)) }
    }
}

@Composable
fun SourcesScreen(sources: List<Cfg>, onAdd: () -> Unit, onDelete: (Int) -> Unit, onRename: (Int, String) -> Unit, onBack: () -> Unit) {
    var renameIdx by remember { mutableStateOf(-1) }
    var renameText by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("← Retour", color = Color(0xFF22E5FF)) }
        Text("Mes playlists", color = Color.White, fontSize = 22.sp)
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(sources.size) { idx ->
                val s = sources[idx]
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(srcColor(idx)))
                            Spacer(Modifier.width(8.dp))
                            Text(s.name.ifEmpty { "Source ${idx + 1}" }, color = Color.White, fontSize = 16.sp)
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x1AFFFFFF)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                                Text(if (s.kind == "stalker") "Stalker" else "Xtream", color = Color(0xFF9DB7FF), fontSize = 10.sp)
                            }
                        }
                        Text(s.host, color = Color(0xFF8B98A9), fontSize = 12.sp, maxLines = 1)
                    }
                    TextButton(onClick = { renameIdx = idx; renameText = s.name }) { Text("Renommer", color = Color(0xFF22E5FF)) }
                    TextButton(onClick = { onDelete(idx) }) { Text("Supprimer", color = Color(0xFFF85149)) }
                }
                Divider(color = Color(0x11FFFFFF))
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("➕ Ajouter une playlist") }
    }
    if (renameIdx >= 0) {
        AlertDialog(
            onDismissRequest = { renameIdx = -1 },
            containerColor = Color(0xFF0E1320),
            title = { Text("Renommer la playlist", color = Color.White) },
            text = {
                OutlinedTextField(renameText, { renameText = it }, singleLine = true,
                    label = { Text("Alias") }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { PillButton("Enregistrer", filled = true) { onRename(renameIdx, renameText.trim()); renameIdx = -1 } },
            dismissButton = { PillButton("Annuler") { renameIdx = -1 } }
        )
    }
}

@Composable
fun MainScreen(sources: List<Cfg>, onManageSources: () -> Unit) {
    val ctx = LocalContextSafe()
    val scope = rememberCoroutineScope()
    val memCache = remember { mutableStateMapOf<String, List<Ch>>() }
    var section by remember { mutableStateOf("home") }
    var items by remember { mutableStateOf(listOf<Ch>()) }
    var selCat by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf<Ch?>(null) }
    var vodInfo by remember { mutableStateOf<Ch?>(null) }
    var seriesData by remember { mutableStateOf<SeriesData?>(null) }
    var seriesLoading by remember { mutableStateOf(false) }
    var playQueue by remember { mutableStateOf<List<Ch>?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var previewCh by remember { mutableStateOf<Ch?>(null) }
    var previewGroup by remember { mutableStateOf<List<Ch>?>(null) }
    var srcFilter by remember { mutableStateOf(-1) } // -1 = toutes les playlists
    var loadGen by remember { mutableIntStateOf(0) }
    // Stalker VOD/séries : catégories connues (idx source -> liste (catId,titre)) + catégories déjà chargées
    var stalkerCatList by remember { mutableStateOf<Map<Int, List<Pair<String, String>>>>(emptyMap()) }
    var loadedStalkerCats by remember { mutableStateOf<Set<String>>(emptySet()) }
    var xtreamCats by remember { mutableStateOf<Map<Int, List<Cat>>>(emptyMap()) }
    var loadedXtream by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showCatSettings by remember { mutableStateOf(false) }
    var hiddenCats by remember(section) { mutableStateOf(loadHidden(ctx, section)) }
    var favCats by remember(section) { mutableStateOf(loadFavCats(ctx, section)) }
    var catOrder by remember(section) { mutableStateOf(loadCatOrder(ctx, section)) }
    var favCh by remember { mutableStateOf(loadFavCh(ctx)) }
    var qualityList by remember { mutableStateOf<List<Ch>?>(null) }
    var vodGroup by remember { mutableStateOf<List<Ch>?>(null) }
    var showFavOnly by remember { mutableStateOf(false) }
    var recentsVer by remember { mutableIntStateOf(0) }
    var epgReady by remember { mutableIntStateOf(0) }

    fun srcOf(ch: Ch): Cfg = sources.getOrElse(ch.srcIdx) { sources.first() }
    // Résout l'URL jouable (Stalker : create_link ; Xtream : URL directe)
    fun urlFor(c: Ch): String? {
        val s = srcOf(c)
        val u = c.url ?: return null
        if (s.kind != "stalker") return u
        return when {
            u.startsWith("stalkerseries://") -> {
                val ep = Regex("#ep=(\\d+)").find(u)?.groupValues?.getOrNull(1)
                if (ep != null) Stalker.createLinkSeries(s, c.cmd, ep) else Stalker.createLink(s, c.cmd, "vod")
            }
            u.startsWith("stalkervod://") -> Stalker.createLink(s, c.cmd, "vod")
            u.startsWith("stalker://") -> Stalker.createLink(s, c.cmd, "itv")
            else -> u
        }
    }

    fun loadSection(sec: String, forceRefresh: Boolean = false) {
        seriesData = null; selCat = ""; search = ""; previewCh = null
        stalkerCatList = emptyMap(); loadedStalkerCats = emptySet()
        xtreamCats = emptyMap(); loadedXtream = emptySet()
        if (forceRefresh && sources.any { it.kind == "stalker" }) Stalker.clearCache(ctx)
        val dataSec = if (sec == "home") "vod" else sec   // Accueil s'appuie sur les films
        val lazySection = dataSec == "vod" || dataSec == "series"   // films/séries chargés par catégorie
        val cached = memCache[sec]
        if (cached != null && !forceRefresh && !lazySection) { items = cached; loading = false; return }
        loadGen++
        val gen = loadGen
        loading = true
        items = emptyList()
        scope.launch {
            val res = arrayOfNulls<List<Ch>>(sources.size)
            var shown = false
            fun rebuild(): List<Ch> { val acc = ArrayList<Ch>(); res.forEach { it?.let { l -> acc.addAll(l) } }; return acc }
            fun clearLoad() { if (!shown) { loading = false; shown = true } }
            val jobs = sources.mapIndexed { idx, src ->
                launch {
                    val sname = src.name.ifEmpty { "Source ${idx + 1}" }
                    fun tag(l: List<Ch>) = l.map { it.copy(srcIdx = idx, sourceName = sname) }
                    if (src.kind == "stalker" && (dataSec == "vod" || dataSec == "series")) {
                        // Hybride : catégories tout de suite, puis préchargement des 3 premières
                        val cats = withContext(Dispatchers.IO) { try { Stalker.categories(ctx, src, dataSec) } catch (_: Exception) { emptyList() } }
                        if (gen != loadGen) return@launch
                        stalkerCatList = stalkerCatList + (idx to cats)
                        res[idx] = emptyList(); items = rebuild(); clearLoad()
                        val acc = ArrayList<Ch>()
                        for ((cid, ctitle) in cats.take(3)) {
                            if (gen != loadGen) return@launch
                            val catList = withContext(Dispatchers.IO) {
                                try {
                                    val prog: (List<Ch>) -> Unit = { partial -> scope.launch(Dispatchers.Main) { if (gen == loadGen) { res[idx] = tag(acc + partial); items = rebuild(); clearLoad() } } }
                                    if (dataSec == "vod") Stalker.loadVodCategory(ctx, src, cid, ctitle, prog) else Stalker.loadSeriesCategory(ctx, src, cid, ctitle, prog)
                                } catch (_: Exception) { emptyList() }
                            }
                            acc.addAll(catList)
                            if (gen == loadGen) { res[idx] = tag(acc); items = rebuild() }
                            loadedStalkerCats = loadedStalkerCats + "$idx|$cid"
                        }
                    } else if (src.kind != "stalker" && lazySection) {
                        // Xtream hybride : catégories tout de suite, puis préchargement des 3 premières
                        val cats = withContext(Dispatchers.IO) { try { Api.categoryList(ctx, src, dataSec, forceRefresh) } catch (_: Exception) { emptyList() } }
                        if (gen != loadGen) return@launch
                        xtreamCats = xtreamCats + (idx to cats)
                        res[idx] = emptyList(); items = rebuild(); clearLoad()
                        val acc = ArrayList<Ch>()
                        for (cat in cats.take(3)) {
                            if (gen != loadGen) return@launch
                            val catList = withContext(Dispatchers.IO) { try { Api.streamsFor(ctx, src, dataSec, cat, forceRefresh) } catch (_: Exception) { emptyList() } }
                            acc.addAll(catList)
                            if (gen == loadGen) { res[idx] = tag(acc); items = rebuild() }
                            loadedXtream = loadedXtream + "$idx|${cat.id}"
                        }
                    } else {
                        val finalList = withContext(Dispatchers.IO) {
                            try {
                                if (src.kind == "stalker") Stalker.loadLive(ctx, src).second
                                else Api.loadLive(ctx, src, forceRefresh).second
                            } catch (_: Exception) { emptyList() }
                        }
                        if (gen == loadGen) { res[idx] = tag(finalList); items = rebuild(); clearLoad() }
                    }
                }
            }
            jobs.forEach { it.join() }
            if (gen == loadGen) { loading = false; if (!lazySection) memCache[sec] = rebuild() }
        }
    }
    // Chargement à la demande d'une catégorie Stalker (quand on la sélectionne)
    fun loadStalkerCat(title: String) {
        stalkerCatList.forEach { (idx, cats) ->
            val pair = cats.firstOrNull { it.second == title } ?: return@forEach
            val key = "$idx|${pair.first}"
            if (key in loadedStalkerCats) return@forEach
            loadedStalkerCats = loadedStalkerCats + key
            val src = sources.getOrNull(idx) ?: return@forEach
            val sname = src.name.ifEmpty { "Source ${idx + 1}" }
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val prog: (List<Ch>) -> Unit = { raw ->
                            scope.launch(Dispatchers.Main) {
                                val have = items.mapNotNull { it.url ?: it.seriesId }.toHashSet()
                                val add = raw.filter { (it.url ?: it.seriesId) !in have }.map { it.copy(srcIdx = idx, sourceName = sname) }
                                if (add.isNotEmpty()) items = items + add
                            }
                        }
                        if (section == "vod") Stalker.loadVodCategory(ctx, src, pair.first, title, prog)
                        else Stalker.loadSeriesCategory(ctx, src, pair.first, title, prog)
                    }
                } catch (_: Exception) {}
            }
        }
    }
    // Chargement à la demande d'une catégorie Xtream (quand on la sélectionne)
    fun loadXtreamCat(title: String) {
        xtreamCats.forEach { (idx, cats) ->
            val cat = cats.firstOrNull { it.name == title } ?: return@forEach
            val key = "$idx|${cat.id}"
            if (key in loadedXtream) return@forEach
            loadedXtream = loadedXtream + key
            val src = sources.getOrNull(idx) ?: return@forEach
            if (src.kind == "stalker") return@forEach
            val sname = src.name.ifEmpty { "Source ${idx + 1}" }
            scope.launch {
                try {
                    val raw = withContext(Dispatchers.IO) { Api.streamsFor(ctx, src, section, cat, false) }
                    val have = items.mapNotNull { it.url ?: it.seriesId }.toHashSet()
                    val add = raw.filter { (it.url ?: it.seriesId) !in have }.map { it.copy(srcIdx = idx, sourceName = sname) }
                    if (add.isNotEmpty()) items = items + add
                } catch (_: Exception) {}
            }
        }
    }
    fun openPlayer(ch: Ch, queue: List<Ch>? = null, qualities: List<Ch>? = null) {
        playQueue = queue
        qualityList = qualities
        if (ch.url != null) { pushRecent(ctx, section, ch.url, ch.name); recentsVer++ }
        playing = ch
    }
    fun onItem(ch: Ch, queue: List<Ch>? = null, qualities: List<Ch>? = null) {
        when {
            ch.seriesId != null -> {
                seriesLoading = true
                scope.launch {
                    try {
                        val src = srcOf(ch)
                        seriesData = withContext(Dispatchers.IO) {
                            if (src.kind == "stalker") Stalker.seriesInfo(ctx, src, ch.seriesId!!, ch.name, ch.logo)
                            else Api.seriesInfo(src, ch.seriesId!!, ch.name, ch.rating)
                        }
                    } catch (_: Exception) { seriesData = SeriesData(ch.name, "", ch.rating, "", ch.logo, "", "", emptyList(), emptyMap()) }
                    seriesLoading = false
                }
            }
            section == "vod" -> { vodInfo = ch; vodGroup = qualities }
            else -> openPlayer(ch, queue, qualities)
        }
    }
    var pendingCat by remember { mutableStateOf("") }
    LaunchedEffect(section) { loadSection(section); if (pendingCat.isNotEmpty()) { selCat = pendingCat; pendingCat = "" } }
    LaunchedEffect(selCat, section) {
        if (selCat.isNotEmpty() && (section == "vod" || section == "series")) { loadStalkerCat(selCat); loadXtreamCat(selCat) }
    }
    LaunchedEffect(items, section) {
        if (section == "live" && items.isNotEmpty()) {
            val srcs = items.map { it.srcIdx }.distinct()
            withContext(Dispatchers.IO) {
                srcs.forEach { i -> try { EpgStore.ensure(ctx, sources.getOrElse(i) { sources.first() }, i, false) } catch (_: Exception) {} }
            }
            epgReady++
        }
    }

    if (playing != null) {
        val liveCatsForPlayer = remember(items, hiddenCats, section) {
            if (section != "live") null
            else items.filter { it.group.isNotEmpty() && it.group !in hiddenCats }
                .groupBy { it.group }
                .map { (cat, chs) -> cat to chs.groupBy { normKey(it.name) }.map { it.value[0] } }
                .sortedBy { it.first.lowercase() }
        }
        PlayerScreen(
            playing!!, resumable = (section == "vod" || section == "series"), cfg = srcOf(playing!!),
            playlist = playQueue, qualities = qualityList, liveCats = liveCatsForPlayer, favUrls = favCh,
            urlFor = { c -> urlFor(c) },
            onFav = { c -> if (c.url != null) { favCh = if (c.url in favCh) favCh - c.url else favCh + c.url; saveFavCh(ctx, favCh) } }
        ) { playing = null }
        return
    }
    if (vodInfo != null) {
        val g = vodGroup
        VodInfoScreen(vodInfo!!, srcOf(vodInfo!!), onPlay = { val c = vodInfo!!; vodInfo = null; openPlayer(c, null, g) }, onBack = { vodInfo = null })
        return
    }
    if (seriesData != null) {
        SeriesScreen(seriesData!!, onPlay = { ep, eps -> openPlayer(ep, eps) }, onBack = { seriesData = null })
        return
    }
    if (seriesLoading) {
        Box(Modifier.fillMaxSize().background(Color(0xFF07080F)), Alignment.Center) { CircularProgressIndicator() }
        return
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF07080F)).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(26.dp)).background(Color(0xFF0E1320))
                    .border(1.dp, Color(0x3322E5FF), RoundedCornerShape(26.dp)).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionBtn("⌂ Accueil", section == "home") { section = "home" }
                SectionBtn("Live TV", section == "live") { section = "live" }
                SectionBtn("Films", section == "vod") { section = "vod" }
                SectionBtn("Séries", section == "series") { section = "series" }
                SectionBtn("⚽ Foot", section == "foot") { section = "foot" }
            }
            Spacer(Modifier.width(6.dp))
            if (section != "foot" && section != "home") NavIcon("🔍") { showSearch = !showSearch; if (!showSearch) search = "" }
            NavIcon("↻") { loadSection(section, forceRefresh = true) }
            NavIcon("≡") { onManageSources() }
        }
        if (showSearch && section != "foot" && section != "home") OutlinedTextField(
            search, { search = it },
            label = { Text(if (selCat.isEmpty()) "Rechercher…" else "Rechercher dans ${catLabel(selCat)}…") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
        )

        if (loading) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }

        if (section == "foot") { FootballContent(items) { openPlayer(it) }; return@Column }

        if (section == "home") {
            val homeRecents = remember(recentsVer, items) {
                (loadRecents(ctx, "vod") + loadRecents(ctx, "series") + loadRecents(ctx, "live")).distinctBy { it.first }
            }
            val byUrl = remember(items) { items.associateBy { it.url } }
            val recentGroups = remember(homeRecents, byUrl) {
                homeRecents.map { (u, n) -> byUrl[u]?.let { listOf(it) } ?: listOf(Ch(n, "", "", u)) }
            }
            val homeReco = remember(items, homeRecents, favCh) {
                if (items.isEmpty()) emptyList()
                else {
                    val recU = homeRecents.map { it.first }.toSet()
                    val score = HashMap<String, Int>()
                    items.forEach { ch -> val u = ch.url; if (ch.group.isNotEmpty() && u != null) { if (u in favCh) score[ch.group] = (score[ch.group] ?: 0) + 3; if (u in recU) score[ch.group] = (score[ch.group] ?: 0) + 1 } }
                    if (score.isEmpty()) emptyList()
                    else items.asSequence().filter { it.group in score && (it.url == null || (it.url !in recU && it.url !in favCh)) }
                        .groupBy { normKey(it.name) }.values.sortedByDescending { score[it[0].group] ?: 0 }.take(18).toList()
                }
            }
            val byCat = remember(items, hiddenCats, favCats) {
                val m = items.filter { it.group.isNotEmpty() && it.group !in hiddenCats }.groupBy { it.group }
                m.keys.sortedWith(compareByDescending<String> { it in favCats }.thenBy { it.lowercase() })
                    .map { it to m[it]!!.groupBy { c -> normKey(c.name) }.values.toList() }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 4.dp)) {
                        Text("// MON LECTEUR", color = Color(0xFF22E5FF), fontSize = 11.sp, letterSpacing = 3.sp)
                        Text("Accueil", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (recentGroups.isNotEmpty()) item { Rail("Continuer à regarder", recentGroups, null) { g -> openPlayer(g[0]) } }
                if (homeReco.isNotEmpty()) item { Rail("Pour vous", homeReco, null) { g -> onItem(g[0], homeReco.map { it[0] }, g) } }
                items(byCat) { (cat, reps) ->
                    Rail(catLabel(cat), reps.take(20), onTitle = { pendingCat = cat; section = "vod" }) { g -> onItem(g[0], reps.map { it[0] }, g) }
                }
            }
            return@Column
        }

        val recents = remember(recentsVer, section) { loadRecents(ctx, section) }
        val srcItems = remember(items, srcFilter) { if (srcFilter in sources.indices) items.filter { it.srcIdx == srcFilter } else items }
        val stalkerTitles = remember(stalkerCatList, srcFilter) {
            stalkerCatList.filterKeys { srcFilter < 0 || it == srcFilter }.values.flatten().map { it.second }
        }
        val xtreamTitles = remember(xtreamCats, srcFilter) {
            xtreamCats.filterKeys { srcFilter < 0 || it == srcFilter }.values.flatten().map { it.name }
        }
        val allCats = remember(srcItems, stalkerTitles, xtreamTitles) { (srcItems.map { it.group } + stalkerTitles + xtreamTitles).distinct().filter { it.isNotEmpty() } }
        val orderedAll = remember(allCats, catOrder, favCats) {
            if (catOrder.isNotEmpty()) {
                val idx = catOrder.withIndex().associate { (i, c) -> c to i }
                allCats.sortedWith(compareBy({ idx[it] ?: Int.MAX_VALUE }, { it.lowercase() }))
            } else {
                allCats.sortedWith(compareByDescending<String> { it in favCats }.thenBy { it.lowercase() })
            }
        }
        val visibleCats = remember(orderedAll, hiddenCats) { orderedAll.filter { it !in hiddenCats } }
        fun moveCat(cat: String, dir: Int) {
            val cur = (if (catOrder.isNotEmpty()) catOrder.filter { it in allCats } else orderedAll).toMutableList()
            allCats.forEach { if (it !in cur) cur.add(it) }
            val i = cur.indexOf(cat); val j = i + dir
            if (i >= 0 && j in cur.indices) { cur[i] = cur[j]; cur[j] = cat; catOrder = cur; saveCatOrder(ctx, section, cur) }
        }
        val onFavCh: (Ch) -> Unit = { c ->
            if (c.url != null) { favCh = if (c.url in favCh) favCh - c.url else favCh + c.url; saveFavCh(ctx, favCh) }
        }
        // Recommandations (VOD) : favoris + historique, 100% sur l'appareil
        val recoGroups = remember(items, recents, favCh, section) {
            if (section != "vod" || items.isEmpty()) emptyList()
            else {
                val recUrls = recents.map { it.first }.toSet()
                val score = HashMap<String, Int>()
                items.forEach { ch ->
                    val u = ch.url
                    if (ch.group.isNotEmpty() && u != null) {
                        if (u in favCh) score[ch.group] = (score[ch.group] ?: 0) + 3
                        if (u in recUrls) score[ch.group] = (score[ch.group] ?: 0) + 1
                    }
                }
                if (score.isEmpty()) emptyList()
                else items.asSequence()
                    .filter { it.group in score && (it.url == null || (it.url !in recUrls && it.url !in favCh)) }
                    .groupBy { normKey(it.name) }.values
                    .sortedByDescending { score[it[0].group] ?: 0 }.take(18).toList()
            }
        }

        Row(Modifier.fillMaxSize()) {
            // ----- Menu permanent à gauche : filtres + catégories + favoris -----
            Column(
                Modifier.width(158.dp).fillMaxHeight().background(Color(0xFF0A0E18)).padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (showFavOnly) "★ Favoris" else "☆ Favoris",
                        color = if (showFavOnly) Color(0xFFF5A623) else Color(0xFF8B98A9), fontSize = 11.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showFavOnly = !showFavOnly }.padding(6.dp)
                    )
                    Text(
                        "⚙", fontSize = 15.sp, color = Color(0xFFCAD4E0),
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showCatSettings = true }.padding(6.dp)
                    )
                }
                if (sources.size > 1) {
                    Spacer(Modifier.height(4.dp))
                    Text("PLAYLIST", color = Color(0xFF66738A), fontSize = 9.sp, modifier = Modifier.padding(start = 6.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp)) {
                        val srcChip: @Composable (String, Int) -> Unit = { label, idx ->
                            val sel = srcFilter == idx
                            val col = if (idx < 0) Color(0xFF22E5FF) else srcColor(idx)
                            Text(
                                label, color = if (sel) Color.White else col, fontSize = 11.sp, maxLines = 1,
                                modifier = Modifier.padding(end = 4.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) col else col.copy(alpha = 0.16f))
                                    .clickable { srcFilter = idx; selCat = "" }.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                        srcChip("Toutes", -1)
                        sources.forEachIndexed { i, s -> srcChip(s.name.ifEmpty { "Source ${i + 1}" }, i) }
                    }
                }
                Divider(color = Color(0x14FFFFFF))
                LazyColumn(Modifier.weight(1f)) {
                    item {
                        Text(
                            "Toutes", fontSize = 13.sp, maxLines = 1,
                            color = if (selCat.isEmpty()) Color(0xFF22E5FF) else Color(0xFFE6EDF3),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).tvFocus(RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
                                .background(if (selCat.isEmpty()) Color(0x3322E5FF) else Color.Transparent)
                                .clickable { selCat = "" }.padding(horizontal = 8.dp, vertical = 10.dp)
                        )
                    }
                    items(visibleCats) { g ->
                        CatRow(g, selCat == g, g in favCats,
                            onPick = { selCat = if (selCat == g) "" else g },
                            onFav = { favCats = if (g in favCats) favCats - g else favCats + g; saveFavCats(ctx, section, favCats) })
                    }
                }
            }

            // ----- Centre -----
            val filtered = srcItems.filter {
                it.group !in hiddenCats &&
                    (selCat.isEmpty() || it.group == selCat) &&
                    (!showFavOnly || (it.url != null && it.url in favCh)) &&
                    it.name.contains(search, true)
            }
            val groups = filtered.groupBy { normKey(it.name) }.values.toList()
            val reps = groups.map { it[0] }
            val onGroup: (List<Ch>) -> Unit = { g -> onItem(g[0], reps, g) }
            val railsMode = (section == "vod" || section == "series") && selCat.isEmpty() && search.isEmpty() && !showFavOnly

            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    railsMode -> {
                        val recentGroups = remember(recents, srcItems) {
                            recents.map { (u, n) -> srcItems.find { it.url == u }?.let { listOf(it) } ?: listOf(Ch(n, "", "", u)) }
                        }
                        val catReps = remember(visibleCats, srcItems, hiddenCats) {
                            val byCat = srcItems.filter { it.group.isNotEmpty() && it.group !in hiddenCats }.groupBy { it.group }
                            visibleCats.mapNotNull { c -> byCat[c]?.let { chs -> c to chs.groupBy { normKey(it.name) }.values.toList() } }
                        }
                        LazyColumn(Modifier.fillMaxSize()) {
                            item { Rail("▶ Continuer à regarder", recentGroups, null) { g -> openPlayer(g[0]) } }
                            item { Rail("✨ Pour vous", recoGroups, null) { g -> onItem(g[0], recoGroups.map { it[0] }, g) } }
                            items(catReps) { (cat, creps) ->
                                Rail(catLabel(cat), creps.take(20), onTitle = { selCat = cat }) { g -> onItem(g[0], creps.map { it[0] }, g) }
                            }
                        }
                    }
                    section == "live" -> {
                        Column(Modifier.fillMaxSize()) {
                            previewCh?.let { pc ->
                                LivePreview(pc, epgReady, { urlFor(it) }) { openPlayer(pc, reps, previewGroup?.takeIf { it.size > 1 }) }
                                Divider(color = Color(0x14FFFFFF))
                            }
                            Box(Modifier.weight(1f)) {
                                ChannelList(groups, true, favCh, onFavCh, epgReady, multiSource = sources.size > 1) { g -> previewCh = g[0]; previewGroup = g }
                            }
                        }
                    }
                    else -> ChannelGrid(groups, onGroup)
                }
            }
        }

        if (showCatSettings) {
            AlertDialog(
                onDismissRequest = { showCatSettings = false },
                containerColor = Color(0xFF0E1320),
                shape = RoundedCornerShape(22.dp),
                confirmButton = { PillButton("Fermer", filled = true) { showCatSettings = false } },
                title = { Text("Catégories visibles", color = Color.White) },
                text = {
                    Column {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Tout masquer") { hiddenCats = allCats.toSet(); saveHidden(ctx, section, hiddenCats); selCat = "" }
                            PillButton("Tout afficher") { hiddenCats = emptySet(); saveHidden(ctx, section, hiddenCats) }
                        }
                        Spacer(Modifier.height(10.dp))
                        PillButton("🇫🇷 Garder seulement les francophones", filled = true) {
                            hiddenCats = allCats.filter { !isFranco(it) }.toSet(); saveHidden(ctx, section, hiddenCats); selCat = ""
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Coche = visible · ▲▼ pour réordonner", color = Color(0xFF66738A), fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            items(orderedAll) { g ->
                                val visible = g !in hiddenCats
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (visible) Color(0x2622E5FF) else Color(0x0DFFFFFF))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Checkbox(
                                        checked = visible,
                                        onCheckedChange = {
                                            val ns = hiddenCats.toMutableSet()
                                            if (visible) { ns.add(g); if (selCat == g) selCat = "" } else ns.remove(g)
                                            hiddenCats = ns; saveHidden(ctx, section, ns)
                                        },
                                        colors = CheckboxDefaults.colors(checkedColor = Color(0xFF22E5FF), uncheckedColor = Color(0xFF66738A))
                                    )
                                    Text(
                                        catLabel(g), color = if (visible) Color.White else Color(0xFF8B98A9), fontSize = 13.sp, maxLines = 2, lineHeight = 15.sp,
                                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                                    )
                                    Text("▲", color = Color(0xFF8B98A9), fontSize = 16.sp,
                                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { moveCat(g, -1) }.padding(horizontal = 8.dp, vertical = 4.dp))
                                    Text("▼", color = Color(0xFF8B98A9), fontSize = 16.sp,
                                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { moveCat(g, 1) }.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                        }
                    }
                }
            )
        }
    }
}

fun ratingNum(r: String): Double? {
    val v = r.trim().replace(',', '.').toDoubleOrNull() ?: return null
    return if (v > 0.0) v else null
}

@Composable
fun RatingRing(rating: String, modifier: Modifier = Modifier) {
    val v = ratingNum(rating) ?: return
    val pct = (v / 10.0).coerceIn(0.0, 1.0).toFloat()
    val col = when { v >= 7.0 -> Color(0xFF21D07A); v >= 5.0 -> Color(0xFFD2D531); else -> Color(0xFFDB2360) }
    Box(modifier.size(34.dp).clip(CircleShape).background(Color(0xE6081C22)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(28.dp)) {
            drawArc(Color(0x33FFFFFF), -90f, 360f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            drawArc(col, -90f, 360f * pct, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
        Text("${(pct * 100).toInt()}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun RatingBadge(rating: String, modifier: Modifier = Modifier) {
    val v = ratingNum(rating) ?: return
    Box(
        modifier.background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text("⭐ ${"%.1f".format(v)}", color = Color(0xFFF5C518), fontSize = 10.sp, maxLines = 1)
    }
}

// Indicateur de focus pour la télécommande (Android TV) : liseré + léger agrandissement
@Composable
fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(10.dp), grow: Boolean = false): Modifier {
    var f by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { f = it.isFocused }
        .then(if (f && grow) Modifier.scale(1.08f) else Modifier)
        .border(if (f) 2.5.dp else 0.dp, if (f) Color(0xFF22E5FF) else Color.Transparent, shape)
}

// Palette néon : une teinte par playlist (source)
val SRC_COLORS = listOf(
    Color(0xFF22E5FF), Color(0xFFFF3D8B), Color(0xFFF5F547), Color(0xFF9D5CFF),
    Color(0xFF39FF88), Color(0xFFFF8A3D), Color(0xFF4DA3FF), Color(0xFFFF5CE1)
)
fun srcColor(idx: Int): Color = SRC_COLORS[((idx % SRC_COLORS.size) + SRC_COLORS.size) % SRC_COLORS.size]

@Composable
fun SectionBtn(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp),
        color = if (active) Color(0xFF22E5FF) else Color.Transparent,
        modifier = Modifier.tvFocus(RoundedCornerShape(22.dp))
    ) {
        Text(
            label, color = if (active) Color(0xFF05080F) else Color(0xFF8FA0B5), fontSize = 13.sp, maxLines = 1,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        )
    }
}

@Composable
fun NavIcon(icon: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF0E1320)).tvFocus(CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(icon, fontSize = 15.sp, color = Color.White) }
}

@Composable
fun PillButton(label: String, filled: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp),
        color = if (filled) Color(0xFF22E5FF) else Color(0xFF141B2B)
    ) {
        Text(
            label, color = if (filled) Color(0xFF05080F) else Color(0xFFCAD4E0), fontSize = 13.sp, maxLines = 1,
            fontWeight = if (filled) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        )
    }
}

@Composable
fun CatRow(name: String, selected: Boolean, fav: Boolean, onPick: () -> Unit, onFav: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0x3322E5FF) else Color.Transparent)
    ) {
        Text(catLabel(name), color = if (selected) Color(0xFF22E5FF) else Color(0xFFE6EDF3), maxLines = 2, fontSize = 13.sp, lineHeight = 15.sp,
            modifier = Modifier.weight(1f).tvFocus().clickable { onPick() }.padding(horizontal = 8.dp, vertical = 9.dp))
        Text(if (fav) "★" else "☆", color = if (fav) Color(0xFFF5A623) else Color(0xFF66738A),
            fontSize = 15.sp, modifier = Modifier.tvFocus(CircleShape).clickable { onFav() }.padding(8.dp))
    }
}

@Composable
fun ChannelList(
    groups: List<List<Ch>>,
    liveEpg: Boolean,
    favUrls: Set<String>,
    onFav: (Ch) -> Unit,
    epgReady: Int,
    multiSource: Boolean = false,
    onClick: (List<Ch>) -> Unit
) {
    if (groups.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Rien ici.", color = Color.Gray) }; return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(groups.take(3000)) { g ->
            val ch = g[0]
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp)).tvFocus(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0E1320)).clickable { onClick(g) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF07080F)),
                    contentAlignment = Alignment.Center) {
                    if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(3.dp))
                    else Text("TV", color = Color(0xFF8B98A9), fontSize = 11.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ch.name, color = Color.White, fontSize = 15.sp, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (multiSource) {
                            g.distinctBy { it.srcIdx }.filter { it.sourceName.isNotBlank() }.take(2).forEach { v ->
                                val col = srcColor(v.srcIdx)
                                Box(
                                    Modifier.padding(end = 5.dp, top = 2.dp).clip(RoundedCornerShape(6.dp))
                                        .background(col.copy(alpha = 0.22f)).padding(horizontal = 6.dp, vertical = 1.dp)
                                ) { Text(v.sourceName, color = col, fontSize = 10.sp, maxLines = 1) }
                            }
                        }
                        if (liveEpg && ch.epgId.isNotEmpty()) {
                            val now = remember(epgReady, ch.epgId, ch.srcIdx) { EpgStore.nowNext(ch.srcIdx, ch.epgId).first }
                            if (!now.isNullOrBlank()) Text(now, color = Color(0xFF8B98A9), fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                if (g.size > 1) QualityBadge(g.size)
                if (ch.url != null) {
                    Text(if (ch.url in favUrls) "♥" else "♡",
                        color = if (ch.url in favUrls) Color(0xFFE53964) else Color(0xFF66738A),
                        fontSize = 18.sp, modifier = Modifier.tvFocus(CircleShape).clickable { onFav(ch) }.padding(start = 8.dp, end = 4.dp))
                }
                if (ch.seriesId != null) Text("›", color = Color.Gray, fontSize = 18.sp)
            }
        }
    }
}

@Composable
fun QualityBadge(n: Int) {
    Box(
        Modifier.padding(start = 6.dp).background(Color(0xFF22E5FF), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) { Text("×$n", color = Color.White, fontSize = 11.sp) }
}

// Rangée horizontale façon Netflix (une catégorie = une ligne qui défile)
@Composable
fun Rail(title: String, groups: List<List<Ch>>, onTitle: (() -> Unit)?, onItem: (List<Ch>) -> Unit) {
    if (groups.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(3.dp).height(15.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF22E5FF)))
        Spacer(Modifier.width(8.dp))
        Text(title.uppercase(), color = Color.White, fontSize = 13.sp, maxLines = 1, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (onTitle != null) Text("TOUT ›", color = Color(0xFF22E5FF), fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.clickable { onTitle() })
    }
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(groups) { g -> PosterCard(g, 104.dp) { onItem(g) } }
    }
}

// Affiche cyberpunk : dégradé sombre + badges
@Composable
fun PosterCard(g: List<Ch>, width: Dp, onClick: () -> Unit) {
    val ch = g[0]
    Column(Modifier.width(width).padding(end = 10.dp).tvFocus(RoundedCornerShape(12.dp), grow = true).clickable { onClick() }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF141B2B)),
            contentAlignment = Alignment.Center
        ) {
            if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text("▶", color = Color(0xFF22E5FF), fontSize = 18.sp)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xE607080F))))
            if (g.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { QualityBadge(g.size) }
            RatingRing(ch.rating, Modifier.align(Alignment.TopStart).padding(5.dp))
            Text(
                ch.name, color = Color.White, fontSize = 11.sp, maxLines = 2,
                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 7.dp, vertical = 6.dp)
            )
        }
    }
}

// Aperçu d'une chaîne Live dans un cadre (avec EPG) ; clic = plein écran
@Composable
fun LivePreview(ch: Ch, epgReady: Int, urlFor: (Ch) -> String? = { it.url }, onFullscreen: () -> Unit) {
    val ctx = LocalContextSafe()
    val player = remember { buildPlayer(ctx).apply { playWhenReady = true } }
    LaunchedEffect(ch.url) {
        val u = try { withContext(Dispatchers.IO) { urlFor(ch) } } catch (_: Exception) { ch.url }
        if (!u.isNullOrBlank()) { player.setMediaItem(MediaItem.fromUri(u)); player.prepare(); player.play() }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    val now = remember(ch.epgId, ch.srcIdx, epgReady) { EpgStore.nowNext(ch.srcIdx, ch.epgId) }
    Column(Modifier.fillMaxWidth().background(Color(0xFF07080F)).padding(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black).clickable { onFullscreen() }
        ) {
            AndroidView(
                factory = { PlayerView(it).apply { this.player = player; useController = false } },
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text("⛶ Plein écran", color = Color.White, fontSize = 10.sp)
            }
        }
        Text(ch.name, color = Color.White, fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        if (ch.sourceName.isNotBlank()) Text("Playlist : ${ch.sourceName}", color = Color(0xFF66738A), fontSize = 11.sp, maxLines = 1)
        now.first?.let { Text("En cours : $it", color = Color(0xFFCAD4E0), fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(top = 2.dp)) }
        now.second?.let { Text("Ensuite : $it", color = Color(0xFF8B98A9), fontSize = 11.sp, maxLines = 1) }
    }
}

@Composable
fun ChannelGrid(groups: List<List<Ch>>, onClick: (List<Ch>) -> Unit) {
    if (groups.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Rien ici.", color = Color.Gray) }; return }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp)
    ) {
        items(groups.take(3000)) { g ->
            val ch = g[0]
            Column(Modifier.padding(6.dp).tvFocus(RoundedCornerShape(12.dp), grow = true).clickable { onClick(g) }) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF141B2B)),
                    contentAlignment = Alignment.Center
                ) {
                    if (ch.logo.isNotEmpty()) AsyncImage(
                        model = ch.logo, contentDescription = ch.name, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    ) else Text("▶", color = Color(0xFF22E5FF), fontSize = 18.sp)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xE607080F))))
                    if (g.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { QualityBadge(g.size) }
                    RatingRing(ch.rating, Modifier.align(Alignment.TopStart).padding(5.dp))
                    Text(
                        ch.name, color = Color.White, fontSize = 11.sp, maxLines = 2,
                        modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 7.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

fun fmtMatch(ts: Long): String {
    if (ts <= 0) return "Date à confirmer"
    return java.text.SimpleDateFormat("EEE d MMM · HH:mm", java.util.Locale.FRENCH).format(java.util.Date(ts))
}

fun fmtDate(d: String): String = try {
    val p = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(d)
    java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.FRENCH).format(p!!)
} catch (_: Exception) { d }

@Composable
fun SeriesScreen(data: SeriesData, onPlay: (Ch, List<Ch>) -> Unit, onBack: () -> Unit) {
    var season by remember(data.name) { mutableStateOf(data.seasons.firstOrNull() ?: "") }
    var tv by remember(data.name) { mutableStateOf<Tv.Info?>(null) }
    LaunchedEffect(data.name) { tv = try { withContext(Dispatchers.IO) { Tv.lookup(data.name) } } catch (_: Exception) { null } }
    val eps = data.episodesBySeason[season] ?: emptyList()
    Column(Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF0E1320)).clickable { onBack() }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("←", color = Color(0xFF22E5FF), fontSize = 20.sp)
            Spacer(Modifier.width(8.dp))
            Text("Retour", color = Color(0xFF22E5FF), fontSize = 15.sp)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().padding(12.dp)) {
                    AsyncImage(
                        model = data.cover.ifEmpty { null }, contentDescription = data.name, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(112.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF141B2B))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(data.name, color = Color.White, fontSize = 17.sp, maxLines = 3)
                        Spacer(Modifier.height(6.dp))
                        ratingNum(data.rating)?.let { Text("⭐ ${"%.1f".format(it)}", color = Color(0xFFF5C518), fontSize = 13.sp) }
                        if (data.genre.isNotBlank()) Text(data.genre, color = Color(0xFF8B98A9), fontSize = 12.sp, maxLines = 1)
                        if (data.releaseDate.length >= 4) Text(data.releaseDate.take(4), color = Color(0xFF8B98A9), fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        tv?.let { t ->
                            val (label, col) = when (t.status) {
                                "Running", "To Be Determined", "In Development" -> "🟢 En cours" to Color(0xFF22C55E)
                                "Ended" -> "⚪ Terminée" to Color(0xFF8B98A9)
                                else -> (if (t.status.isNotBlank()) t.status else "") to Color(0xFF8B98A9)
                            }
                            if (label.isNotBlank())
                                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(col.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                                    Text(label, color = col, fontSize = 12.sp)
                                }
                            if (t.nextDate.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("Prochain épisode : ${fmtDate(t.nextDate)}", color = Color(0xFF22E5FF), fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (data.plot.isNotBlank())
                    Text(data.plot, color = Color(0xFFCAD4E0), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                if (data.seasons.size > 1)
                    LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                        items(data.seasons) { se ->
                            val sel = se == season
                            Text(
                                "Saison $se", color = if (sel) Color.White else Color(0xFFCAD4E0), fontSize = 13.sp,
                                modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                                    .background(if (sel) Color(0xFF22E5FF) else Color(0xFF141B2B))
                                    .clickable { season = se }.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                else Spacer(Modifier.height(6.dp))
            }
            items(eps) { ep ->
                Row(
                    Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(8.dp)).clickable { onPlay(ep, eps) }.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(98.dp).height(55.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF141B2B)), contentAlignment = Alignment.Center) {
                        if (ep.logo.isNotEmpty()) AsyncImage(model = ep.logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Text("▶", color = Color(0xFF22E5FF), fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(ep.name, color = Color.White, fontSize = 13.sp, maxLines = 2, modifier = Modifier.weight(1f))
                }
            }
            if (eps.isEmpty()) item { Text("Aucun épisode disponible.", color = Color(0xFF8B98A9), modifier = Modifier.padding(16.dp)) }
        }
    }
}

@Composable
fun FootballContent(liveItems: List<Ch>, onPlay: (Ch) -> Unit) {
    val ctx = LocalContextSafe()
    var matches by remember { mutableStateOf<List<FMatch>?>(null) }
    var err by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try { matches = withContext(Dispatchers.IO) { Foot.fixtures(ctx) } } catch (_: Exception) { err = true }
    }
    val sportReps = remember(liveItems) {
        // Diffuseurs francophones demandés
        val kw = listOf("CANAL+", "CANAL +", "BEIN", "DAZN", "DISNEY", "RMC SPORT", "EUROSPORT", "LIGUE 1")
        liveItems.filter { ch ->
            ch.url != null && kw.any { ch.name.uppercase().contains(it) } && (isFranco(ch.name) || isFranco(ch.group))
        }.groupBy { normKey(it.name) }.map { it.value[0] }.sortedBy { it.name }
    }
    fun channelsFor(m: FMatch): List<Ch> {
        val h = teamTokens(m.home); val a = teamTokens(m.away)
        if (h.isEmpty() || a.isEmpty()) return emptyList()
        return liveItems.asSequence().filter { ch ->
            ch.url != null && run { val n = footKey(ch.name); h.any { n.contains(it) } && a.any { n.contains(it) } }
        }.groupBy { normKey(it.name) }.map { it.value[0] }.take(6)
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (sportReps.isNotEmpty()) {
            item { Text("Chaînes sport", color = Color(0xFF8B98A9), fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) }
            item {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    items(sportReps) { ch ->
                        Row(
                            Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)).background(Color(0xFF141B2B))
                                .clickable { onPlay(ch) }.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF07080F)), contentAlignment = Alignment.Center) {
                                if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                else Text("⚽", fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(ch.name, color = Color.White, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (matches == null && !err) item { Box(Modifier.fillMaxWidth().padding(26.dp), Alignment.Center) { CircularProgressIndicator() } }
        if (err) item { Text("Planning indisponible pour le moment (réseau). Les chaînes sport restent accessibles ci-dessus.", color = Color(0xFF8B98A9), fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
        matches?.let { ms ->
            if (ms.isEmpty() && !err) item { Text("Aucun match à venir trouvé.", color = Color(0xFF8B98A9), modifier = Modifier.padding(16.dp)) }
            Foot.LEAGUES.forEach { (lname, _) ->
                val lm = ms.filter { it.league == lname && it.ts > System.currentTimeMillis() - 2 * 60 * 60 * 1000L }
                if (lm.isNotEmpty()) {
                    item { Text(lname, color = Color(0xFF22E5FF), fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 2.dp)) }
                    items(lm) { m -> MatchRow(m, channelsFor(m), onPlay) }
                }
            }
        }
    }
}

@Composable
fun MatchRow(m: FMatch, channels: List<Ch>, onPlay: (Ch) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(fmtMatch(m.ts), color = Color(0xFF8B98A9), fontSize = 11.sp)
        Text("${m.home}  —  ${m.away}", color = Color.White, fontSize = 14.sp, maxLines = 1)
        if (channels.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState())) {
                channels.forEach { ch ->
                    Text(
                        "📺 ${ch.name}", color = Color(0xFF22E5FF), fontSize = 12.sp, maxLines = 1,
                        modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
                            .background(Color(0x2622E5FF)).clickable { onPlay(ch) }.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }
        Divider(color = Color(0x0DFFFFFF), modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun PlayerScreen(ch: Ch, resumable: Boolean, cfg: Cfg, playlist: List<Ch>? = null, qualities: List<Ch>? = null, liveCats: List<Pair<String, List<Ch>>>? = null, favUrls: Set<String> = emptySet(), urlFor: (Ch) -> String? = { it.url }, onFav: (Ch) -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    val activity = remember { ctx.findActivity() }
    var uiVisible by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf("") } // "", "quality", "subs", "audio"
    var tracksVer by remember { mutableIntStateOf(0) }
    var showChanList by remember { mutableStateOf(false) }
    var chanSel by remember { mutableIntStateOf(0) }
    var curList by remember { mutableStateOf(playlist) }
    var curCatName by remember { mutableStateOf(ch.group) }
    var showCatPick by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    val focusReq = remember { FocusRequester() }
    val prefs = remember { ctx.iptvPrefs() }
    fun posKeyFor(u: String?): String? = if (resumable && u != null) "pos_" + u.hashCode() else null
    var curCh by remember { mutableStateOf(ch) }
    var epg by remember { mutableStateOf<Pair<String?, String?>?>(null) }
    var nameFlash by remember { mutableStateOf(true) }
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    val scope = rememberCoroutineScope()
    val player = remember { buildPlayer(ctx).apply { playWhenReady = true } }
    var playError by remember { mutableStateOf<String?>(null) }
    var lastErr by remember { mutableStateOf("Lecture impossible.") }
    var failTick by remember { mutableIntStateOf(0) }
    var recovery by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(false) }

    fun loadMedia(target: Ch) {
        scope.launch {
            val u = try { withContext(Dispatchers.IO) { urlFor(target) } } catch (e: Exception) {
                playError = (e as? ApiException)?.message ?: "Lien de lecture impossible."; null
            }
            if (u.isNullOrBlank()) {
                if (playError == null) playError = "Pas d'adresse de lecture pour cette chaîne."
            } else {
                playError = null
                player.setMediaItem(MediaItem.fromUri(u)); player.prepare()
                val s = posKeyFor(target.url)?.let { k -> prefs.getLong(k, 0L) } ?: 0L
                if (s > 5000) player.seekTo(s)
                player.play()
            }
        }
    }
    LaunchedEffect(Unit) { loadMedia(ch) }

    fun savePosOf(u: String?) {
        val k = posKeyFor(u) ?: return
        val d = player.duration
        if (d > 0 && player.currentPosition > d - 20000) prefs.edit().remove(k).apply()
        else prefs.edit().putLong(k, player.currentPosition).apply()
    }
    fun playCh(target: Ch) {
        savePosOf(curCh.url)
        curCh = target
        nameFlash = true
        recovery = 0
        loadMedia(target)
    }
    fun zap(delta: Int) {
        val list = curList ?: return
        val idx = list.indexOfFirst { it.url == curCh.url }
        if (idx < 0) return
        val ni = idx + delta
        if (ni in list.indices) playCh(list[ni])
    }
    fun trackList(type: Int): List<Triple<String, TrackGroup, Int>> {
        val out = ArrayList<Triple<String, TrackGroup, Int>>()
        for (g in player.currentTracks.groups) {
            if (g.type == type) {
                for (i in 0 until g.length) {
                    if (g.isTrackSupported(i)) {
                        val fmt = g.getTrackFormat(i)
                        val lbl = fmt.label ?: fmt.language ?: "Piste ${i + 1}"
                        out.add(Triple(lbl, g.mediaTrackGroup, i))
                    }
                }
            }
        }
        return out
    }
    fun selectTrack(type: Int, group: TrackGroup?, index: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (group == null) b.setTrackTypeDisabled(type, true)
        else { b.setTrackTypeDisabled(type, false); b.setOverrideForType(TrackSelectionOverride(group, index)) }
        player.trackSelectionParameters = b.build()
    }

    // EPG qui suit la chaîne courante (depuis le guide en cache)
    LaunchedEffect(curCh.epgId, resumable) {
        epg = if (!resumable && curCh.epgId.isNotEmpty()) {
            withContext(Dispatchers.IO) { try { EpgStore.ensure(ctx, cfg, curCh.srcIdx, false) } catch (_: Exception) {} }
            EpgStore.nowNext(curCh.srcIdx, curCh.epgId)
        } else null
    }
    // Affiche puis masque le nom de la chaîne à chaque changement
    LaunchedEffect(curCh.url, nameFlash) { if (nameFlash) { kotlinx.coroutines.delay(2800); nameFlash = false } }
    // Position de lecture pour la barre de progression (VOD)
    LaunchedEffect(Unit) {
        while (true) {
            posMs = player.currentPosition
            durMs = player.duration.coerceAtLeast(0L)
            kotlinx.coroutines.delay(500)
        }
    }
    // Masquage auto des contrôles après quelques secondes
    LaunchedEffect(uiVisible, menu, showChanList) {
        if (uiVisible && menu == "" && !showChanList) { kotlinx.coroutines.delay(4500); uiVisible = false }
    }

    // Lecture auto de l'élément suivant en fin de lecture
    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { playError = null; recovery = 0 }
                if (state == Player.STATE_ENDED) zap(1)
            }
            override fun onPlayerError(error: PlaybackException) {
                lastErr = friendlyPlayError(error)
                playError = lastErr
                failTick++
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { tracksVer++ }
            override fun onIsPlayingChanged(p: Boolean) { isPlaying = p }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }

    // Sur erreur : 1 nouvelle tentative, puis bascule vers la qualité suivante si dispo
    LaunchedEffect(failTick) {
        if (failTick == 0) return@LaunchedEffect
        val ticket = failTick
        kotlinx.coroutines.delay(500)
        if (ticket != failTick) return@LaunchedEffect
        if (player.playbackState == Player.STATE_READY) { playError = null; return@LaunchedEffect }
        if (recovery < 1) {
            recovery++
            playError = "Nouvelle tentative…"
            loadMedia(curCh)
            return@LaunchedEffect
        }
        val qs = qualities ?: emptyList()
        val idx = qs.indexOfFirst { it.url == curCh.url }
        val nxt = if (idx >= 0) qs.getOrNull(idx + 1) else null
        if (nxt != null && recovery < qs.size + 1) {
            recovery++
            playError = "Cette qualité a échoué. Passage à la suivante…"
            playCh(nxt)
        } else playError = lastErr
    }

    var resize by remember { mutableIntStateOf(0) } // 0=Ajusté 1=Zoom 2=Étiré
    val resizeModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )
    val resizeLabels = arrayOf("Ajusté", "Zoom", "Étiré")

    var boxW by remember { mutableIntStateOf(1) }
    var boxH by remember { mutableIntStateOf(1) }
    var hud by remember { mutableStateOf("") }
    val maxVol = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol) }
    var bright by remember { mutableFloatStateOf(0.5f) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    fun savePos() { savePosOf(curCh.url) }

    // Pause en arrière-plan + plein écran paysage + barres masquées ; tout est restauré à la sortie
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val prevOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val window = activity?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, it.decorView) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { savePos(); player.pause() }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            savePos()
            lifecycleOwner.lifecycle.removeObserver(obs)
            player.release()
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (prevOrientation != null) activity?.requestedOrientation = prevOrientation
        }
    }
    BackHandler(enabled = showChanList || menu != "" || uiVisible) {
        when {
            showChanList -> showChanList = false
            menu != "" -> menu = ""
            else -> uiVisible = false
        }
    }
    BackHandler(enabled = !(showChanList || menu != "" || uiVisible)) { onBack() }
    LaunchedEffect(hud) { if (hud.isNotEmpty()) { kotlinx.coroutines.delay(800); hud = "" } }

    LaunchedEffect(Unit) { try { focusReq.requestFocus() } catch (_: Exception) {} }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focusReq).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else when {
                    showChanList && curList != null -> when (e.key) {
                        Key.DirectionUp -> { chanSel = (chanSel - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { chanSel = (chanSel + 1).coerceAtMost(curList!!.size - 1); true }
                        Key.DirectionCenter, Key.Enter -> { curList!!.getOrNull(chanSel)?.let { playCh(it) }; true }
                        Key.DirectionLeft, Key.Back -> { showChanList = false; true }
                        else -> false
                    }
                    menu != "" -> when (e.key) {
                        Key.DirectionUp, Key.Back -> { menu = ""; true }
                        else -> false
                    }
                    else -> when (e.key) {
                        Key.DirectionLeft -> {
                            curList?.let { l ->
                                if (l.size > 1) {
                                    chanSel = l.indexOfFirst { it.url == curCh.url }.coerceAtLeast(0)
                                    showChanList = true
                                }
                            }
                            true
                        }
                        Key.DirectionRight -> { zap(1); true }
                        Key.DirectionCenter, Key.Enter, Key.DirectionDown -> { uiVisible = true; true }
                        else -> false
                    }
                }
            }
            .onSizeChanged { boxW = it.width; boxH = it.height }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (showChanList) { showChanList = false }
                        else { uiVisible = !uiVisible; if (!uiVisible) menu = "" }
                    },
                    onDoubleTap = { offset ->
                        val d = if (offset.x < boxW / 2f) -10000L else 10000L
                        player.seekTo((player.currentPosition + d).coerceAtLeast(0L))
                        hud = if (d < 0) "⏪ -10 s" else "⏩ +10 s"
                    }
                )
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { hud = "" },
                    onVerticalDrag = { change, dragAmount ->
                        val delta = -dragAmount / boxH.toFloat().coerceAtLeast(1f)
                        if (change.position.x < boxW / 2f) {
                            bright = (bright + delta).coerceIn(0.01f, 1f)
                            activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = bright } }
                            hud = "☀️ ${(bright * 100).toInt()} %"
                        } else {
                            vol = (vol + delta).coerceIn(0f, 1f)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (vol * maxVol).toInt(), 0)
                            hud = "🔊 ${(vol * 100).toInt()} %"
                        }
                    }
                )
            }
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                    playerViewRef = this
                }
            },
            update = { it.resizeMode = resizeModes[resize] },
            modifier = Modifier.fillMaxSize()
        )
        // Message d'erreur + bouton Réessayer (au centre)
        if (playError != null) {
            Column(
                Modifier.align(Alignment.Center).background(Color(0xCC07090D), RoundedCornerShape(16.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(playError!!, color = Color.White, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                PillButton("Réessayer", filled = true) { recovery = 0; playError = null; loadMedia(curCh) }
            }
        }
        // Contrôle central lecture/pause + saut (overlay perso)
        if (uiVisible && !showChanList && playError == null) {
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                CircleBtn("⏪", 54) { player.seekTo((player.currentPosition - 10000).coerceAtLeast(0L)) }
                Spacer(Modifier.width(28.dp))
                CircleBtn(if (isPlaying) "⏸" else "▶", 74) { if (player.isPlaying) player.pause() else player.play() }
                Spacer(Modifier.width(28.dp))
                CircleBtn("⏩", 54) { player.seekTo(player.currentPosition + 10000) }
            }
        }
        if (uiVisible) {
            val favTop = curCh.url != null && curCh.url in favUrls
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .background(Color(0xB3000000)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircleBtn("←", 44) { onBack() }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(curCh.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    val sub = epg?.first
                    if (!sub.isNullOrBlank()) Text(sub, color = Color(0xFFB9C2CE), fontSize = 13.sp, maxLines = 1)
                }
                if (curCh.url != null)
                    Text(
                        if (favTop) "♥" else "♡", color = if (favTop) Color(0xFFE53964) else Color.White, fontSize = 22.sp,
                        modifier = Modifier.tvFocus(CircleShape).clickable { onFav(curCh) }.padding(8.dp)
                    )
                if (curCh.sourceName.isNotBlank())
                    Box(
                        Modifier.padding(start = 6.dp).clip(RoundedCornerShape(14.dp)).background(srcColor(curCh.srcIdx).copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 5.dp)
                    ) { Text(curCh.sourceName, color = Color.White, fontSize = 12.sp, maxLines = 1) }
            }
        }
        if (hud.isNotEmpty()) {
            Box(
                Modifier.align(Alignment.Center)
                    .background(Color(0xAA000000), RoundedCornerShape(10.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) { Text(hud, color = Color.White, fontSize = 18.sp) }
        }
        // EPG (programme en cours / suivant) + nom de la chaîne + playlist (éphémère, quand les contrôles sont masqués)
        if (!uiVisible && (nameFlash || epg?.first != null)) Box(
            Modifier.align(Alignment.BottomStart).padding(16.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column {
                if (nameFlash) {
                    Text(curCh.name, color = Color.White, fontSize = 15.sp, maxLines = 1)
                    if (curCh.sourceName.isNotBlank())
                        Text("Playlist : ${curCh.sourceName}", color = Color(0xFF8B98A9), fontSize = 11.sp, maxLines = 1)
                }
                epg?.let { (now, next) ->
                    if (now != null) {
                        Text("En cours : $now", color = Color(0xFFDDDDDD), fontSize = 13.sp, maxLines = 1)
                        if (next != null) Text("Ensuite : $next", color = Color(0xFFBBBBBB), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
        // Liste des chaînes façon box TV (flèche gauche) : défile pendant que la lecture continue
        if (showChanList && curList != null) {
            val list = curList!!
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(320.dp)
                    .background(Color(0xF20D1117))
            ) {
                // En-tête catégorie (cliquable pour changer de catégorie)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = liveCats != null) { showCatPick = !showCatPick }
                        .background(Color(0xFF0E1320)).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("CATÉGORIE", color = Color(0xFF66738A), fontSize = 9.sp)
                        Text(curCatName.ifEmpty { "Chaînes" }, color = Color.White, fontSize = 14.sp, maxLines = 1)
                    }
                    if (liveCats != null) Text(if (showCatPick) "▲" else "▼", color = Color(0xFF22E5FF), fontSize = 12.sp)
                }
                if (showCatPick && liveCats != null) {
                    LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        items(liveCats) { (cat, reps) ->
                            val sel = cat == curCatName
                            Text(
                                cat, color = if (sel) Color.White else Color(0xFFCAD4E0), fontSize = 13.sp, maxLines = 1,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) Color(0xFF22E5FF) else Color(0x14FFFFFF))
                                    .clickable { curCatName = cat; curList = reps; chanSel = 0; showCatPick = false }
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                            )
                        }
                    }
                } else {
                    val listState = rememberLazyListState()
                    LaunchedEffect(chanSel, list) { if (chanSel in list.indices) listState.animateScrollToItem(chanSel) }
                    LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                        itemsIndexed(list) { i, c ->
                            val isCur = c.url == curCh.url
                            val isSel = i == chanSel
                            Row(
                                Modifier.fillMaxWidth().clickable { chanSel = i; playCh(c) }
                                    .background(if (isSel) Color(0x3322E5FF) else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(38.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFF141B2B)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (c.logo.isNotEmpty()) AsyncImage(model = c.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                    else Text("${i + 1}", color = Color(0xFF66738A), fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.name, color = if (isCur) Color(0xFF22E5FF) else Color.White, fontSize = 13.sp, maxLines = 1)
                                    if (c.epgId.isNotEmpty()) {
                                        val now = remember(c.epgId, c.srcIdx) { EpgStore.nowNext(c.srcIdx, c.epgId).first }
                                        if (!now.isNullOrBlank())
                                            Text(now, color = Color(0xFF8B98A9), fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                                if (isCur) Text("▶", color = Color(0xFF22E5FF), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        // Menu du bas (OK / flèche bas / toucher l'écran)
        if (uiVisible) {
            val tv = tracksVer
            val subs = remember(tv) { trackList(C.TRACK_TYPE_TEXT) }
            val auds = remember(tv) { trackList(C.TRACK_TYPE_AUDIO) }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC07090D))) {
                if (menu == "quality" && qualities != null)
                    PlayerSubMenu(qualities.map { qualityLabel(it) }, qualities.indexOfFirst { it.url == curCh.url }) { i -> playCh(qualities[i]); menu = "" }
                if (menu == "subs")
                    PlayerSubMenu(listOf("Désactivés") + subs.map { it.first }, 0) { i ->
                        if (i == 0) selectTrack(C.TRACK_TYPE_TEXT, null, 0)
                        else { val t = subs[i - 1]; selectTrack(C.TRACK_TYPE_TEXT, t.second, t.third) }
                        menu = ""
                    }
                if (menu == "audio")
                    PlayerSubMenu(auds.map { it.first }, -1) { i -> val t = auds[i]; selectTrack(C.TRACK_TYPE_AUDIO, t.second, t.third); menu = "" }
                if (menu == "info") {
                    val t = tracksVer; val p = posMs // rafraîchit le panneau pendant la lecture
                    val vf = remember(t, p) { player.videoFormat }
                    val af = remember(t, p) { player.audioFormat }
                    val vs = player.videoSize
                    val w = if (vs.width > 0) vs.width else vf?.width ?: 0
                    val h = if (vs.height > 0) vs.height else vf?.height ?: 0
                    val vbr = vf?.bitrate?.takeIf { it > 0 } ?: vf?.averageBitrate?.takeIf { it > 0 }
                    val lines = buildList {
                        add("Résolution" to (if (w > 0 && h > 0) "$w × $h${resLabel(h)}" else "en cours…"))
                        codecName(vf?.sampleMimeType, vf?.codecs)?.let { add("Codec vidéo" to it) }
                        vf?.frameRate?.takeIf { it > 0f }?.let { add("Images/s" to "%.0f fps".format(it)) }
                        vbr?.let { add("Débit vidéo" to "${it / 1000} kb/s") }
                        codecName(af?.sampleMimeType, af?.codecs)?.let { add("Codec audio" to it) }
                        af?.channelCount?.takeIf { it > 0 }?.let { add("Canaux audio" to channelsLabel(it)) }
                        af?.sampleRate?.takeIf { it > 0 }?.let { add("Échantillonnage" to "${it / 1000f} kHz".replace(".0 kHz", " kHz")) }
                        add("Qualité" to qualityLabel(curCh))
                    }
                    Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Infos du flux", color = Color(0xFF22E5FF), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(bottom = 4.dp))
                        lines.forEach { (k, v) ->
                            Text("$k : $v", color = Color(0xFFD7E0EC), fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
                // Barre de progression (VOD) ou statut EN DIRECT (Live)
                if (resumable && durMs > 0) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtT(posMs), color = Color.White, fontSize = 11.sp)
                        Slider(
                            value = posMs.coerceIn(0L, durMs).toFloat(),
                            onValueChange = { posMs = it.toLong() },
                            onValueChangeFinished = { player.seekTo(posMs) },
                            valueRange = 0f..durMs.toFloat(),
                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                        )
                        Text(fmtT(durMs), color = Color.White, fontSize = 11.sp)
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFE53964)))
                        Spacer(Modifier.width(6.dp))
                        Text("EN DIRECT", color = Color.White, fontSize = 12.sp)
                    }
                }
                // Barre d'outils : icône + libellé
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    curList?.let { l ->
                        if (l.size > 1) {
                            PlayerTool("📺", "Chaînes") { chanSel = l.indexOfFirst { it.url == curCh.url }.coerceAtLeast(0); showChanList = true; uiVisible = false }
                            PlayerTool("⏮", "Préc.") { zap(-1) }
                            PlayerTool("⏭", "Suiv.") { zap(1) }
                        }
                    }
                    PlayerTool("⛶", resizeLabels[resize]) { resize = (resize + 1) % resizeModes.size }
                    PlayerTool("ⓘ", "Infos", menu == "info") { menu = if (menu == "info") "" else "info" }
                    if (qualities != null && qualities.size > 1)
                        PlayerTool("🎚", "Qualité", menu == "quality") { menu = if (menu == "quality") "" else "quality" }
                    if (auds.size > 1)
                        PlayerTool("🔊", "Audio", menu == "audio") { menu = if (menu == "audio") "" else "audio" }
                    if (subs.isNotEmpty())
                        PlayerTool("💬", "Sous-titres", menu == "subs") { menu = if (menu == "subs") "" else "subs" }
                    if (resumable) {
                        PlayerTool("↺", "Recommencer") { player.seekTo(0) }
                        PlayerTool("⏭", "Intro") { player.seekTo(player.currentPosition + 85000) }
                    }
                }
            }
        }
    }
}

fun fmtT(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val se = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, se) else "%d:%02d".format(m, se)
}

// Libellés pour le panneau d'infos du flux
fun resLabel(h: Int): String = when {
    h >= 2160 -> "  (4K)"; h >= 1080 -> "  (Full HD)"; h >= 720 -> "  (HD)"; h in 1..719 -> "  (SD)"; else -> ""
}
fun channelsLabel(n: Int): String = when (n) { 1 -> "Mono"; 2 -> "Stéréo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$n canaux" }
fun codecName(mime: String?, codecs: String?): String? {
    val m = (mime ?: return codecs).substringAfter('/').uppercase()
    val pretty = when {
        m.contains("HEVC") || m.contains("H265") -> "HEVC (H.265)"
        m.contains("AVC") || m.contains("H264") -> "H.264 (AVC)"
        m.contains("MP4A") || m.contains("AAC") -> "AAC"
        m.contains("AC3") && m.contains("E") -> "E-AC3"
        m.contains("AC3") -> "AC3"
        m.contains("VP9") -> "VP9"
        m.contains("AV1") -> "AV1"
        m.contains("MPEG") -> "MPEG"
        else -> m
    }
    return pretty
}

fun isFranco(name: String): Boolean {
    val n = name.uppercase().replace('É', 'E').replace('È', 'E').replace('Ç', 'C').replace('À', 'A')
    val words = listOf("FRANCE", "FRANCAIS", "FRENCH", "BELGIQUE", "BELGE", "SUISSE", "QUEBEC")
    if (words.any { n.contains(it) }) return true
    return Regex("(^|[^A-Z])(FR|VF|VFF|VFQ|QC)([^A-Z]|$)").containsMatchIn(n)
}

@Composable
fun PlayerTool(icon: String, label: String, active: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.tvFocus(RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
            .background(if (active) Color(0x3322E5FF) else Color.Transparent)
            .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 17.sp)
        Spacer(Modifier.width(7.dp))
        Text(label, color = if (active) Color(0xFF22E5FF) else Color.White, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
fun PlayerBarBtn(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, color = Color(0x22FFFFFF), shape = RoundedCornerShape(20.dp),
        modifier = Modifier.padding(horizontal = 4.dp)
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
fun CircleBtn(label: String, sizeDp: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(Color(0x66000000)).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = Color.White, fontSize = (sizeDp / 2).sp) }
}

@Composable
fun PlayerSubMenu(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xF20D1117)).padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Text(
                o, color = if (sel) Color.White else Color(0xFFCAD4E0), fontSize = 14.sp, maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (sel) Color(0xFF22E5FF) else Color(0x14FFFFFF))
                    .clickable { onPick(i) }.padding(horizontal = 16.dp, vertical = 11.dp)
            )
        }
    }
}

@Composable
fun VodInfoScreen(ch: Ch, cfg: Cfg, onPlay: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    var info by remember { mutableStateOf<VodInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    val sid = ch.streamId
    LaunchedEffect(sid) {
        loading = true
        try { info = withContext(Dispatchers.IO) { if (sid != null && cfg.kind != "stalker") Api.vodInfo(cfg, sid) else null } }
        catch (_: Exception) { info = null }
        finally { loading = false }
    }
    BackHandler { onBack() }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Retour", color = Color(0xFF22E5FF)) }
        Row {
            val img = (info?.image?.ifEmpty { ch.logo } ?: ch.logo)
            AsyncImage(
                model = img.ifEmpty { null }, contentDescription = ch.name, contentScale = ContentScale.Crop,
                modifier = Modifier.width(120.dp).aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp)).background(Color(0xFF141B2B))
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(ch.name, color = Color.White, fontSize = 20.sp, maxLines = 3)
                info?.let { i ->
                    val chips = listOfNotNull(
                        i.rating.takeIf { it.isNotBlank() }?.let { "★ $it" },
                        i.genre.takeIf { it.isNotBlank() },
                        i.duration.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                    if (chips.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(chips, color = Color(0xFF8B98A9), fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = onPlay) { Text("▶ Lire") }
                info?.trailer?.takeIf { it.isNotBlank() }?.let { tr ->
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        val url = if (tr.startsWith("http")) tr
                        else "https://www.youtube.com/watch?v=" + tr.substringAfterLast("=").substringAfterLast("/").substringBefore("&")
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }) { Text("▶ Bande-annonce") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (loading) Text("Chargement des infos…", color = Color.Gray)
        info?.let { i ->
            if (i.director.isNotBlank()) { Text("Réalisation : ${i.director}", color = Color(0xFF8B98A9), fontSize = 13.sp); Spacer(Modifier.height(4.dp)) }
            if (i.cast.isNotBlank()) { Text("Casting : ${i.cast}", color = Color(0xFF8B98A9), fontSize = 13.sp); Spacer(Modifier.height(12.dp)) }
            if (i.plot.isNotBlank()) Text(i.plot, color = Color(0xFFCDD6E0), fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}
