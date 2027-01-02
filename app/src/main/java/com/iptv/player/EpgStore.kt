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

