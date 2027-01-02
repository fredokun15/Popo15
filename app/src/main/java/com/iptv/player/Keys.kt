package com.iptv.player

import java.net.URLEncoder

/* ---------------- Clés stables (fonctions pures, testées) ---------------- */

private val RE_XTREAM = Regex("^(https?://.+)/(live|movie|series)/[^/]+/[^/]+/([^/?#]+?)(?:\\.[A-Za-z0-9]+)?$")

// "movie:123@http://serveur:80" : type + id + serveur, sans identifiant ni mot de passe.
// Les adresses Stalker internes n'en contiennent pas : elles servent de clé telles quelles.
fun urlKey(url: String): String =
    RE_XTREAM.find(url)?.destructured?.let { (host, type, id) -> "$type:$id@$host" } ?: url

fun favKey(ch: Ch): String = ch.url?.let { urlKey(it) } ?: "serie:${ch.nk}"

// "live", "vod" ou "series"
fun kindOf(ch: Ch): String {
    val u = ch.url ?: return "series"
    return when {
        u.startsWith("stalkerseries://") -> "series"
        u.startsWith("stalkervod://") -> "vod"
        u.startsWith("stalker://") -> "live"
        else -> when (RE_XTREAM.find(u)?.groupValues?.get(2)) { "movie" -> "vod"; "series" -> "series"; else -> "live" }
    }
}

// Goûts : par titre, donc valables quelle que soit la playlist
fun tasteKey(ch: Ch): String = "t:" + ch.nk

private val RE_NEWKEY = Regex("^(live|movie|series):.*")
private fun isLegacyFav(k: String) = !RE_NEWKEY.matches(k) && !k.startsWith("stalker")
private fun legacyKey(ch: Ch): String = ch.streamId?.takeIf { it.isNotBlank() } ?: ch.nk

// Anciens favoris : adresse complète -> clé (les identifiants disparaissent au passage)
fun normalizeFavs(raw: Set<String>): Set<String> = raw.map { if (it.startsWith("http")) urlKey(it) else it }.toSet()

// Favoris notés avec un simple numéro : rattachés aux chaînes dès qu'elles sont chargées
fun upgradeFavs(fav: Set<String>, live: List<Ch>): Set<String> {
    val old = fav.filter { isLegacyFav(it) }.toSet()
    if (old.isEmpty()) return fav
    val hits = live.filter { legacyKey(it) in old }
    return fav - hits.map { legacyKey(it) }.toSet() + hits.map { favKey(it) }
}

fun normalizeTastes(raw: Set<String>): Set<String> =
    raw.map { if (it.startsWith("t:") || it.all { c -> c.isDigit() }) it else "t:$it" }.toSet()

fun upgradeTastes(set: Set<String>, films: List<Ch>): Set<String> {
    val old = set.filter { !it.startsWith("t:") }.toSet()
    if (old.isEmpty()) return set
    val out = set.toMutableSet()
    films.forEach { c -> val id = c.streamId; if (id != null && id in old && out.remove(id)) out.add(tasteKey(c)) }
    return out
}

// Réécrit une adresse enregistrée quand le serveur ou les identifiants de la playlist changent
fun remapUrl(u: String, old: Cfg, new: Cfg): String {
    if (old.kind == "stalker") return u.replace("://${old.host}#", "://${new.host}#")
    fun part(c: Cfg) = "/" + URLEncoder.encode(c.user, "UTF-8") + "/" + URLEncoder.encode(c.pass, "UTF-8") + "/"
    if (!u.startsWith(old.host + "/") || !u.contains(part(old))) return u
    return new.host + u.removePrefix(old.host).replaceFirst(part(old), part(new))
}
fun remapKey(k: String, old: Cfg, new: Cfg): String = when {
    old.kind == "stalker" -> k.replace("://${old.host}#", "://${new.host}#")
    k.endsWith("@" + old.host) -> k.removeSuffix("@" + old.host) + "@" + new.host
    else -> k
}

/* ---------------- Suivi des séries ---------------- */
data class Follow(
    val seriesId: String, val src: String, val name: String, val cover: String,
    val lastKey: String = "",      // dernier épisode lancé (clé stable)
    val next: String = "",         // prochain épisode disponible dans la playlist
    val nextDate: String = "",     // prochaine diffusion annoncée (aaaa-mm-jj)
    val status: String = "", val checkedAt: Long = 0L, val seenAt: Long = 0L
)
fun episodeLabel(ep: Ch): String = (if (ep.group.startsWith("Saison")) ep.group + " · " else "") + ep.name.substringBefore(" · ")

// Épisode qui suit le dernier lancé, saisons enchaînées ; "" si on est à jour
fun nextEpisode(d: SeriesData, lastKey: String): String {
    val all = d.seasons.flatMap { d.episodesBySeason[it] ?: emptyList() }
    if (all.isEmpty()) return ""
    if (lastKey.isEmpty()) return episodeLabel(all[0])
    val i = all.indexOfFirst { favKey(it) == lastKey }
    return if (i < 0) "" else all.getOrNull(i + 1)?.let { episodeLabel(it) } ?: ""
}
fun sortFollows(l: List<Follow>, today: String): List<Follow> =
    l.sortedWith(compareBy<Follow>({ if (it.next.isNotEmpty()) 0 else 1 }, { if (it.nextDate >= today && it.nextDate.isNotEmpty()) it.nextDate else "9999" }).thenByDescending { it.seenAt })
