package com.iptv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import androidx.media3.common.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

@Composable
fun MainScreen(sources: List<Cfg>, reloadKey: Int, onManageSources: () -> Unit) {
    val ctx = LocalContextSafe()
    val scope = rememberCoroutineScope()
    val memCache = remember(reloadKey) { mutableStateMapOf<String, List<Ch>>() }   // vidé quand une playlist change
    var section by remember { mutableStateOf("home") }
    // Chaque section a ses propres données : rien ne peut se mélanger d'un onglet à l'autre
    val curSec = when (section) { "home" -> "vod"; "foot" -> "live"; else -> section }
    val busySecs = remember(reloadKey) { mutableStateMapOf<String, Boolean>() }
    val updSecs = remember(reloadKey) { mutableStateMapOf<String, Boolean>() }    // recherche de nouveautés en fond
    val doneSecs = remember(reloadKey) { mutableStateMapOf<String, Boolean>() }
    val secErrors = remember(reloadKey) { mutableStateMapOf<String, String>() }
    val secJobs = remember(reloadKey) { HashMap<String, Job>() }
    val xtCats = remember(reloadKey) { mutableStateMapOf<String, Map<Int, List<Cat>>>() }
    val stCats = remember(reloadKey) { mutableStateMapOf<String, Map<Int, List<Pair<String, String>>>>() }
    val items: List<Ch> = memCache[curSec] ?: emptyList()
    val catalogLoading = busySecs[curSec] == true
    val loading = memCache[curSec] == null && doneSecs[curSec] != true
    val loadError = secErrors[curSec]
    val xtreamCats = xtCats[curSec] ?: emptyMap()
    val stalkerCatList = stCats[curSec] ?: emptyMap()
    var selCat by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf<Ch?>(null) }
    var vodInfo by remember { mutableStateOf<Ch?>(null) }
    var seriesData by remember { mutableStateOf<SeriesData?>(null) }
    var seriesLoading by remember { mutableStateOf(false) }
    var playQueue by remember { mutableStateOf<List<Ch>?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var previewCh by remember { mutableStateOf<Ch?>(null) }
    var previewGroup by remember { mutableStateOf<List<Ch>?>(null) }
    var srcFilter by remember { mutableStateOf(-1) } // -1 = toutes les playlists
    var copyLoading by remember { mutableStateOf(false) }
    var seriesCh by remember { mutableStateOf<Ch?>(null) }      // série ouverte (pour le suivi)
    var follows by remember { mutableStateOf(loadFollows(ctx)) }
    var showCatSettings by remember { mutableStateOf(false) }
    var hiddenCats by remember(section) { mutableStateOf(loadHidden(ctx, section)) }
    var favCats by remember(section) { mutableStateOf(loadFavCats(ctx, section)) }
    var catOrder by remember(section) { mutableStateOf(loadCatOrder(ctx, section)) }
    var favCh by remember { mutableStateOf(loadFavCh(ctx)) }
    val initTastes = remember { loadTastes(ctx) }
    var likedKeys by remember { mutableStateOf(initTastes.first) }
    var dislikedKeys by remember { mutableStateOf(initTastes.second) }
    var skippedKeys by remember { mutableStateOf(Taste.loadSkipped(ctx)) }
    var discover by remember { mutableStateOf(false) }
    var trendMovies by remember { mutableStateOf<List<TrendItem>>(emptyList()) }
    var trendTv by remember { mutableStateOf<List<TrendItem>>(emptyList()) }
    var searchByActor by remember { mutableStateOf(false) }
    var actorTitles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actorSearching by remember { mutableStateOf(false) }
    var qualityList by remember { mutableStateOf<List<Ch>?>(null) }
    var playingPlot by remember { mutableStateOf("") }
    var vodGroup by remember { mutableStateOf<List<Ch>?>(null) }
    var showFavOnly by remember { mutableStateOf(false) }
    var recentsVer by remember { mutableIntStateOf(0) }
    var epgReady by remember { mutableIntStateOf(0) }
    var guideVer by remember(reloadKey) { mutableIntStateOf(0) }      // guide des playlists lu
    var backupOn by remember { mutableStateOf(EpgStore.backupOn(ctx)) }
    var backupUrl by remember { mutableStateOf(EpgStore.backupUrl(ctx)) }
    var backupBusy by remember { mutableStateOf(false) }
    var backupTest by remember { mutableStateOf(false) }
    var backupRes by remember { mutableStateOf<EpgStore.Backup?>(null) }
    val homeScroll = rememberLazyListState()   // on retrouve sa place dans l'Accueil après une lecture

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

    suspend fun fetchSection(sec: String, mode: Load, quiet: Boolean = false): List<String> = coroutineScope {
        val res = arrayOfNulls<List<Ch>>(sources.size)
        val errors = ArrayList<String>()
        val hiddenAtStart = loadHidden(ctx, sec)
        var lastPublish = 0L
        // Affichage progressif, au plus une fois par seconde pour ne pas saccader
        fun publish(final: Boolean) {
            if (quiet && (!final || errors.isNotEmpty())) return   // mise à jour de fond : un seul remplacement, à la fin
            val now = System.currentTimeMillis()
            if (!final && memCache[sec] != null && now - lastPublish < 1000) return
            val merged = ArrayList<Ch>(); res.forEach { l -> if (l != null) merged.addAll(l) }
            val shown = memCache[sec]
            if (final) {
                if (merged.isEmpty() && errors.isNotEmpty() && !shown.isNullOrEmpty()) return   // panne : on garde l'affichage
            } else if (merged.isEmpty() || merged.size < (shown?.size ?: 0)) return
            lastPublish = now
            val out = if (sec == "live") merged else { val h = loadHidden(ctx, sec); merged.filter { it.group !in h } }
            if (quiet && out == shown) return   // rien de neuf : l'écran ne bouge pas
            memCache[sec] = out
        }
        sources.mapIndexed { idx, src ->
            launch {
                if (!src.enabled) return@launch   // playlist désactivée : ignorée
                val sname = src.name.ifEmpty { "Source ${idx + 1}" }
                // Le titre normalisé est calculé ici, en arrière-plan, plutôt qu'à l'affichage
                fun tag(l: List<Ch>) = l.map { c -> c.copy(srcIdx = idx, sourceName = sname).also { it.nk } }
                try {
                    if (sec == "live") {
                        res[idx] = withContext(Dispatchers.IO) {
                            tag(if (src.kind == "stalker") Stalker.loadLive(ctx, src, mode).second else Api.loadLive(ctx, src, mode).second)
                        }
                        publish(false)
                    } else {
                        val acc = ArrayList<Ch>()
                        val loaders: List<() -> List<Ch>>
                        if (src.kind == "stalker") {
                            val cats = withContext(Dispatchers.IO) { Stalker.categories(ctx, src, sec, mode) }
                            stCats[sec] = (stCats[sec] ?: emptyMap()) + (idx to cats)
                            loaders = cats.filter { it.second !in hiddenAtStart }.map { (id, t) ->
                                { if (sec == "vod") Stalker.loadVodCategory(ctx, src, id, t, mode) else Stalker.loadSeriesCategory(ctx, src, id, t, mode) }
                            }
                        } else {
                            val cats = withContext(Dispatchers.IO) { Api.categoryList(ctx, src, sec, mode) }
                            xtCats[sec] = (xtCats[sec] ?: emptyMap()) + (idx to cats)
                            loaders = cats.filter { it.name !in hiddenAtStart }.map { c -> { Api.streamsFor(ctx, src, sec, c, mode) } }
                        }
                        for (batch in loaders.chunked(if (src.kind == "stalker") 4 else 6)) {
                            batch.map { l -> async(Dispatchers.IO) { try { tag(l()) } catch (_: Exception) { emptyList() } } }
                                .awaitAll().forEach { acc.addAll(it) }
                            res[idx] = acc.toList()
                            publish(false)
                        }
                    }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { errors.add("$sname : ${e.message ?: "chargement impossible"}") }
            }
        }.joinAll()
        publish(true)
        errors.distinct()
    }
    // Réactive une catégorie masquée : ne charge que celle-là, depuis le disque
    fun loadOneCat(sec: String, title: String) {
        if (title.isEmpty() || memCache[sec]?.any { it.group == title } == true) return
        sources.forEachIndexed { idx, src ->
            if (!src.enabled) return@forEachIndexed
            val sname = src.name.ifEmpty { "Source ${idx + 1}" }
            val st = stCats[sec]?.get(idx)?.firstOrNull { it.second == title }
            val xt = xtCats[sec]?.get(idx)?.firstOrNull { it.name == title }
            if (st == null && xt == null) return@forEachIndexed
            scope.launch {
                val add = withContext(Dispatchers.IO) {
                    try {
                        (if (xt != null) Api.streamsFor(ctx, src, sec, xt, Load.DISK)
                         else if (sec == "vod") Stalker.loadVodCategory(ctx, src, st!!.first, title, Load.DISK)
                         else Stalker.loadSeriesCategory(ctx, src, st!!.first, title, Load.DISK))
                            .map { c -> c.copy(srcIdx = idx, sourceName = sname).also { it.nk } }
                    } catch (_: Exception) { emptyList() }
                }
                val cur = memCache[sec] ?: emptyList()
                if (title !in loadHidden(ctx, sec) && cur.none { it.group == title && it.srcIdx == idx }) memCache[sec] = cur + add
            }
        }
    }
    // Charge une section si besoin. Changer d'onglet n'interrompt plus le chargement : il se termine en fond.
    fun ensureSection(sec: String, force: Boolean = false) {
        if (!force && (doneSecs[sec] == true || busySecs[sec] == true)) return
        secJobs[sec]?.cancel(); updSecs[sec] = false
        busySecs[sec] = true
        secErrors.remove(sec)
        val hiddenBefore = loadHidden(ctx, sec)
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            val staleBefore = DiskCache.stale.get()
            val errs = fetchSection(sec, if (force) Load.FORCE else Load.DISK)
            if (secJobs[sec] !== job) return@launch
            if (memCache[sec].isNullOrEmpty() && errs.isNotEmpty()) secErrors[sec] = errs.joinToString(" · ")
            doneSecs[sec] = true; busySecs[sec] = false
            if (sec != "live") (hiddenBefore - loadHidden(ctx, sec)).forEach { loadOneCat(sec, it) }
            // Le catalogue enregistré est affiché ; s'il a plus de 48 h, les nouveautés arrivent en arrière-plan
            if (!force && DiskCache.stale.get() != staleBefore) {
                val hiddenThen = loadHidden(ctx, sec)
                updSecs[sec] = true
                try { fetchSection(sec, Load.FRESH, quiet = true) } finally { if (secJobs[sec] === job) updSecs[sec] = false }
                if (sec != "live") (hiddenThen - loadHidden(ctx, sec)).forEach { loadOneCat(sec, it) }
            }
        }
        secJobs[sec] = job
        job.start()
    }
    // Après un réglage groupé (tout afficher, francophones…) : relit le disque avec les nouveaux choix
    fun reloadVisible(sec: String) {
        secJobs[sec]?.cancel(); busySecs[sec] = false; updSecs[sec] = false; doneSecs[sec] = false
        ensureSection(sec)
    }
    fun openSection(force: Boolean = false) {
        seriesData = null; selCat = ""; previewCh = null
        if (section == "home" && force) listOf("vod", "series").forEach { ensureSection(it, true) }
        else ensureSection(curSec, force)
    }
    // Masque des catégories : retire leurs titres de la mémoire (ils restent sur le disque)
    fun dropCats(sec: String, titles: Set<String>) {
        memCache[sec]?.let { l -> memCache[sec] = l.filter { it.group !in titles } }
    }
    fun updateFollow(f: Follow) {
        follows = (listOf(f) + follows.filter { it.seriesId != f.seriesId || it.src != f.src }).take(60); saveFollows(ctx, follows)
    }
    fun followOf(c: Ch?): Follow? = c?.let { x -> follows.firstOrNull { it.seriesId == x.seriesId && it.src == srcTag(srcOf(x)) } }
    fun fetchSeries(ch: Ch): SeriesData {
        val src = srcOf(ch)
        val d = if (src.kind == "stalker") Stalker.seriesInfo(ctx, src, ch.seriesId!!, ch.name, ch.logo)
        else Api.seriesInfo(src, ch.seriesId!!, ch.name, ch.rating)
        // Les épisodes se lisent sur la playlist de la copie choisie
        return d.copy(episodesBySeason = d.episodesBySeason.mapValues { (_, l) -> l.map { it.copy(srcIdx = ch.srcIdx, sourceName = ch.sourceName) } })
    }
    // Lecture lancée (ou épisode enchaîné) : historique + suivi de la série
    fun onPlayed(ch: Ch) {
        if (ch.url == null) return
        val sc = seriesCh; val d = seriesData
        // Un épisode est retenu sous le nom de sa série : "Ligne 9 · Saison 2 · E4"
        val shown = if (kindOf(ch) == "series" && sc != null && d != null) ch.copy(name = sc.name.replace(" · ", " ") + " · " + episodeLabel(ch), logo = d.cover.ifEmpty { sc.logo }.ifEmpty { ch.logo }) else ch
        pushRecent(ctx, kindOf(ch), shown, srcOf(ch)); recentsVer++
        if (kindOf(ch) == "series" && sc != null && d != null) {
            val key = favKey(ch)
            val base = followOf(sc) ?: Follow(sc.seriesId!!, srcTag(srcOf(sc)), sc.name, d.cover.ifEmpty { sc.logo })
            updateFollow(base.copy(lastKey = key, next = nextEpisode(d, key), seenAt = System.currentTimeMillis()))
        }
    }
    fun toggleFollow() {
        val sc = seriesCh ?: return; val d = seriesData ?: return
        val f = followOf(sc)
        if (f != null) { follows = follows - f; saveFollows(ctx, follows) }
        else updateFollow(Follow(sc.seriesId!!, srcTag(srcOf(sc)), sc.name, d.cover.ifEmpty { sc.logo }, next = nextEpisode(d, ""), seenAt = System.currentTimeMillis()))
    }
    fun toggleFav(c: Ch) {
        if (c.url == null) return
        val k = favKey(c); favCh = if (k in favCh) favCh - k else favCh + k; saveFavCh(ctx, favCh)
    }
    fun openPlayer(ch: Ch, queue: List<Ch>? = null, qualities: List<Ch>? = null, plot: String = "") {
        playQueue = queue
        qualityList = qualities
        playingPlot = plot
        onPlayed(ch)
        playing = ch
    }
    fun onItem(ch: Ch, queue: List<Ch>? = null, qualities: List<Ch>? = null) {
        when {
            ch.seriesId != null -> {
                seriesLoading = true
                seriesCh = ch
                scope.launch {
                    val d = withContext(Dispatchers.IO) { try { fetchSeries(ch) } catch (_: Exception) { null } }
                    seriesData = d ?: SeriesData(ch.name, "", ch.rating, "", ch.logo, "", "", emptyList(), emptyMap())
                    val f = followOf(ch)
                    if (d != null && f != null && d.seasons.isNotEmpty()) {
                        follows = follows.map { if (it === f) f.copy(next = nextEpisode(d, f.lastKey)) else it }; saveFollows(ctx, follows)
                    }
                    seriesLoading = false
                }
            }
            kindOf(ch) == "vod" -> { vodInfo = ch; vodGroup = qualities }
            else -> openPlayer(ch, queue, qualities)
        }
    }
    // Autre copie de la série ouverte : recharge ses épisodes sans quitter la fiche
    fun openSeriesCopy(c: Ch) {
        if (copyLoading) return
        val before = seriesData
        copyLoading = true
        scope.launch {
            val d = withContext(Dispatchers.IO) { try { fetchSeries(c) } catch (_: Exception) { null } }
            copyLoading = false
            if (seriesData !== before) return@launch   // fiche fermée entre-temps
            if (d == null || d.seasons.isEmpty()) android.widget.Toast.makeText(ctx, "Cette copie n'a pas d'épisodes disponibles.", android.widget.Toast.LENGTH_SHORT).show()
            else { seriesCh = c; seriesData = d }
        }
    }
    fun trendMatch(t: TrendItem, tv: Boolean): Ch? {
        val k = normKey(t.title)
        return memCache[if (tv) "series" else "vod"]?.firstOrNull { it.nk == k }
    }
    fun openTrend(t: TrendItem, tv: Boolean) {
        val m = trendMatch(t, tv)
        if (m != null) onItem(m, null, listOf(m))
        else android.widget.Toast.makeText(ctx, "« ${t.title} » n'est pas dans ton catalogue", android.widget.Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(Unit) {
        val key = loadTmdbKey(ctx)
        if (key.isNotBlank()) {
            trendMovies = withContext(Dispatchers.IO) { Trending.fetch(ctx, key, "movie") }
            trendTv = withContext(Dispatchers.IO) { Trending.fetch(ctx, key, "tv") }
        }
    }
    // Recherche par acteur (via TMDB), avec anti-rebond
    LaunchedEffect(search, searchByActor) {
        if (searchByActor && search.trim().length >= 2) {
            val key = loadTmdbKey(ctx)
            if (key.isBlank()) { actorTitles = emptySet(); actorSearching = false; return@LaunchedEffect }
            actorSearching = true
            kotlinx.coroutines.delay(500)
            val res = withContext(Dispatchers.IO) { Trending.actorTitles(ctx, key, search.trim()) }
            actorTitles = res; actorSearching = false
        } else { actorTitles = emptySet(); actorSearching = false }
    }
    // Recherche plein écran : dans tous les catalogues déjà en mémoire, calculée hors de l'affichage
    val query = search.trim()
    var hits by remember { mutableStateOf<List<SearchBlock>>(emptyList()) }
    var hitsFor by remember { mutableStateOf("") }          // saisie à laquelle correspondent les résultats
    var searchPick by remember { mutableStateOf("") }       // puce d'affinage : "", type ou "src:n"
    var searchMore by remember { mutableStateOf<Set<String>>(emptySet()) }
    val searchScroll = rememberLazyListState()
    LaunchedEffect(showSearch, query.length >= 2, searchByActor, reloadKey) {
        if (showSearch && query.length >= 2) (if (searchByActor) listOf("vod", "series") else listOf("live", "vod", "series")).forEach { ensureSection(it) }
    }
    LaunchedEffect(query, searchByActor) { searchPick = ""; searchMore = emptySet(); if (hits.isNotEmpty()) searchScroll.scrollToItem(0) }
    LaunchedEffect(showSearch, query, searchByActor, actorTitles, memCache["live"], memCache["vod"], memCache["series"]) {
        if (!showSearch || query.length < 2) { hits = emptyList(); hitsFor = ""; return@LaunchedEffect }
        kotlinx.coroutines.delay(300)
        val lists = listOf("live", "vod", "series").map { it to (memCache[it] ?: emptyList()) }
        val byActor = searchByActor; val titles = actorTitles
        hits = withContext(Dispatchers.Default) {
            lists.filter { !byActor || it.first != "live" }.mapNotNull { (sec, l) ->
                val found = l.filter { (if (byActor) it.nk in titles else it.name.contains(query, true)) && !(sec == "live" && isDivider(it.name)) }
                val bySrc = found.groupBy { it.srcIdx }.toSortedMap().map { (i, c) -> i to c.groupBy { it.nk.ifEmpty { it.name } }.values.toList() }
                if (bySrc.isEmpty()) null else SearchBlock(sec, bySrc)
            }
        }
        hitsFor = "$byActor|$query"
    }
    var pendingCat by remember { mutableStateOf("") }
    LaunchedEffect(section, reloadKey) { openSection(); if (pendingCat.isNotEmpty()) { selCat = pendingCat; pendingCat = "" } }
    LaunchedEffect(selCat, section) {
        if (selCat.isNotEmpty() && (section == "vod" || section == "series")) loadOneCat(section, selCat)
    }
    // Accueil : les séries se chargent en fond après les films. Le Live attend qu'on l'ouvre.
    LaunchedEffect(section, doneSecs["vod"]) { if (section == "home" && doneSecs["vod"] == true) ensureSection("series") }
    LaunchedEffect(discover, reloadKey) { if (discover) listOf("vod", "series").forEach { ensureSection(it) } }
    // Guide TV : une fois toutes les chaînes reçues
    LaunchedEffect(section, doneSecs["live"]) {
        if (section == "live" && doneSecs["live"] == true) {
            val srcs = items.map { it.srcIdx }.distinct()
            withContext(Dispatchers.IO) {
                srcs.forEach { i -> try { EpgStore.ensure(ctx, sources.getOrElse(i) { sources.first() }, i, false) } catch (_: Exception) {} }
            }
            epgReady++; guideVer++
        }
    }
    // Guide de secours : après celui des playlists, et seulement s'il est activé avec une adresse
    suspend fun runBackup(force: Boolean) {
        val live = memCache["live"] ?: return
        backupBusy = true
        try {
            val on = backupOn
            backupRes = withContext(Dispatchers.IO) { EpgStore.backup(ctx, live, force, on) }
            if (on) {
                val out = withContext(Dispatchers.IO) { live.map { if (it.epgId.isBlank() && EpgStore.hasBackup(it)) it.copy(epgId = EpgStore.slot(it)).also { c -> c.nk } else it } }
                if (memCache["live"] === live && out != live) memCache["live"] = out
                epgReady++
            }
        } finally { backupBusy = false }
    }
    LaunchedEffect(section, guideVer, backupOn, backupUrl, memCache["live"]) {
        if (section == "live" && guideVer > 0 && backupOn && backupUrl.isNotBlank() && !backupTest) runBackup(false)
    }
    // Anciens favoris et goûts : rattachés au bon contenu dès que le catalogue est là
    LaunchedEffect(doneSecs["live"]) {
        if (doneSecs["live"] == true) { val n = upgradeFavs(favCh, memCache["live"] ?: emptyList()); if (n != favCh) { favCh = n; saveFavCh(ctx, n) } }
    }
    LaunchedEffect(doneSecs["vod"]) {
        if (doneSecs["vod"] == true) {
            val films = memCache["vod"] ?: emptyList()
            val l = upgradeTastes(likedKeys, films); val d = upgradeTastes(dislikedKeys, films)
            if (l != likedKeys || d != dislikedKeys) { likedKeys = l; dislikedKeys = d; saveTastes(ctx, l, d) }
        }
    }
    LaunchedEffect(doneSecs["vod"], doneSecs["series"]) {
        if (doneSecs["vod"] == true) {
            val films = memCache["vod"] ?: emptyList(); val shows = if (doneSecs["series"] == true) memCache["series"] ?: emptyList() else emptyList()
            val l = Taste.upgrade(likedKeys, films, shows); val d = Taste.upgrade(dislikedKeys, films, shows); val k = Taste.upgrade(skippedKeys, films, shows)
            if (l != likedKeys || d != dislikedKeys) { likedKeys = l; dislikedKeys = d; saveTastes(ctx, l, d) }
            if (k != skippedKeys) { skippedKeys = k; Taste.saveSkipped(ctx, k) }
        }
    }
    // Séries suivies : une fois par jour, nouveaux épisodes dans la playlist + prochaine diffusion
    LaunchedEffect(section, follows.size) {
        if (section != "home" && section != "series") return@LaunchedEffect
        val day = 24L * 3600 * 1000
        for (f in follows.filter { System.currentTimeMillis() - it.checkedAt > day }) {
            val i = sources.indexOfFirst { srcTag(it) == f.src && it.enabled }
            if (i < 0) continue
            val (d, t) = withContext(Dispatchers.IO) {
                val d = try { fetchSeries(Ch(f.name, f.cover, "", null, seriesId = f.seriesId, srcIdx = i)) } catch (_: Exception) { null }
                d to (try { Tv.lookup(f.name) } catch (_: Exception) { null })
            }
            follows = follows.map { c ->
                if (c.seriesId != f.seriesId || c.src != f.src) c
                else c.copy(next = if (d != null && d.seasons.isNotEmpty()) nextEpisode(d, c.lastKey) else c.next,
                    nextDate = t?.nextDate ?: c.nextDate, status = t?.status ?: c.status,
                    checkedAt = if (d != null || t != null) System.currentTimeMillis() else c.checkedAt)
            }
            saveFollows(ctx, follows)
        }
    }

    if (playing != null) {
        val liveCatsForPlayer = remember(items, hiddenCats, section) {
            if (curSec != "live") null
            else items.filter { it.group.isNotEmpty() && it.group !in hiddenCats }
                .groupBy { it.group }
                .map { (cat, chs) -> cat to chs.groupBy { it.nk }.map { it.value[0] } }
                .sortedBy { it.first.lowercase() }
        }
        PlayerScreen(
            playing!!, resumable = kindOf(playing!!) != "live", cfg = srcOf(playing!!),
            playlist = playQueue, qualities = qualityList, liveCats = liveCatsForPlayer, favUrls = favCh, plot = playingPlot,
            urlFor = { c -> urlFor(c) }, liveVariants = { c -> copiesOf(memCache["live"], c) },
            onFav = { c -> toggleFav(c) },
            onNext = { c -> if (kindOf(c) == "series") onPlayed(c) }
        ) { playing = null }
        return
    }
    if (vodInfo != null) {
        val cur = vodInfo!!; val known = memCache["vod"] ?: vodGroup
        val copies = remember(cur, known) { copiesOf(known, cur) }
        VodInfoScreen(cur, srcOf(cur), resumed = percentOf(ctx, cur) in 1..99, fav = favKey(cur) in favCh, onFav = { toggleFav(cur) },
            onPlay = { plot -> vodInfo = null; openPlayer(cur, null, copies, plot) }, copies = copies, onCopy = { vodInfo = it }, onBack = { vodInfo = null })
        return
    }
    if (seriesData != null) {
        val cur = seriesCh; val known = memCache["series"]
        val copies = remember(cur, known) { if (cur == null) emptyList() else copiesOf(known, cur) }
        SeriesScreen(seriesData!!, lastKey = followOf(cur)?.lastKey ?: "", followed = followOf(cur) != null, onFollow = { toggleFollow() }, onPlay = { ep, eps -> openPlayer(ep, eps, plot = seriesData?.plot ?: "") },
            copies = copies, current = cur, copyLoading = copyLoading, onCopy = { openSeriesCopy(it) }, onBack = { seriesData = null })
        return
    }
    if (seriesLoading) {
        NeoScreen(poster = seriesCh?.logo ?: "", dim = 0.3f) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        return
    }
    if (discover) {
        val none = remember { emptyList<Ch>() }
        DiscoverScreen(
            memCache["vod"] ?: none, memCache["series"] ?: none, startTv = section == "series", favCh, likedKeys, dislikedKeys, skippedKeys,
            onVerdict = { ch, v ->
                val k = Taste.voteKey(ch)
                if (v == 0) { skippedKeys = skippedKeys + k; Taste.saveSkipped(ctx, skippedKeys) }
                else {
                    if (v > 0) { likedKeys = likedKeys + k; dislikedKeys = dislikedKeys - k }
                    else { dislikedKeys = dislikedKeys + k; likedKeys = likedKeys - k }
                    saveTastes(ctx, likedKeys, dislikedKeys)
                }
            },
            onReset = {
                likedKeys = emptySet(); dislikedKeys = emptySet(); skippedKeys = emptySet()
                saveTastes(ctx, likedKeys, dislikedKeys); Taste.saveSkipped(ctx, skippedKeys)
            },
            onOpen = { c -> discover = false; onItem(c, null, listOf(c)) },
            onBack = { discover = false }
        )
        return
    }

    // Retour : vide la catégorie, puis revient à l'Accueil avant de quitter
    BackHandler(enabled = section != "home") { if (selCat.isNotEmpty() && section != "foot") selCat = "" else section = "home" }

    // Accueil : calculé hors de l'affichage, l'écran reste fluide pendant le chargement
    val isHome = section == "home"
    val vodL = memCache["vod"]; val seriesL = memCache["series"]
    val home by produceState(HomeData(), isHome, vodL, seriesL, trendMovies, trendTv, recentsVer, sources) {
        if (isHome) value = withContext(Dispatchers.Default) {
            val films = vodL ?: emptyList(); val series = seriesL ?: emptyList()
            val resume = (loadRecents(ctx, "vod") + loadRecents(ctx, "series") + loadRecents(ctx, "home")).distinctBy { it.url }.sortedByDescending { it.at }
                .mapNotNull { recentCh(it, sources) }.filter { kindOf(it) != "live" }
            val urls = resume.mapNotNull { it.url }.toSet()
            val full = films.filter { it.url != null && it.url in urls }.associateBy { it.url }
            val fIdx = HashMap<String, Ch>(); films.forEach { fIdx.putIfAbsent(it.nk, it) }
            val sIdx = HashMap<String, Ch>(); series.forEach { sIdx.putIfAbsent(it.nk, it) }
            val mixed = (0 until maxOf(trendMovies.size, trendTv.size)).flatMap { listOfNotNull(trendMovies.getOrNull(it), trendTv.getOrNull(it)) }
            HomeData(
                mixed.map { t -> t to (if (t.tv) sIdx else fIdx)[normKey(t.title)] }.sortedBy { if (it.second == null) 1 else 0 },
                resume.map { Resume(full[it.url] ?: it, percentOf(ctx, it)) }.filter { it.percent < 100 }.take(12)
            )
        }
    }
    val homeReco by produceState(emptyList<List<Ch>>() to emptyList<List<Ch>>(), isHome, vodL, seriesL, favCh, likedKeys, dislikedKeys, skippedKeys, recentsVer) {
        if (isHome) value = withContext(Dispatchers.IO) {
            val f = vodL ?: emptyList(); val s = seriesL ?: emptyList()
            Taste.rail(ctx, f, s, false, favCh, likedKeys, dislikedKeys, skippedKeys) to Taste.rail(ctx, f, s, true, favCh, likedKeys, dislikedKeys, skippedKeys)
        }
    }
    fun heroOf(r: Resume) = Hero(r.ch.name.substringBefore(" · "), listOfNotNull("Continuer à regarder", r.ch.name.substringAfter(" · ", "").ifEmpty { null }).joinToString("  ·  "),
        r.ch.logo, kindOf(r.ch) == "series", play = { openPlayer(r.ch) }, playLabel = "Reprendre", info = if (r.ch.streamId != null && kindOf(r.ch) == "vod") ({ onItem(r.ch) }) else null)
    fun heroOf(t: TrendItem, c: Ch?) = Hero(t.title, listOfNotNull("Tendance", if (t.tv) "Série" else "Film", t.year.ifEmpty { null }).joinToString("  ·  "), t.poster, t.tv, t.art,
        play = if (c?.url != null) ({ openPlayer(c, null, listOf(c), t.art.overview) }) else null, playLabel = if (t.tv) "Voir les épisodes" else "Regarder",
        info = if (c != null) ({ onItem(c, null, listOf(c)) }) else null)
    fun heroOf(g: List<Ch>) = g[0].let { c -> Hero(c.name, listOf("Pour vous", if (c.url == null) "Série" else "Film").joinToString("  ·  "), c.logo, c.url == null,
        play = if (c.url != null) ({ openPlayer(c, null, g) }) else null, playLabel = if (c.url == null) "Voir les épisodes" else "Regarder", info = { onItem(c, null, g) }) }
    var picked by remember(reloadKey) { mutableStateOf<Hero?>(null) }   // titre survolé à la télécommande
    val hero = if (!isHome) null else picked ?: home.resume.firstOrNull()?.let { heroOf(it) }
        ?: home.trends.firstOrNull { it.second != null }?.let { heroOf(it.first, it.second) } ?: (homeReco.first + homeReco.second).firstOrNull()?.let { heroOf(it) }
        ?: home.trends.firstOrNull()?.let { heroOf(it.first, null) }
    val heroArt = if (hero != null) rememberArt(hero.title, hero.tv, hero.art) else Art()

    BoxWithConstraints(Modifier.fillMaxSize().background(Neo.Bg)) {
    val wide = maxWidth >= 600.dp && maxWidth > maxHeight
    val short = maxHeight < 480.dp
    if (isHome) FilmBackdrop(heroArt.image, hero?.poster ?: "") else FilmBackdrop("", "", dim = 0.62f)

    val body: @Composable (Modifier) -> Unit = { mod ->
    Column(mod.statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when (section) { "live" -> "Live TV"; "vod" -> "Films"; "series" -> "Séries"; "foot" -> "Foot"; else -> "" },
                color = Color.White, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
            if (section == "vod" || section == "series") NeoIconBtn(Ic.Spark, "Découverte") { discover = true }
            if (section != "foot") NeoIconBtn(Ic.Search, "Rechercher", tint = Neo.Cyan) { showSearch = true }
            if (section != "foot" && !isHome) {
                NeoIconBtn(Ic.Sort, "Régler les catégories", tint = Neo.Ink, fill = Neo.Yellow) { showCatSettings = true }
            }
            NeoIconBtn(Ic.Refresh, "Actualiser") { openSection(force = true) }
            if (!wide) NeoIconBtn(Ic.Settings, "Réglages") { onManageSources() }
        }
        if (catalogLoading) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), color = Color(0xFF22E5FF), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Mise à jour du catalogue…", color = Color(0xFF22E5FF), fontSize = 11.sp)
            }
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Color(0xFF22E5FF), trackColor = Color(0x2222E5FF))
        } else if (updSecs[curSec] == true) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Color(0x9922E5FF), trackColor = Color(0x1122E5FF))
        }

        if (isHome) {
            HomeContent(hero, heroArt, fixedHero = wide && !short, short = short, state = homeScroll,
                message = (secErrors["vod"] ?: secErrors["series"]),
                trends = home.trends, recoFilms = homeReco.first, recoShows = homeReco.second, resume = home.resume,
                onFocusTrend = { t, c -> picked = heroOf(t, c) }, onTrend = { t, c -> if (c != null) onItem(c, null, listOf(c)) else picked = heroOf(t, null) },
                onFocusReco = { g -> picked = heroOf(g) }, onReco = { g -> onItem(g[0], (if (g[0].url == null) homeReco.second else homeReco.first).map { it[0] }, g) },
                onFocusResume = { r -> picked = heroOf(r) }, onResume = { r -> openPlayer(r.ch) })
            return@Column
        }

        if (loading) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }

        if (loadError != null && items.isEmpty() && (section == "live" || section == "vod" || section == "series")) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(loadError, color = Color(0xFFFF8A80), fontSize = 14.sp)
                Spacer(Modifier.height(14.dp))
                PillButton("Réessayer", filled = true) { openSection(force = true) }
            }
            return@Column
        }

        if (section == "foot") { FootballContent(items) { openPlayer(it) }; return@Column }

        // Index des titres du catalogue (calculé une seule fois) : recherche instantanée pour la rangée Tendances
        val movieKeys = remember(items) { items.asSequence().filter { it.url != null }.map { it.nk }.toHashSet() }
        val tvKeys = remember(items) { items.asSequence().filter { it.seriesId != null }.map { it.nk }.toHashSet() }

        // Séries suivies, en tête de l'onglet Séries
        val today = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) }
        val followItems = if (section != "series") emptyList() else sortFollows(follows, today).mapNotNull { f ->
            val i = sources.indexOfFirst { srcTag(it) == f.src && it.enabled }
            if (i < 0) null else WideItem(f.name, if (f.next.isNotEmpty()) "À voir : " + f.next else "À jour", when {
                f.nextDate.isNotEmpty() && f.nextDate >= today -> "Prochain : ${fmtDate(f.nextDate)}"
                f.status == "Ended" -> "Série terminée"
                else -> "Pas de date annoncée"
            }, f.cover, crop = true) { onItem(Ch(f.name, f.cover, "", null, seriesId = f.seriesId, srcIdx = i)) }
        }

        val recents = remember(recentsVer, section) { loadRecents(ctx, section).mapNotNull { recentCh(it, sources) } }
        val srcItems = remember(items, srcFilter) { if (srcFilter in sources.indices) items.filter { it.srcIdx == srcFilter } else items }
        // Les listes de catégories VOD/séries ne nourrissent le menu qu'en Films/Séries (jamais en Live)
        val isVodSec = section == "vod" || section == "series"
        val stalkerTitles = remember(stalkerCatList, srcFilter, isVodSec) {
            if (!isVodSec) emptyList() else stalkerCatList.filterKeys { srcFilter < 0 || it == srcFilter }.values.flatten().map { it.second }
        }
        val xtreamTitles = remember(xtreamCats, srcFilter, isVodSec) {
            if (!isVodSec) emptyList() else xtreamCats.filterKeys { srcFilter < 0 || it == srcFilter }.values.flatten().map { it.name }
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
        val onFavCh: (Ch) -> Unit = { c -> toggleFav(c) }
        val recoGroups by produceState(emptyList<List<Ch>>(), items, recentsVer, favCh, section, likedKeys, dislikedKeys, skippedKeys) {
            if (!isVodSec || value.any { (it[0].seriesId != null) != (section == "series") }) value = emptyList()
            if (isVodSec) value = withContext(Dispatchers.IO) { Taste.rail(ctx, vodL ?: emptyList(), seriesL ?: emptyList(), section == "series", favCh, likedKeys, dislikedKeys, skippedKeys) }
        }

        var showCatPick by remember(section) { mutableStateOf(false) }
        // Live : une seule ligne, playlist puis catégories cochées
        val isLive = section == "live"
        if (isLive) {
            var showSources by remember { mutableStateOf(false) }
            val catNames = remember(visibleCats) { shownCats(visibleCats) }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (sources.size > 1) {
                    val shape = cutShape(12.dp)
                    Row(
                        Modifier.padding(end = 10.dp).tvFocus(shape).clip(shape).background(Color(0xD90E1320)).border(1.dp, Color(0x995A6B82), shape)
                            .clickable { showSources = true }.heightIn(min = 48.dp).widthIn(max = 170.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (srcFilter in sources.indices) sources[srcFilter].name.ifEmpty { "Source ${srcFilter + 1}" } else "Playlists",
                            color = if (srcFilter >= 0) Neo.Cyan else Neo.Text, fontSize = 15.sp, maxLines = 1, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp)); NeoIcon(Ic.Down, 12.dp, Neo.Cyan)
                    }
                }
                LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(end = 16.dp)) {
                    item { NeoChip("Toutes", selCat.isEmpty() && !showFavOnly, tall = true) { selCat = ""; showFavOnly = false } }
                    item { NeoChip("Favoris", showFavOnly, tall = true) { showFavOnly = !showFavOnly } }
                    items(visibleCats) { g ->
                        val n = catNames[g]
                        NeoChip(n?.title ?: catLabel(g), selCat == g, tall = true, tags = n?.tags ?: emptyList()) { selCat = if (selCat == g) "" else g }
                    }
                }
            }
            if (showSources) PickDialog("Playlists", listOf("Toutes") + sources.mapIndexed { i, s -> s.name.ifEmpty { "Source ${i + 1}" } }, srcFilter + 1, { showSources = false }) { i ->
                showSources = false
                if (i - 1 != srcFilter) { srcFilter = i - 1; if (i > 0) selCat = "" }
            }
        }
        // Téléphone : catégories en puces, liste complète au premier bouton
        if (!wide && !isLive) {
            LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                item { NeoChip("Catégories", false) { showCatPick = true } }
                item { NeoChip("Toutes", selCat.isEmpty() && !showFavOnly) { selCat = ""; showFavOnly = false } }
                item { NeoChip("Favoris", showFavOnly, Neo.Yellow) { showFavOnly = !showFavOnly } }
                items(visibleCats) { g -> NeoChip(catLabel(g), selCat == g) { selCat = if (selCat == g) "" else g } }
            }
            if (sources.size > 1) LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                item { NeoChip("Toutes les playlists", srcFilter == -1) { srcFilter = -1 } }
                items(sources.indices.toList()) { i -> NeoChip(sources[i].name.ifEmpty { "Source ${i + 1}" }, srcFilter == i, srcColor(i)) { srcFilter = i; selCat = "" } }
            }
        }
        Row(Modifier.fillMaxSize()) {
            // TV : catégories à gauche
            if (wide && !isLive) Column(Modifier.width(184.dp).fillMaxHeight().padding(start = 12.dp, end = 4.dp)) {
                if (sources.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                    NeoChip("Toutes", srcFilter == -1) { srcFilter = -1; selCat = "" }
                    sources.forEachIndexed { i, s -> NeoChip(s.name.ifEmpty { "Source ${i + 1}" }, srcFilter == i, srcColor(i)) { srcFilter = i; selCat = "" } }
                }
                LazyColumn(Modifier.weight(1f)) {
                    item { MenuLine("Toutes", selCat.isEmpty() && !showFavOnly) { selCat = ""; showFavOnly = false } }
                    item { MenuLine("Favoris", showFavOnly, Ic.Heart) { showFavOnly = !showFavOnly } }
                    items(visibleCats) { g ->
                        CatRow(g, selCat == g, g in favCats,
                            onPick = { selCat = if (selCat == g) "" else g },
                            onFav = { favCats = if (g in favCats) favCats - g else favCats + g; saveFavCats(ctx, section, favCats) })
                    }
                }
            }
            if (showCatPick) AlertDialog(
                onDismissRequest = { showCatPick = false }, confirmButton = { NeoButton("Fermer", style = 1) { showCatPick = false } },
                title = { Text("Catégories", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 460.dp)) {
                        items(visibleCats) { g ->
                            CatRow(g, selCat == g, g in favCats, onPick = { selCat = g; showCatPick = false },
                                onFav = { favCats = if (g in favCats) favCats - g else favCats + g; saveFavCats(ctx, section, favCats) })
                        }
                    }
                })

            // ----- Centre ----- (mémorisé : évite de refiltrer/regrouper à chaque image)
            val railsMode = (section == "vod" || section == "series") && selCat.isEmpty() && !showFavOnly
            val groups = remember(srcItems, hiddenCats, selCat, showFavOnly, favCh, railsMode) {
                if (railsMode) emptyList() else srcItems.filter {
                    it.group !in hiddenCats &&
                        (selCat.isEmpty() || it.group == selCat) &&
                        (!showFavOnly || favKey(it) in favCh)
                }.groupBy { if (isLive && isDivider(it.name)) "#" + it.name else it.nk }.values.toList()
            }
            val reps = remember(groups) { groups.map { it[0] }.filter { !isLive || !isDivider(it.name) } }
            val onGroup: (List<Ch>) -> Unit = { g -> onItem(g[0], reps, g) }

            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    railsMode -> {
                        val recentGroups = remember(recents, srcItems) {
                            val by = srcItems.associateBy { it.url }
                            recents.map { listOf(by[it.url] ?: it) }
                        }
                        val catReps = remember(visibleCats, srcItems, hiddenCats) {
                            val byCat = srcItems.filter { it.group.isNotEmpty() && it.group !in hiddenCats }.groupBy { it.group }
                            visibleCats.mapNotNull { c -> byCat[c]?.let { chs -> c to chs.take(80).groupBy { it.nk }.values.toList() } }
                        }
                        LazyColumn(Modifier.fillMaxSize()) {
                            if (followItems.isNotEmpty()) item { WideRail("Prochains épisodes", followItems) }
                            item { Rail("Continuer à regarder", recentGroups, null) { g -> openPlayer(g[0]) } }
                            item { Rail("Pour vous", recoGroups, null) { g -> onItem(g[0], recoGroups.map { it[0] }, g) } }
                            val tv = section == "series"
                            val trendList = if (tv) trendTv else trendMovies
                            val keySet = if (tv) tvKeys else movieKeys
                            if (trendList.isNotEmpty()) item {
                                PosterRail("Tendances", trendList.map { Poster(it.title, it.poster, dimmed = normKey(it.title) !in keySet) }) { openTrend(trendList[it], tv) }
                            }
                            items(catReps) { (cat, creps) ->
                                Rail(catLabel(cat), creps.take(20), onTitle = { selCat = cat }) { g -> onItem(g[0], creps.map { it[0] }, g) }
                            }
                        }
                    }
                    section == "live" -> {
                        val list: @Composable () -> Unit = {
                            ChannelList(groups, true, favCh, onFavCh, epgReady, multiSource = sources.size > 1, playing = previewCh) { g -> previewCh = g[0]; previewGroup = g }
                        }
                        val preview: @Composable (Ch, Modifier) -> Unit = { pc, m ->
                            LivePreview(pc, epgReady, m, { urlFor(it) }) { openPlayer(pc, reps, previewGroup?.takeIf { it.size > 1 }) }
                        }
                        // TV : aperçu à gauche, liste à droite ; téléphone : l'un au-dessus de l'autre
                        if (wide) Row(Modifier.fillMaxSize()) {
                            previewCh?.let { preview(it, Modifier.weight(0.45f)) }
                            Box(Modifier.weight(0.55f).fillMaxHeight()) { list() }
                        } else Column(Modifier.fillMaxSize()) {
                            previewCh?.let { preview(it, Modifier.fillMaxWidth()); Divider(color = Color(0x14FFFFFF)) }
                            Box(Modifier.weight(1f)) { list() }
                        }
                    }
                    else -> ChannelGrid(groups, onGroup)
                }
            }
        }

        if (showCatSettings && section == "live") {
            val counts = remember(srcItems) { srcItems.filter { it.group.isNotEmpty() }.groupBy { it.group }.mapValues { (_, l) -> l.distinctBy { it.nk }.size } }
            LiveSettings(counts, hiddenCats,
                onHidden = { ns -> hiddenCats = ns; saveHidden(ctx, section, ns); if (selCat in ns) selCat = "" },
                backupOn = backupOn, backupUrl = backupUrl, backupBusy = backupBusy, backup = backupRes,
                onBackup = { on, url ->
                    EpgStore.setBackupUrl(ctx, url); EpgStore.setBackupOn(ctx, on)
                    backupUrl = EpgStore.backupUrl(ctx); backupOn = on; backupRes = null
                    if (!on) epgReady++
                },
                onTest = { url -> EpgStore.setBackupUrl(ctx, url); backupUrl = EpgStore.backupUrl(ctx); backupTest = true; scope.launch { try { runBackup(true) } finally { backupTest = false } } },
                onClose = { showCatSettings = false })
        } else if (showCatSettings) {
            AlertDialog(
                onDismissRequest = { showCatSettings = false },
                containerColor = Color(0xFF0E1320),
                confirmButton = { PillButton("Fermer", filled = true) { showCatSettings = false } },
                title = { Text("Catégories visibles", color = Color.White) },
                text = {
                    Column {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Tout masquer") {
                                hiddenCats = allCats.toSet(); saveHidden(ctx, section, hiddenCats); selCat = ""
                                if (section == "vod" || section == "series") memCache[section] = emptyList()
                            }
                            PillButton("Tout afficher") {
                                hiddenCats = emptySet(); saveHidden(ctx, section, hiddenCats)
                                if (section == "vod" || section == "series") reloadVisible(section)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        PillButton("Garder seulement les francophones", filled = true) {
                            hiddenCats = allCats.filter { !isFranco(it) }.toSet(); saveHidden(ctx, section, hiddenCats); selCat = ""
                            if (section == "vod" || section == "series") { dropCats(section, hiddenCats); reloadVisible(section) }
                        }
                        Spacer(Modifier.height(8.dp))
                        PillButton("Masquer les catégories adultes") {
                            hiddenCats = hiddenCats + allCats.filter { isAdult(it) }; saveHidden(ctx, section, hiddenCats); selCat = ""
                            if (section == "vod" || section == "series") dropCats(section, hiddenCats)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Coche pour afficher, flèches pour changer l'ordre", color = Color(0xFF66738A), fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            items(orderedAll) { g ->
                                val visible = g !in hiddenCats
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                        .clip(cutShape(12.dp))
                                        .background(if (visible) Color(0x2622E5FF) else Color(0x0DFFFFFF))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Checkbox(
                                        checked = visible,
                                        onCheckedChange = {
                                            val ns = hiddenCats.toMutableSet()
                                            if (visible) { ns.add(g); if (selCat == g) selCat = "" } else ns.remove(g)
                                            hiddenCats = ns; saveHidden(ctx, section, ns)
                                            if (section == "vod" || section == "series") { if (visible) dropCats(section, setOf(g)) else loadOneCat(section, g) }
                                        },
                                        colors = CheckboxDefaults.colors(checkedColor = Color(0xFF22E5FF), uncheckedColor = Color(0xFF66738A))
                                    )
                                    Text(
                                        catLabel(g), color = if (visible) Color.White else Color(0xFF8B98A9), fontSize = 13.sp, maxLines = 2, lineHeight = 15.sp,
                                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                                    )
                                    Box(Modifier.tvFocus().clickable { moveCat(g, -1) }.padding(10.dp)) { NeoIcon(Ic.Up, 15.dp, Neo.Cyan) }
                                    Box(Modifier.tvFocus().clickable { moveCat(g, 1) }.padding(10.dp)) { NeoIcon(Ic.Down, 15.dp, Neo.Cyan) }
                                }
                            }
                        }
                    }
                }
            )
        }
    }
    }
    if (wide) Row(Modifier.fillMaxSize()) {
        NeoRail(section, short, { section = it }, onManageSources)
        body(Modifier.weight(1f).fillMaxHeight())
    } else Column(Modifier.fillMaxSize()) {
        body(Modifier.weight(1f).fillMaxWidth())
        NeoBottomBar(section) { section = it }
    }
    // Par-dessus l'écran en cours, qui reste en place dessous
    if (showSearch) SearchScreen(
        search, { search = it }, searchByActor, { searchByActor = it }, actorSearching, noKey = searchByActor && loadTmdbKey(ctx).isBlank(),
        hits = hits, ready = hitsFor == "$searchByActor|$query" && !actorSearching, pick = searchPick, onPick = { searchPick = it }, more = searchMore, onMore = { searchMore = searchMore + it },
        loading = (if (searchByActor) listOf("vod", "series") else listOf("live", "vod", "series")).filter { doneSecs[it] != true },
        failed = listOf("live", "vod", "series").filter { secErrors[it] != null },
        sourceName = { i -> sources.getOrNull(i)?.name?.ifEmpty { null } ?: "Source ${i + 1}" }, state = searchScroll,
        onOpen = { sec, g, reps -> if (sec == "live") openPlayer(g[0], reps, g.takeIf { it.size > 1 }) else onItem(g[0], reps, g) },
        onClose = { showSearch = false; search = ""; searchByActor = false })
    }
}

