package com.iptv.player

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/* ---------------- Goût : un seul score, pour Découverte et « Pour vous » ---------------- */
class TasteMeta(val genres: Set<Int>, val lang: String, val year: String)

class TasteItem(val group: List<Ch>) {
    val ch = group[0]
    val tv = ch.url == null
    val vote = Taste.voteKey(ch)
    val key = Taste.metaKey(ch.nk, tv)
    val folder = ch.group
    val guess = Taste.folderGenres(ch.group)
    val franchise = Taste.franchiseOf(Taste.cleanKey(ch.nk))
    val rating = ratingNum(ch.rating)?.takeIf { it <= 9.6 } ?: 0.0
    val adult = isAdult(ch.name) || isAdult(ch.group)
    val favKeys by lazy { group.map { favKey(it) } }
}
class TasteCard(val item: TasteItem, val score: Double)

// pools : goût, genre voisin, autre genre bien noté, apprentissage, secours par dossier
class TastePools(val learning: Boolean, val votes: Int, val top: List<String>, val pools: List<List<TasteCard>>)

object Taste {
    const val CARDS = 6
    const val LEARN = 8
    private const val DAY = 24L * 3600 * 1000
    val GENRES = mapOf(28 to "Action", 12 to "Aventure", 16 to "Animation", 35 to "Comédie", 80 to "Policier", 99 to "Documentaire", 18 to "Drame",
        10751 to "Familial", 14 to "Fantastique", 36 to "Histoire", 27 to "Horreur", 10402 to "Musique", 9648 to "Mystère", 10749 to "Romance",
        878 to "Science-fiction", 53 to "Thriller", 10752 to "Guerre", 37 to "Western")
    private val FROM_TV = mapOf(10759 to listOf(28, 12), 10762 to listOf(10751), 10765 to listOf(878, 14), 10768 to listOf(10752))
    private val TO_TV = mapOf(28 to 10759, 12 to 10759, 878 to 10765, 14 to 10765, 10752 to 10768, 16 to 16, 35 to 35, 80 to 80, 99 to 99, 18 to 18, 10751 to 10751, 9648 to 9648, 37 to 37)
    private val NEAR = mapOf(28 to listOf(12, 53), 12 to listOf(28, 14), 16 to listOf(10751), 35 to listOf(10749, 10751), 80 to listOf(53, 9648), 99 to listOf(36),
        18 to listOf(10749, 36), 10751 to listOf(16, 12), 14 to listOf(12, 878), 36 to listOf(18, 10752), 27 to listOf(53, 9648), 10402 to listOf(18),
        9648 to listOf(53, 80), 10749 to listOf(35, 18), 878 to listOf(14, 28), 53 to listOf(80, 9648), 10752 to listOf(36, 28), 37 to listOf(28, 12))
    private val FOLDERS = listOf("ACTION" to listOf(28), "MARVEL" to listOf(28, 878), "HORREUR" to listOf(27), "EPOUVANTE" to listOf(27), "COMEDI" to listOf(35), "COMEDY" to listOf(35),
        "ANIMATION" to listOf(16), "ANIME" to listOf(16), "THRILLER" to listOf(53), "DRAM" to listOf(18), "AVENTURE" to listOf(12), "FANTASTI" to listOf(14),
        "FICTION" to listOf(878), "FAMIL" to listOf(10751), "ENFANT" to listOf(10751), "KIDS" to listOf(10751), "DOCU" to listOf(99), "GUERRE" to listOf(10752),
        "WESTERN" to listOf(37), "ROMAN" to listOf(10749), "POLICIER" to listOf(80), "CRIME" to listOf(80))
    private val RE_YEAR = Regex("\\s*[-–]?\\s(19[3-9]\\d|20[0-3]\\d)$")
    private val RE_TAIL = Regex("(?i)(\\s+(HD|SD|CAM|VOST|FRENCH|BLURAY|WEB))+$")
    private val SMALL = setOf("le", "la", "les", "the", "un", "une", "de", "du", "des", "of", "a", "and", "et")

    fun cleanKey(nk: String): String = RE_YEAR.replace(nk, "").trim().ifBlank { nk }
    fun metaKey(nk: String, tv: Boolean): String = (if (tv) "s:" else "") + cleanKey(nk)

