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

/* ---------------- Guide EPG complet (XMLTV, en cache) ---------------- */
object EpgStore {
    data class Prog(val start: Long, val stop: Long, val title: String, val desc: String = "")
    private val loaded = java.util.concurrent.ConcurrentHashMap<Int, Map<String, List<Prog>>>()
    private val busy = HashSet<Int>()

    // Playlists modifiées : les guides sont rangés par position, il faut les relire
    fun reset() { loaded.clear() }
    fun isLoaded(src: Int) = loaded.containsKey(src)

    private fun cur(src: Int, epgId: String): Prog? {
        if (epgId.isBlank()) return null
        val list = loaded[src]?.get(epgId) ?: return null
        val now = System.currentTimeMillis()
        return list.firstOrNull { it.start <= now && now < it.stop }
    }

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

    // Description du programme en cours (quand le guide la fournit)
    fun nowDesc(src: Int, epgId: String): String? = cur(src, epgId)?.desc?.trim()?.ifBlank { null }

    suspend fun ensure(ctx: Context, cfg: Cfg, src: Int, force: Boolean) {
        if (!force && loaded.containsKey(src)) return
        synchronized(busy) { if (src in busy) return; busy.add(src) }
        try {
            val f = File(ctx.catalogDir(), "epg_" + srcTag(cfg) + ".xml")
            val stale = force || !f.exists() || System.currentTimeMillis() - f.lastModified() > 24L * 3600 * 1000
            if (stale) {
                try {
                    val u = cfg.host + "/xmltv.php?username=" + URLEncoder.encode(cfg.user, "UTF-8") +
                        "&password=" + URLEncoder.encode(cfg.pass, "UTF-8")
                    val c = URL(u).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 60000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", IPTV_UA)
                    c.setRequestProperty("Accept", "application/xml,text/xml,*/*")
                    // Télécharge dans un fichier temporaire, ne remplace le cache que si c'est valide
                    val tmp = File(f.parentFile, f.name + ".tmp")
                    c.inputStream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
                    if (tmp.length() > 200L) { if (f.exists()) f.delete(); tmp.renameTo(f) } else tmp.delete()
                } catch (_: Exception) {}
            }
            if (f.exists()) {
                val parsed = parse(f)
                if (parsed.isNotEmpty()) loaded[src] = parsed   // un guide vide/illisible ne bloque pas les prochains essais
                else if (f.length() < 200L) f.delete()          // purge un cache corrompu pour re-télécharger au prochain essai
            }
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
            f.inputStream().use { raw0 ->
                val bis = java.io.BufferedInputStream(raw0)
                bis.mark(2)
                val b0 = bis.read(); val b1 = bis.read(); bis.reset()
                // Guide parfois servi compressé (gzip) : on décompresse à la volée
                val ins: java.io.InputStream = if (b0 == 0x1f && b1 == 0x8b) java.util.zip.GZIPInputStream(bis) else bis
                p.setInput(ins, null)
                var ch: String? = null
                var st = 0L; var sp = 0L
                var inTitle = false
                var inDesc = false
                val title = StringBuilder()
                val desc = StringBuilder()
                var ev = p.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                            "programme" -> {
                                ch = p.getAttributeValue(null, "channel")
                                st = parseTime(p.getAttributeValue(null, "start"))
                                sp = parseTime(p.getAttributeValue(null, "stop"))
                                title.setLength(0); desc.setLength(0)
                            }
                            "title" -> inTitle = true
                            "desc" -> inDesc = true
                        }
                        org.xmlpull.v1.XmlPullParser.TEXT -> { if (inTitle) title.append(p.text); if (inDesc) desc.append(p.text) }
                        org.xmlpull.v1.XmlPullParser.END_TAG -> when (p.name) {
                            "title" -> inTitle = false
                            "desc" -> inDesc = false
                            "programme" -> {
                                val id = ch
                                if (id != null && sp > lo && st < hi) {
                                    map.getOrPut(id) { ArrayList() }.add(Prog(st, sp, title.toString().trim(), desc.toString().trim()))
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