private class HomeData(val trends: List<Pair<TrendItem, Ch?>> = emptyList(), val resume: List<Resume> = emptyList())

// Avancement de lecture (1 à 99), 0 si inconnu, 100 si terminé
fun percentOf(ctx: android.content.Context, ch: Ch): Int = ctx.iptvPrefs().getLong("pct_" + favKey(ch), 0L).toInt().coerceIn(0, 100)

@Composable
private fun MenuLine(label: String, selected: Boolean, ic: Ic? = null, onClick: () -> Unit) {
    val shape = cutShape(12.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).tvFocus(shape).clip(shape).background(if (selected) Neo.Cyan else Color.Transparent)
        .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (selected) Neo.Ink else Neo.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (ic != null) NeoIcon(ic, 15.dp, if (selected) Neo.Ink else Neo.Yellow)
    }
}

fun isFranco(name: String): Boolean {
    val n = name.uppercase().replace('É', 'E').replace('È', 'E').replace('Ç', 'C').replace('À', 'A')
    val words = listOf("FRANCE", "FRANCAIS", "FRENCH", "BELGIQUE", "BELGE", "SUISSE", "QUEBEC")
    if (words.any { n.contains(it) }) return true
    return Regex("(^|[^A-Z])(FR|VF|VFF|VFQ|QC)([^A-Z]|$)").containsMatchIn(n)
}