    /* ----- Votes marqués film (t:f:) ou série (t:s:) ----- */
    private fun mark(tv: Boolean) = if (tv) "t:s:" else "t:f:"
    fun voteKey(ch: Ch): String = mark(ch.url == null) + ch.nk
    private fun typed(v: String) = v.startsWith("t:f:") || v.startsWith("t:s:")
    fun ofType(votes: Set<String>, tv: Boolean): Set<String> = votes.filter { it.startsWith(mark(tv)) }.toSet()
    private fun metaOfVote(v: String) = metaKey(v.drop(4), v.startsWith("t:s:"))
    // Anciens votes sans type : rattachés aux films, puis aux séries, une fois chaque catalogue chargé
    fun upgrade(votes: Set<String>, films: List<Ch>, shows: List<Ch>): Set<String> {
        if (votes.all { typed(it) }) return votes
        val f = films.mapTo(HashSet()) { it.nk }; val s = shows.mapTo(HashSet()) { it.nk }
        return votes.map { v -> val nk = v.removePrefix("t:"); if (typed(v)) v else if (nk in f) mark(false) + nk else if (nk in s) mark(true) + nk else v }.toSet()
    }

    fun title(name: String): String { val t = cleanTitle(name); return RE_YEAR.replace(RE_TAIL.replace(t, ""), "").trim().ifBlank { t } }
    fun folderGenres(folder: String): Set<Int> { val k = footKey(folder); return FOLDERS.filter { k.contains(it.first) }.flatMap { it.second }.toSet() }
    fun franchiseOf(key: String): String {
        val w = key.split(" ").filter { it.length > 1 && it !in SMALL }
        return if (w.isEmpty()) key else if (w[0].length >= 6) w[0] else w.take(2).joinToString(" ")
    }

    /* ----- Titres passés (« Pas vu ») ----- */
    fun loadSkipped(ctx: Context): Set<String> = (ctx.iptvPrefs().getString("taste_skip", "") ?: "").split("\n").filter { it.isNotBlank() }.toSet()
    fun saveSkipped(ctx: Context, s: Set<String>) { ctx.iptvPrefs().edit().putString("taste_skip", s.joinToString("\n")).apply() }

