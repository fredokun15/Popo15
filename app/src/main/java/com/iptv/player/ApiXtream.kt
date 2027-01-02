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

/* ---------------- API Xtream ---------------- */
object Api {
    private const val MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L // 7 jours (listes de catégories)
    private const val CONTENT_TTL = 48 * 60 * 60 * 1000L   // 48 h (titres d'une catégorie : nouveautés)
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
        "xt_" + srcTag(cfg) + "_" + tag.hashCode() + ".json"
    // Récupère une réponse de l'API, depuis le cache disque si récent (sauf refresh)
    private fun api(ctx: Context, cfg: Cfg, action: String, extra: String = "", refresh: Boolean, maxAge: Long = MAX_AGE_MS): String {
        val f = File(ctx.catalogDir(), cacheName(cfg, action + extra))
        if (!refresh && f.exists() && System.currentTimeMillis() - f.lastModified() < maxAge) {
            try { return f.readText() } catch (_: Exception) {}
        }
        val data = try {
            val d = httpGet("${cfg.host}/player_api.php?username=${enc(cfg.user)}&password=${enc(cfg.pass)}&action=$action$extra")
            if (!d.trimStart().startsWith("[")) throw ApiException("Identifiant refusé, ou abonnement expiré.")
            d
        } catch (e: Exception) {
            // Serveur en panne : on garde l'ancien catalogue plutôt qu'une page vide
            if (f.exists()) try { return f.readText() } catch (_: Exception) {}
            throw e
        }
        try { f.writeText(data) } catch (_: Exception) {}
        return data
    }

    fun loadLive(ctx: Context, cfg: Cfg, refresh: Boolean): Pair<List<Cat>, List<Ch>> {
        val cm = HashMap<String, String>()
        val cats = JSONArray(api(ctx, cfg, "get_live_categories", refresh = refresh))
        for (i in 0 until cats.length()) {
            val o = cats.getJSONObject(i); cm[o.optString("category_id")] = o.optString("category_name")
        }
        val arr = JSONArray(api(ctx, cfg, "get_live_streams", refresh = refresh, maxAge = CONTENT_TTL))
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
        val arr = JSONArray(api(ctx, cfg, action, extra, refresh, CONTENT_TTL))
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

    // Préchargement à l'ajout : tout le catalogue, catégorie par catégorie, mis en cache disque
    fun prefetchAll(ctx: Context, cfg: Cfg, onProgress: (String) -> Unit = {}) {
        onProgress("Chaînes…")
        try { loadLive(ctx, cfg, refresh = true) } catch (_: Exception) {}
        for ((label, sec) in listOf("Films" to "vod", "Séries" to "series")) {
            val cats = try { categoryList(ctx, cfg, sec, refresh = true) } catch (_: Exception) { emptyList() }
            cats.forEachIndexed { i, cat ->
                onProgress("$label ${i + 1}/${cats.size}")
                try { streamsFor(ctx, cfg, sec, cat, refresh = true) } catch (_: Exception) {}
            }
        }
    }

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