// Catégories adultes (à masquer d'un bouton)
fun isAdult(name: String): Boolean {
    val n = name.uppercase()
    return listOf("XXX", "ADULT", "ADULTE", "PORN", "+18", "18+", "SEXE", "EROTIC", "ÉROTIQUE", "PLAYBOY", "BRAZZERS", "NSFW").any { n.contains(it) }
}

/* ---------------- Recherche plein écran ---------------- */
// Résultats d'un type : par playlist, une ligne par titre (ses qualités regroupées)
class SearchBlock(val sec: String, val bySrc: List<Pair<Int, List<List<Ch>>>>)
private val SEARCH_TITLES = mapOf("live" to "Chaînes", "vod" to "Films", "series" to "Séries")
private const val SEARCH_CAP = 40

@Composable
fun SearchScreen(
    text: String, onText: (String) -> Unit, byActor: Boolean, onMode: (Boolean) -> Unit, actorBusy: Boolean, noKey: Boolean,
    hits: List<SearchBlock>, ready: Boolean, pick: String, onPick: (String) -> Unit, more: Set<String>, onMore: (String) -> Unit,
    loading: List<String>, failed: List<String>, sourceName: (Int) -> String, state: androidx.compose.foundation.lazy.LazyListState,
    onOpen: (String, List<Ch>, List<Ch>) -> Unit, onClose: () -> Unit
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val start = remember { text.isEmpty() }   // de retour d'une fiche, le clavier ne se rouvre pas
        LaunchedEffect(Unit) { if (start) { kotlinx.coroutines.delay(150); try { focus.requestFocus() } catch (_: Exception) {}; keyboard?.show() } }
        Column(Modifier.fillMaxSize().background(Neo.Bg).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NeoIconBtn(Ic.Back, "Retour", size = 48.dp) { onClose() }
                OutlinedTextField(
                    text, onText, label = { Text(if (byActor) "Nom d'un acteur" else "Chaîne, film ou série") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier.weight(1f).padding(start = 10.dp).focusRequester(focus)
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                NeoChip("Titre", !byActor, tall = true) { onMode(false) }
                NeoChip("Acteur", byActor, tall = true) { onMode(true) }
                if (actorBusy) CircularProgressIndicator(Modifier.size(16.dp), color = Neo.Cyan, strokeWidth = 2.dp)
                if (noKey) Text("Clé TMDB requise (réglages)", color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
            }
            val query = text.trim()
            if (query.length < 2) { Text("Tape au moins 2 lettres.", color = Neo.Dim, fontSize = 15.sp, modifier = Modifier.padding(12.dp)); return@Column }
            val srcs = remember(hits) { hits.flatMap { b -> b.bySrc.map { it.first } }.distinct().sorted() }
            val refine = hits.size > 1 || srcs.size > 1
            val sel = if (refine && (hits.any { it.sec == pick } || srcs.any { "src:$it" == pick })) pick else ""
            if (refine) LazyRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                item { NeoChip("Tous", sel.isEmpty(), tall = true) { onPick("") } }
                if (hits.size > 1) items(hits) { b -> NeoChip(SEARCH_TITLES[b.sec] ?: b.sec, sel == b.sec, tall = true) { onPick(b.sec) } }
                if (srcs.size > 1) items(srcs) { i -> NeoChip(sourceName(i), sel == "src:$i", tall = true) { onPick("src:$i") } }
            }
            if (loading.isNotEmpty()) Text(loading.joinToString("  ") { "Chargement des ${SEARCH_TITLES[it]?.lowercase()}…" }, color = Neo.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
            failed.filter { it !in loading && (!byActor || it != "live") }.forEach { Text("${SEARCH_TITLES[it]} : catalogue indisponible", color = Color(0xFFFF8A80), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, start = 4.dp)) }
            if (hits.isEmpty()) {
                if (!noKey) Text(
                    when { !ready -> "Recherche…"; loading.isNotEmpty() -> "Rien pour l'instant, le catalogue charge encore."; else -> "Rien pour « $query »" },
                    color = Neo.Soft, fontSize = 16.sp, modifier = Modifier.padding(12.dp)
                )
                return@Column
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state, contentPadding = PaddingValues(bottom = 20.dp)) {
                hits.filter { sel.isEmpty() || sel.startsWith("src:") || it.sec == sel }.forEach { b ->
                    val parts = b.bySrc.filter { !sel.startsWith("src:") || "src:${it.first}" == sel }
                    if (parts.isNotEmpty()) {
                        item { RailTitle("${SEARCH_TITLES[b.sec]} · ${parts.sumOf { it.second.size }}", null) }
                        parts.forEach { (src, groups) ->
                            val id = "${b.sec}|$src"
                            val reps = groups.map { it[0] }
                            item { Text(sourceName(src), color = srcColor(src), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp)) }
                            items(if (id in more) groups else groups.take(SEARCH_CAP)) { g -> SearchRow(g[0]) { onOpen(b.sec, g, reps) } }
                            if (groups.size > SEARCH_CAP && id !in more) item {
                                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { NeoButton("Voir plus (${groups.size - SEARCH_CAP})", big = true) { onMore(id) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(ch: Ch, onClick: () -> Unit) {
    val shape = cutShape(14.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp).tvFocus(shape).clip(shape).background(Neo.Panel)
            .clickable { onClick() }.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(46.dp).clip(cutShape(8.dp)).background(Neo.Card), contentAlignment = Alignment.Center) {
            if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            else NeoIcon(if (ch.seriesId != null) Ic.Series else if (kindOf(ch) == "vod") Ic.Film else Ic.Live, 20.dp, Neo.Line)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(remember(ch.name) { shownName(ch.name).title }, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ch.group.isNotEmpty()) Text(catLabel(ch.group), color = Neo.Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