    /* ----- Cache local : titre -> genres, langue, année ----- */
    private val metas = ConcurrentHashMap<String, TasteMeta>()
    private var loaded = false
    private var pauseUntil = 0L   // TMDB injoignable ou clé refusée : on n'insiste pas
    private fun metaFile(ctx: Context) = File(ctx.filesDir, "taste_meta.txt")
    private fun loadMetas(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            metaFile(ctx).takeIf { it.exists() }?.readLines()?.forEach { l ->
                val p = l.split("\t")
                if (p.size == 4) metas[p[0]] = TasteMeta(p[1].split(",").mapNotNull { it.toIntOrNull() }.toSet(), p[2], p[3])
            }
        } catch (_: Exception) {}
    }
    private fun saveMetas(ctx: Context) =
        DiskCache.write(metaFile(ctx), metas.entries.joinToString("\n") { (k, m) -> listOf(k, m.genres.joinToString(","), m.lang, m.year).joinToString("\t") })
    private fun metaOf(o: JSONObject): TasteMeta {
        val a = o.optJSONArray("genre_ids")
        val g = (0 until (a?.length() ?: 0)).map { a!!.optInt(it) }.flatMap { FROM_TV[it] ?: listOf(it) }.filter { it in GENRES }.toSet()
        return TasteMeta(g, o.optString("original_language"), o.optString("release_date").ifBlank { o.optString("first_air_date") }.take(4))
    }
    private fun paused() = System.currentTimeMillis() < pauseUntil
    // Une recherche par titre noté, vu ou favori encore inconnu
    private fun learn(ctx: Context, tmdb: String, wanted: List<Triple<String, String, Boolean>>) {
        if (tmdb.isBlank()) return
        var changed = false
        for ((key, name, tv) in wanted.filter { !metas.containsKey(it.first) }.distinctBy { it.first }.take(25)) {
            if (paused()) break
            val o = Trending.find(tmdb, title(name), tv)
            if (o == null) { pauseUntil = System.currentTimeMillis() + 60_000L; break }
            metas[key] = metaOf(o); changed = true
        }
        if (changed) saveMetas(ctx)
    }

    /* ----- Catalogue indexé une fois ----- */
    private val indexed = arrayOfNulls<List<Ch>>(2)
    private val index = arrayOf<List<TasteItem>>(emptyList(), emptyList())
    private fun indexOf(l: List<Ch>, tv: Boolean): List<TasteItem> {
        val i = if (tv) 1 else 0
        if (indexed[i] !== l) {
            index[i] = l.filter { it.group.isNotEmpty() && (if (tv) it.seriesId != null else it.url != null) }.groupBy { it.nk }.values.map { TasteItem(it) }
            indexed[i] = l
        }
        return index[i]
    }

    @Synchronized
    fun pools(ctx: Context, films: List<Ch>, shows: List<Ch>, tv: Boolean, fav: Set<String>, liked: Set<String>, disliked: Set<String>, skipped: Set<String>, rail: Boolean = false): TastePools {
        loadMetas(ctx)
        val tmdb = loadTmdbKey(ctx)
        val all = indexOf(if (tv) shows else films, tv)
        val both = all + indexOf(if (tv) films else shows, !tv)
        val mine = ofType(liked, tv)
        val votes = mine.size + ofType(disliked, tv).size
        val likedItems = all.filter { it.vote in liked }
        val rated = both.filter { it.vote in liked || it.vote in disliked }
        val favItems = if (fav.isEmpty()) emptyList() else both.filter { it.vote !in liked && it.vote !in disliked && it.favKeys.any { k -> k in fav } }
        val seen = (loadRecents(ctx, "vod").map { it to false } + loadRecents(ctx, "series").map { it to true })
            .map { (r, s) -> val n = r.name.substringBefore(" · "); Triple(metaKey(normKey(n), s), n, s) }.distinctBy { it.first }.sortedByDescending { it.third == tv }
        learn(ctx, tmdb, (rated + favItems).map { Triple(it.key, it.ch.name, it.tv) } + seen)

        // Poids par genre : J'aime +2, Pas pour moi -1,5, favori ou déjà vu +1. Moitié quand le titre est de l'autre type.
        val w = HashMap<Int, Double>()
        val counted = HashSet<String>()
        val byKey = HashMap<String, TasteItem>(); both.forEach { byKey.putIfAbsent(it.key, it) }
        fun add(key: String, weight: Double) {
            if (!counted.add(key)) return
            val n = if (key.startsWith("s:") == tv) weight else weight / 2
            val g = metas[key]?.genres.orEmpty()
            if (g.isNotEmpty()) g.forEach { w[it] = (w[it] ?: 0.0) + n } else byKey[key]?.guess.orEmpty().forEach { w[it] = (w[it] ?: 0.0) + n / 2 }
        }
        liked.filter { typed(it) }.forEach { add(metaOfVote(it), 2.0) }
        disliked.filter { typed(it) }.forEach { add(metaOfVote(it), -1.5) }
        favItems.forEach { add(it.key, 1.0) }
        seen.forEach { add(it.first, 1.0) }
        val langs = liked.filter { typed(it) }.mapNotNull { metas[metaOfVote(it)]?.lang?.ifBlank { null } }
        val french = langs.count { it == "fr" } * 2 > langs.size
        val top = if (mine.isEmpty()) emptyList() else w.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(2).map { it.key }

        // Une recherche par genre fort ; seuls les titres du catalogue sont retenus
        if (tmdb.isNotBlank()) {
            var changed = false
            for (g in top) {
                if (paused()) break
                val code = if (tv) TO_TV[g] ?: continue else g
                val res = Trending.byGenre(ctx, tmdb, code, tv, 1 + (votes / 10) % 5, DAY)
                if (res == null) { pauseUntil = System.currentTimeMillis() + 60_000L; break }
                res.forEach { o ->
                    listOf("title", "name", "original_title", "original_name").map { o.optString(it) }.filter { it.isNotBlank() }
                        .map { metaKey(normKey(it), tv) }.distinct().filter { it in byKey && metas[it]?.genres.isNullOrEmpty() }
                        .forEach { metas[it] = metaOf(o); changed = true }
                }
            }
            if (changed) saveMetas(ctx)
        }

        val adultOk = likedItems.any { it.adult }
        val seenKeys = seen.map { it.first }.toSet()
        val cands = all.filter {
            it.vote !in liked && it.vote !in disliked && it.vote !in skipped && (!it.adult || adultOk) &&
                (!rail || (it.key !in seenKeys && (fav.isEmpty() || it.favKeys.none { k -> k in fav })))
        }
        fun known(i: TasteItem) = !metas[i.key]?.genres.isNullOrEmpty()
        fun genres(i: TasteItem): Set<Int> = metas[i.key]?.genres.orEmpty().ifEmpty { i.guess }
        fun score(i: TasteItem): Double {
            val s = genres(i).sumOf { w[it] ?: 0.0 }
            return (if (known(i)) s else s / 2) + (if (french && metas[i.key]?.lang == "fr") 0.5 else 0.0)
        }
        val order = compareByDescending<TasteCard> { it.score }.thenByDescending { it.item.rating }   // la note ne fait que départager
        val near = top.flatMap { NEAR[it].orEmpty() }.toSet() - top.toSet()
        val cards = cands.map { TasteCard(it, score(it)) }
        val (sure, guessed) = cards.filter { c -> c.score > 0 && genres(c.item).any { it in top } }.sortedWith(order).partition { known(it.item) }
        val taste = if (sure.size >= CARDS) sure else sure + guessed
        val side = cards.filter { c -> genres(c.item).let { g -> g.any { it in near } && g.none { it in top } } && c.score >= 0 }.sortedWith(order)
        val other = cards.filter { c -> genres(c.item).none { it in top || it in near } && c.score >= 0 }
            .sortedWith(compareByDescending<TasteCard> { genres(it.item).isNotEmpty() }.thenByDescending { it.item.rating })
        val learning = votes < LEARN || mine.isEmpty()
        return TastePools(learning, votes, top.mapNotNull { GENRES[it] }, listOf(taste, side, other, if (learning) lessons(cards) else emptyList(), guessed))
    }

    // Apprentissage : un titre bien noté par grand dossier, genres variés d'abord
    private fun lessons(cards: List<TasteCard>): List<TasteCard> {
        val met = HashSet<Int>()
        val folders = cards.groupBy { it.item.folder }.values.sortedByDescending { it.size }
            .map { f -> f.sortedByDescending { it.item.rating }.take(20).shuffled() }
        val (fresh, rest) = folders.partition { f -> f[0].item.guess.any { met.add(it) } }
        val lines = fresh + rest
        return (0 until 20).flatMap { r -> lines.mapNotNull { it.getOrNull(r) } }
    }

    // Remplit les places vides : 4 goût, 1 voisin, 1 autre genre. Jamais 6 du même dossier ni de la même franchise.
    fun fill(cards: List<TasteCard?>, p: TastePools, gone: Map<Int, Double>, shown: Map<String, Int>): List<TasteCard?> {
        val out = cards.toMutableList()
        for (i in out.indices) {
            if (out[i] != null) continue
            val kind = if (p.learning) 3 else if (i < 4) 0 else i - 3
            val order = (listOf(kind) + listOf(0, 4, 1, 2)).distinct()
            search@ for (k in order) {
                val pool = if (k == 3) p.pools[3].sortedBy { shown[it.item.folder] ?: 0 } else p.pools[k]
                for ((maxFolder, maxFranchise) in listOf((if (p.learning) 1 else 2) to 1, 3 to 1, 5 to 2)) {
                    val on = out.filterNotNull()
                    val ok = pool.asSequence().filter { c ->
                        on.none { it.item.vote == c.item.vote } && on.count { it.item.folder == c.item.folder } < maxFolder &&
                            on.count { it.item.franchise == c.item.franchise } < maxFranchise
                    }
                    val old = gone[i]
                    val c = if (old != null && k != 3) ok.minByOrNull { abs(it.score - old) } else ok.firstOrNull()
                    if (c != null) { out[i] = c; break@search }
                }
            }
        }
        return out
    }

    // Rangée « Pour vous » d'un type : même score, sans ce qui est déjà vu ou en favori
    fun rail(ctx: Context, films: List<Ch>, shows: List<Ch>, tv: Boolean, fav: Set<String>, liked: Set<String>, disliked: Set<String>, skipped: Set<String>): List<List<Ch>> {
        if ((if (tv) shows else films).isEmpty() || ofType(liked, tv).isEmpty()) return emptyList()
        val n = HashMap<String, Int>()
        return pools(ctx, films, shows, tv, fav, liked, disliked, skipped, rail = true).pools[0]
            .filter { c -> val k = c.item.franchise; n[k] = (n[k] ?: 0) + 1; n[k]!! <= 2 }.take(18).map { it.item.group }
    }
}
