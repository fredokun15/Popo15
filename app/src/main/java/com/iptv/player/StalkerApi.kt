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

/* ---------------- Stalker Portal (MAC) ---------------- */
object Stalker {
    private data class Tok(val ep: String, val token: String, val at: Long)
    private val cache = HashMap<String, Tok>()
    private val failAt = HashMap<String, Long>()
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
    @Synchronized   // une seule connexion à la fois : deux jetons simultanés s'annulent sur certains portails
    private fun auth(cfg: Cfg, force: Boolean = false, bad: Tok? = null): Tok {
        val k = key(cfg); val c = cache[k]
        // Plusieurs pages échouent ensemble : le premier qui passe renouvelle le jeton, les autres s'en servent
        if (bad != null && c != null && c !== bad) return c
        if (!force && c != null && System.currentTimeMillis() - c.at < 3 * 60 * 1000L) return c
        // Portail injoignable : on n'insiste pas à chaque page pendant 30 s
        if (System.currentTimeMillis() - (failAt[k] ?: 0L) < 30_000L) throw ApiException("Portail Stalker injoignable.")
        val t = try { handshake(cfg) } catch (e: Exception) { failAt[k] = System.currentTimeMillis(); throw e }
        cache[k] = t; return t
    }
    // Requête de catalogue avec cache disque (pas d'appel réseau si le cache est frais)
    private const val CAT_TTL = 7 * 24 * 60 * 60 * 1000L // 7 jours (listes de catégories)
    private const val CONTENT_TTL = 48 * 60 * 60 * 1000L  // 48 h (titres et chaînes : nouveautés)
    private fun file(ctx: Context, cfg: Cfg, query: String) =
        File(ctx.catalogDir(), "stk_" + srcTag(cfg) + "_" + query.hashCode() + ".json")
    // Réponse valide du portail, ou null (une réponse d'erreur n'est jamais mise en cache)
    private fun fetch(cfg: Cfg, query: String): String? {
        fun ok(d: String) = try { org.json.JSONObject(d).opt("js").let { it is JSONArray || it is org.json.JSONObject } } catch (_: Exception) { false }
        var used: Tok? = null
        for (attempt in 0..1) {
            try {
                val t = if (attempt == 0) auth(cfg) else auth(cfg, true, used)
                used = t
                val d = req(t.ep, cfg, t.token, query)
                if (ok(d)) return d
            } catch (_: Exception) {}
        }
        return null
    }
    private fun cachedReq(ctx: Context, cfg: Cfg, query: String, ttl: Long = CAT_TTL, mode: Load = Load.FRESH): String {
        val f = file(ctx, cfg, query)
        DiskCache.read(f, mode, ttl)?.let { return it }
        val data = fetch(cfg, query)
            ?: (if (f.exists()) return f.readText() else throw ApiException("Le portail Stalker ne répond pas correctement."))
        DiskCache.write(f, data)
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

    fun loadLive(ctx: Context, cfg: Cfg, mode: Load = Load.FRESH): Pair<List<Cat>, List<Ch>> {
        val gm = parseGenres(cachedReq(ctx, cfg, "type=itv&action=get_genres&JsHttpRequest=1-xml", mode = mode))
        val list = ArrayList<Ch>()
        val data = org.json.JSONObject(cachedReq(ctx, cfg, "type=itv&action=get_all_channels&JsHttpRequest=1-xml", CONTENT_TTL, mode))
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
                org.json.JSONObject(cachedReq(ctx, cfg, "type=series&action=get_ordered_list&movie_id=$id&category=0&p=$p&JsHttpRequest=1-xml", 6 * 60 * 60 * 1000L)).optJSONObject("js")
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
                        eps.add(Ch("E$n", still, label, "stalkerseries://${cfg.host}#$id#s${order.size + 1}#ep=$n", cmd = cmd))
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
    fun categories(ctx: Context, cfg: Cfg, type: String, mode: Load = Load.FRESH): List<Pair<String, String>> {
        return parseGenres(cachedReq(ctx, cfg, "type=$type&action=get_categories&JsHttpRequest=1-xml", mode = mode))
            .entries.filter { it.key != "*" }   // "*" = tout le catalogue, doublon des autres catégories
            .map { it.key to it.value }.sortedBy { it.second.lowercase() }
    }
    // 6 pages à la fois au maximum, toutes catégories confondues, pour ne pas brusquer le portail
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
    private const val PAGES_MAX_AGE = 14 * 24 * 60 * 60 * 1000L
    private fun js(data: String?): JSONObject? = try { data?.let { JSONObject(it).optJSONObject("js") } } catch (_: Exception) { null }
    // Empreinte d'une première page : total + numéros des titres
    private fun sign(p: JSONObject): String {
        val d = p.optJSONArray("data") ?: return ""
        return p.optString("total_items") + ":" + (0 until d.length()).joinToString(",") { d.optJSONObject(it)?.optString("id") ?: "" }
    }
    private fun loadCat(ctx: Context, cfg: Cfg, type: String, catId: String, catTitle: String, mode: Load): List<Ch> {
        fun query(p: Int) = "type=$type&action=get_ordered_list&category=$catId&p=$p&JsHttpRequest=1-xml"
        val f1 = file(ctx, cfg, query(1))
        var raw = DiskCache.read(f1, mode, CONTENT_TTL)
        var rest = Load.DISK      // pages suivantes : déjà sur l'appareil, sauf changement
        var writeLast = false
        if (raw == null) {
            val before = js(if (f1.exists()) try { f1.readText() } catch (_: Exception) { null } else null)
            val net = fetch(cfg, query(1))
            val now = js(net)
            if (net == null || now == null) {
                if (before == null) throw ApiException("Le portail Stalker ne répond pas correctement.")
                raw = f1.readText()
            } else {
                raw = net
                val f2 = file(ctx, cfg, query(2))
                val aged = f2.exists() && System.currentTimeMillis() - f2.lastModified() > PAGES_MAX_AGE
                // Même total et même première page : rien de neuf, inutile de tout retélécharger
                if (mode == Load.FORCE || (before != null && (sign(before) != sign(now) || aged))) rest = Load.FORCE
                // Page 1 enregistrée en dernier : une mise à jour interrompue sera reprise au lancement suivant
                if (rest == Load.FORCE && before != null) writeLast = true else DiskCache.write(f1, net)
            }
        }
        val first = js(raw) ?: return emptyList()
        val n1 = first.optJSONArray("data")?.length() ?: 0
        var complete = true
        val others = (2..pageCount(first.optInt("total_items", n1), n1)).map { p ->
            pool.submit(java.util.concurrent.Callable<Pair<JSONObject?, Boolean>> {
                val f = file(ctx, cfg, query(p))
                val cached = if (rest == Load.DISK && f.exists()) js(try { f.readText() } catch (_: Exception) { null }) else null
                if (cached != null) cached to true
                else {
                    val d = fetch(cfg, query(p))
                    if (d != null) { DiskCache.write(f, d); js(d) to true }
                    else js(if (f.exists()) try { f.readText() } catch (_: Exception) { null } else null) to false
                }
            })
        }.map { t -> try { t.get() } catch (e: java.util.concurrent.ExecutionException) { null to false } }
            .map { (o, ok) -> if (!ok) complete = false; o }
        if (writeLast && complete) DiskCache.write(f1, raw!!)
        val list = ArrayList<Ch>(); val seen = HashSet<String>()
        (listOf<JSONObject?>(first) + others).forEach { page ->
            val data = page?.optJSONArray("data") ?: return@forEach
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val id = o.optString("id"); val cmd = o.optString("cmd")
                if (id.isNotBlank() && !seen.add(id)) continue   // un ajout décale les pages : pas de doublon
                var logo = o.optString("screenshot_uri").ifBlank { o.optString("cover").ifBlank { o.optString("pic") } }
                if (logo.isNotBlank() && !logo.startsWith("http")) logo = base(cfg.host) + logo
                val rating = o.optString("rating_imdb").ifBlank { o.optString("rating") }
                if (type == "series")
                    list.add(Ch(o.optString("name"), logo, catTitle, null, seriesId = "stk:$id", rating = rating))
                else
                    list.add(Ch(o.optString("name"), logo, catTitle, "stalkervod://${cfg.host}#$id", cmd = cmd, rating = rating))
            }
        }
        return list
    }
    fun loadVodCategory(ctx: Context, cfg: Cfg, catId: String, catTitle: String, mode: Load = Load.FRESH) = loadCat(ctx, cfg, "vod", catId, catTitle, mode)
    fun loadSeriesCategory(ctx: Context, cfg: Cfg, catId: String, catTitle: String, mode: Load = Load.FRESH) = loadCat(ctx, cfg, "series", catId, catTitle, mode)

    // Télécharge et met en cache tout le catalogue (à l'ajout de la playlist)
    fun prefetchAll(ctx: Context, cfg: Cfg, onProgress: (String) -> Unit) {
        onProgress("Chaînes en direct…")
        try { loadLive(ctx, cfg) } catch (_: Exception) {}
        listOf("vod" to "Films", "series" to "Séries").forEach { (type, label) ->
            val cats = try { categories(ctx, cfg, type) } catch (_: Exception) { emptyList() }
            cats.forEachIndexed { i, (cid, title) ->
                onProgress("$label : ${i + 1}/${cats.size}")
                try { loadCat(ctx, cfg, type, cid, title, Load.DISK) } catch (_: Exception) {}
            }
        }
        onProgress("Terminé")
    }
}

