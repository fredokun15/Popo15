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
    fun reset() { loaded.clear(); extra = emptyMap(); lastSig = "" }
    fun isLoaded(src: Int) = loaded.containsKey(src)

    private fun now(l: List<Prog>?): Prog? { val t = System.currentTimeMillis(); return l?.firstOrNull { it.start <= t && t < it.stop } }
    private fun next(l: List<Prog>?): Prog? { val t = System.currentTimeMillis(); return l?.filter { it.start >= t }?.minByOrNull { it.start } }

    // Programme en cours avec ses horaires
    fun cur(src: Int, epgId: String): Prog? = if (epgId.isBlank()) null else now(loaded[src]?.get(epgId)) ?: now(extra[src]?.get(epgId))

    // Le guide de la playlist passe toujours en premier ; le secours ne sert que s'il n'a rien en cours
    fun nowNext(src: Int, epgId: String): Pair<String?, String?> {
        if (epgId.isBlank()) return null to null
        val own = loaded[src]?.get(epgId)
        val cur = now(own)
        if (cur != null) return cur.title to next(own)?.title
        val spare = extra[src]?.get(epgId)
        return now(spare)?.title to (next(own) ?: next(spare))?.title
    }

    // Description du programme en cours (quand le guide la fournit)
    fun nowDesc(src: Int, epgId: String): String? {
        if (epgId.isBlank()) return null
        now(loaded[src]?.get(epgId))?.let { return it.desc.trim().ifBlank { null } }
        val p = now(extra[src]?.get(epgId)) ?: return null
        return if (p.desc.isBlank()) "(secours)" else "(secours) " + p.desc.trim()
    }

    /* ----- Guide de secours : XMLTV choisi par l'utilisateur, coupé par défaut ----- */
    class Backup(val failed: Boolean, val message: String)
    @Volatile private var extra: Map<Int, Map<String, List<Prog>>> = emptyMap()
    private var lastSig = ""
    private var last = Backup(false, "")
    private const val BACKUP_TTL = 12L * 3600 * 1000
    private const val BACKUP_MAX = 60L * 1024 * 1024

    fun backupOn(ctx: Context) = ctx.iptvPrefs().getString("epg2_on", "") == "1"
    fun setBackupOn(ctx: Context, on: Boolean) {
        ctx.iptvPrefs().edit().putString("epg2_on", if (on) "1" else "").apply()
        if (!on) { extra = emptyMap(); lastSig = "" }
    }
    fun backupUrl(ctx: Context): String = ctx.iptvPrefs().getString("epg2_url", "") ?: ""
    fun setBackupUrl(ctx: Context, url: String) { ctx.iptvPrefs().edit().putString("epg2_url", url.trim()).apply() }

    private val CODES = setOf("FR", "BE", "CH", "CA", "QC", "UK", "GB", "US", "USA", "DE", "ES", "IT", "PT", "NL", "LU", "MA", "DZ", "TN", "TR", "PL", "RO", "AT", "IE", "SE", "NO", "DK", "FI", "GR", "BR", "MX")
    private val RE_LEAD = Regex("^[\\s|\\[(]*([A-Z]{2,3})\\s*[|\\]):-]+\\s*")
    private val RE_TAIL = Regex("[\\s|\\[(]+([A-Z]{2,3})[\\s|\\])]*$")
    private val QUALITY = setOf("HD", "FHD", "UHD", "SD", "4K", "HEVC")
    private fun country(code: String?): String? = when (code) { null -> null; "UK" -> "GB"; "USA" -> "US"; "QC" -> "CA"; else -> code.takeIf { it in CODES } }
    private fun codeIn(name: String): String? =
        listOf(RE_LEAD, RE_TAIL).firstNotNullOfOrNull { country(it.find(name)?.groupValues?.get(1)) }
    // "FR| CANAL+ HD" -> "CANALPLUS"
    fun cleanChannel(name: String): String {
        var n = name.trim()
        RE_LEAD.find(n)?.let { if (it.groupValues[1] in CODES) n = n.substring(it.range.last + 1) }
        fun quality(s: String) = footKey(s.replace("+", " PLUS ")).split(" ").filter { it.isNotBlank() && it !in QUALITY }
        RE_TAIL.find(quality(n).joinToString(" "))?.let { if (it.groupValues[1] in CODES && name.contains(it.groupValues[1])) n = quality(n).dropLast(1).joinToString(" ") }
        return quality(n).joinToString("")
    }
    // Repère d'une chaîne dans le guide : son tvg-id, sinon son nom nettoyé
    fun slot(ch: Ch): String = ch.epgId.ifBlank { "~" + cleanChannel(ch.name) }
    fun hasBackup(ch: Ch): Boolean = extra[ch.srcIdx]?.containsKey(slot(ch)) == true

    private fun match(ch: Ch, ids: Set<String>, byName: Map<String, List<String>>): String? {
        if (ch.epgId in ids) return ch.epgId
        val found = byName[cleanChannel(ch.name)] ?: return null
        val land = codeIn(ch.name)
        fun landOf(id: String) = country(id.substringAfterLast('.', "").uppercase())
        val ok = if (land == null) found else found.filter { landOf(it).let { l -> l == null || l == land } }
        return ok.singleOrNull() ?: ok.singleOrNull { land != null && landOf(it) == land }   // doute entre deux chaînes : rien
    }

    private fun download(url: String, f: File): String? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "L'adresse doit commencer par http:// ou https://."
        val tmp = File(f.path + ".tmp")
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 60000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", IPTV_UA)
            if (c.responseCode !in 200..299) return "Guide injoignable (erreur ${c.responseCode})."
            var size = 0L
            c.inputStream.use { input -> tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; size += n; if (size > BACKUP_MAX) break; out.write(buf, 0, n) }
            } }
            if (size > BACKUP_MAX) return "Guide trop lourd : choisis celui d'un seul pays."
            if (channels(tmp) == null) return "Ce lien n'est pas un guide XMLTV."
            f.delete(); tmp.renameTo(f)
            f.parentFile?.listFiles()?.forEach { if (it.name.startsWith("epg2_") && it.name != f.name) it.delete() }
            null
        } catch (_: Exception) { "Guide injoignable." } finally { tmp.delete() }
    }

    // apply = false : simple test, l'affichage ne change pas
    @Synchronized
    fun backup(ctx: Context, live: List<Ch>, force: Boolean, apply: Boolean): Backup {
        val url = backupUrl(ctx)
        if (url.isBlank()) { extra = emptyMap(); lastSig = ""; return Backup(true, "Colle d'abord l'adresse d'un guide XMLTV.") }
        val f = File(ctx.catalogDir(), "epg2_" + url.hashCode() + ".xml")
        val error = if (force || !f.exists() || System.currentTimeMillis() - f.lastModified() > BACKUP_TTL) download(url, f) else null
        if (!f.exists()) return Backup(true, error ?: "Guide injoignable.")
        val kept = if (error != null) "$error Dernier guide gardé. " else ""
        // Seulement les chaînes sans programme en cours dans la playlist
        val wanted = live.filter { it.url != null && now(loaded[it.srcIdx]?.get(it.epgId)) == null }.distinctBy { it.srcIdx to slot(it) }
        val sig = "${f.name} ${f.lastModified()} ${wanted.map { it.srcIdx to slot(it) }.hashCode()}"
        if (!apply || sig != lastSig) {
            val guide = channels(f).orEmpty()
            val ids = guide.keys
            val byName = HashMap<String, MutableList<String>>()
            guide.forEach { (id, names) -> names.map { cleanChannel(it) }.filter { it.isNotBlank() }.distinct().forEach { byName.getOrPut(it) { ArrayList() }.add(id) } }
            val pairs = wanted.mapNotNull { ch -> (if (guide.isEmpty()) ch.epgId.ifBlank { null } else match(ch, ids, byName))?.let { ch to it } }
            val progs = parse(f, pairs.map { it.second }.toSet())
            val filled = pairs.filter { !progs[it.second].isNullOrEmpty() }
            last = Backup(false, "${filled.size} chaînes complétées, sur ${wanted.size} sans programme.")
            if (apply) { extra = filled.groupBy { it.first.srcIdx }.mapValues { (_, l) -> l.associate { slot(it.first) to progs[it.second]!! } }; lastSig = sig }
        }
        return Backup(error != null, kept + last.message)
    }

    // Chaînes annoncées en tête du guide (id -> noms) ; null si ce n'est pas un guide
    private fun channels(f: File): Map<String, List<String>>? {
        val map = HashMap<String, MutableList<String>>()
        var guide = false
        try {
            open(f).use { ins ->
                val p = android.util.Xml.newPullParser()
                p.setInput(ins, null)
                var id: String? = null
                var ev = p.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) when (p.name) {
                        "channel" -> { guide = true; id = p.getAttributeValue(null, "id"); id?.let { map.getOrPut(it) { ArrayList() } } }
                        "display-name" -> { val n = p.nextText(); id?.let { map[it]?.add(n) } }
                        "programme" -> return map
                    }
                    ev = p.next()
                }
            }
        } catch (_: Exception) {}
        return if (guide) map else null
    }

    // Guide parfois servi compressé (gzip) : on décompresse à la volée
    private fun open(f: File): java.io.InputStream {
        val bis = java.io.BufferedInputStream(f.inputStream())
        bis.mark(2)
        val b0 = bis.read(); val b1 = bis.read(); bis.reset()
        return if (b0 == 0x1f && b1 == 0x8b) java.util.zip.GZIPInputStream(bis) else bis
    }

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

    private fun parse(f: File, only: Set<String>? = null): Map<String, List<Prog>> {
        val map = HashMap<String, MutableList<Prog>>()
        val now = System.currentTimeMillis()
        val lo = now - 3L * 3600 * 1000
        val hi = now + 30L * 3600 * 1000
        try {
            val p = android.util.Xml.newPullParser()
            open(f).use { ins ->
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
                                if (only != null && ch !in only) ch = null
                                if (ch != null) { st = parseTime(p.getAttributeValue(null, "start")); sp = parseTime(p.getAttributeValue(null, "stop")) }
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

