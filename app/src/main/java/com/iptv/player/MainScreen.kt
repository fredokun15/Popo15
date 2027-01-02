package com.iptv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        seriesData = null; selCat = ""; search = ""; previewCh = null
        showSearch = false; searchByActor = false; actorTitles = emptySet()   // la recherche ne traîne pas d'une page à l'autre
        if (section == "home" && force) listOf("vod", "series", "live").forEach { ensureSection(it, true) }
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
        return if (src.kind == "stalker") Stalker.seriesInfo(ctx, src, ch.seriesId!!, ch.name, ch.logo)
        else Api.seriesInfo(src, ch.seriesId!!, ch.name, ch.rating)
    }
    // Lecture lancée (ou épisode enchaîné) : historique + suivi de la série
    fun onPlayed(ch: Ch) {
        if (ch.url == null) return
        pushRecent(ctx, kindOf(ch), ch, srcOf(ch)); recentsVer++
        val sc = seriesCh; val d = seriesData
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
    LaunchedEffect(search, searchByActor, section) {
        if (searchByActor && section != "live" && search.trim().length >= 2) {
            val key = loadTmdbKey(ctx)
            if (key.isBlank()) { actorTitles = emptySet(); actorSearching = false; return@LaunchedEffect }
            actorSearching = true
            kotlinx.coroutines.delay(500)
            val res = withContext(Dispatchers.IO) { Trending.actorTitles(ctx, key, search.trim()) }
            actorTitles = res; actorSearching = false
        } else { actorTitles = emptySet(); actorSearching = false }
    }
    var pendingCat by remember { mutableStateOf("") }
    LaunchedEffect(section, reloadKey) { openSection(); if (pendingCat.isNotEmpty()) { selCat = pendingCat; pendingCat = "" } }
    LaunchedEffect(selCat, section) {
        if (selCat.isNotEmpty() && (section == "vod" || section == "series")) loadOneCat(section, selCat)
    }
    // Accueil : une fois les films prêts, séries et chaînes se chargent en fond (catégories + suivi)
    LaunchedEffect(section, doneSecs["vod"], doneSecs["series"]) {
        if (section == "home" && doneSecs["vod"] == true) { if (doneSecs["series"] != true) ensureSection("series") else ensureSection("live") }
    }
    // Guide TV : une fois toutes les chaînes reçues
    LaunchedEffect(section, doneSecs["live"]) {
        if (section == "live" && doneSecs["live"] == true) {
            val srcs = items.map { it.srcIdx }.distinct()
            withContext(Dispatchers.IO) {
                srcs.forEach { i -> try { EpgStore.ensure(ctx, sources.getOrElse(i) { sources.first() }, i, false) } catch (_: Exception) {} }
            }
            epgReady++
        }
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
    // Séries suivies : une fois par jour, nouveaux épisodes dans la playlist + prochaine diffusion
    LaunchedEffect(section, follows.size) {
        if (section != "home") return@LaunchedEffect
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
            urlFor = { c -> urlFor(c) },
            onFav = { c -> toggleFav(c) },
            onNext = { c -> if (kindOf(c) == "series") onPlayed(c) }
        ) { playing = null }
        return
    }
    if (vodInfo != null) {
        val g = vodGroup
        VodInfoScreen(vodInfo!!, srcOf(vodInfo!!), onPlay = { plot -> val c = vodInfo!!; vodInfo = null; openPlayer(c, null, g, plot) }, onBack = { vodInfo = null })
        return
    }
    if (seriesData != null) {
        SeriesScreen(seriesData!!, lastKey = followOf(seriesCh)?.lastKey ?: "", followed = followOf(seriesCh) != null, onFollow = { toggleFollow() }, onPlay = { ep, eps -> openPlayer(ep, eps, plot = seriesData?.plot ?: "") }, onBack = { seriesData = null })
        return
    }
    if (seriesLoading) {
        Box(Modifier.fillMaxSize().background(Color(0xFF07080F)), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (discover) {
        // Calculée une seule fois, dès que le catalogue est présent : pas de re-mélange pendant le chargement
        val candidates = remember(items.isNotEmpty()) {
            if (items.isEmpty()) emptyList()
            else items.filter { (it.url != null || it.seriesId != null) && it.group.isNotEmpty() && tasteKey(it) !in likedKeys && tasteKey(it) !in dislikedKeys }
                .groupBy { it.nk }.map { it.value[0] }.shuffled()
        }
        DiscoverScreen(
            candidates,
            onVerdict = { ch, v ->
                val k = tasteKey(ch)
                if (v > 0) { likedKeys = likedKeys + k; dislikedKeys = dislikedKeys - k }
                else { dislikedKeys = dislikedKeys + k; likedKeys = likedKeys - k }
                saveTastes(ctx, likedKeys, dislikedKeys)
            },
            onOpen = { c -> discover = false; onItem(c, null, listOf(c)) },
            onBack = { discover = false }
        )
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
            if (section == "vod" || section == "series") NavIcon("✨") { discover = true }
            if (section != "foot" && section != "home") NavIcon("🔍") { showSearch = !showSearch; if (!showSearch) search = "" }
            NavIcon("↻") { openSection(force = true) }
            NavIcon("≡") { onManageSources() }
        }
        if (showSearch && section != "foot" && section != "home") {
            OutlinedTextField(
                search, { search = it },
                label = { Text(if (searchByActor) "Nom d'un acteur…" else if (selCat.isEmpty()) "Rechercher…" else "Rechercher dans ${catLabel(selCat)}…") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            )
            if (section == "vod" || section == "series") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val chip: @Composable (String, Boolean, () -> Unit) -> Unit = { lbl, sel, onC ->
                        Text(lbl, color = if (sel) Color(0xFF05080F) else Color(0xFF22E5FF), fontSize = 12.sp,
                            modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (sel) Color(0xFF22E5FF) else Color(0x2622E5FF)).clickable { onC() }.padding(horizontal = 12.dp, vertical = 5.dp))
                    }
                    chip("Titre", !searchByActor) { searchByActor = false }
                    chip("Acteur", searchByActor) { searchByActor = true }
                    if (actorSearching) { Spacer(Modifier.width(6.dp)); CircularProgressIndicator(Modifier.size(12.dp), color = Color(0xFF22E5FF), strokeWidth = 2.dp) }
                    if (searchByActor && loadTmdbKey(ctx).isBlank())
                        Text("Clé TMDB requise (réglages)", color = Color(0xFFFF8A80), fontSize = 10.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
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

        if (section == "home") {
            val moviesL = items
            val seriesL = memCache["series"] ?: emptyList()
            val liveL = memCache["live"] ?: emptyList()
            val tvHomeKeys = remember(seriesL) { seriesL.mapTo(HashSet()) { it.nk } }
            val homeRecents = remember(recentsVer) {
                listOf("vod", "series", "live", "home").flatMap { loadRecents(ctx, it) }.distinctBy { it.url }.mapNotNull { recentCh(it, sources) }
            }
            val recU = remember(homeRecents) { homeRecents.mapNotNull { it.url }.toSet() }
            val byUrl = remember(moviesL) { moviesL.associateBy { it.url } }
            val homeReco = remember(moviesL, recU, favCh, likedKeys, dislikedKeys) { recommend(moviesL, recU, favCh, likedKeys, dislikedKeys) }
            // Uniquement les catégories visibles de chaque onglet, dans l'ordre réglé là-bas
            fun rows(sec: String, l: List<Ch>): List<Pair<String, List<List<Ch>>>> {
                val hid = loadHidden(ctx, sec); val fav = loadFavCats(ctx, sec)
                val pos = loadCatOrder(ctx, sec).withIndex().associate { (i, c) -> c to i }
                val m = l.filter { it.group.isNotEmpty() && it.group !in hid }.groupBy { it.group }
                return m.keys.sortedWith(compareBy({ pos[it] ?: Int.MAX_VALUE }, { if (it in fav) 0 else 1 }, { it.lowercase() }))
                    .map { c -> c to m[c]!!.take(80).groupBy { it.nk }.values.take(20).toList() }
            }
            val filmRows = remember(moviesL) { rows("vod", moviesL) }
            val seriesRows = remember(seriesL) { rows("series", seriesL) }
            val liveRows = remember(liveL) { rows("live", liveL) }
            val today = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) }
            val followCards = sortFollows(follows, today).mapNotNull { f ->
                val i = sources.indexOfFirst { srcTag(it) == f.src && it.enabled }
                if (i < 0) null else f to Ch(f.name, f.cover, "", null, seriesId = f.seriesId, srcIdx = i)
            }
            LazyColumn(Modifier.fillMaxSize(), state = homeScroll) {
                item {
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 4.dp)) {
                        Text("// MON LECTEUR", color = Color(0xFF22E5FF), fontSize = 11.sp, letterSpacing = 3.sp)
                        Text("Accueil", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        val err = secErrors["vod"] ?: secErrors["series"] ?: secErrors["live"]
                        if (err != null) Text(err, color = Color(0xFFFF8A80), fontSize = 12.sp)
                    }
                }
                item { Rail("Pour vous", homeReco, null) { g -> onItem(g[0], homeReco.map { it[0] }, g) } }
                item { Rail("Continuer à regarder", homeRecents.map { listOf(byUrl[it.url] ?: it) }, null) { g -> openPlayer(g[0]) } }
                if (followCards.isNotEmpty()) item {
                    WideRail("Prochains épisodes", followCards.map { (f, c) ->
                        val line = if (f.next.isNotEmpty()) "▶ " + f.next else "À jour"
                        val date = when {
                            f.nextDate.isNotEmpty() && f.nextDate >= today -> "Prochain : ${fmtDate(f.nextDate)}"
                            f.status == "Ended" -> "Série terminée"
                            else -> "Pas de date annoncée"
                        }
                        WideItem(f.name, line, date, f.cover, crop = true) { onItem(c) }
                    })
                }
                item { TrendRail("🔥 Films tendance", trendMovies, { normKey(it.title) in movieKeys }) { openTrend(it, false) } }
                if (seriesL.isNotEmpty()) item { TrendRail("🔥 Séries tendance", trendTv, { normKey(it.title) in tvHomeKeys }) { openTrend(it, true) } }
                items(filmRows) { (cat, reps) ->
                    Rail("Films · " + catLabel(cat), reps, onTitle = { pendingCat = cat; section = "vod" }) { g -> onItem(g[0], reps.map { it[0] }, g) }
                }
                items(seriesRows) { (cat, reps) ->
                    Rail("Séries · " + catLabel(cat), reps, onTitle = { pendingCat = cat; section = "series" }) { g -> onItem(g[0], null, g) }
                }
                items(liveRows) { (cat, reps) ->
                    val queue = reps.map { it[0] }
                    WideRail("Live · " + catLabel(cat), reps.map { g ->
                        WideItem(g[0].name, "", "", g[0].logo, crop = false) { openPlayer(g[0], queue, g.takeIf { it.size > 1 }) }
                    }, onTitle = { pendingCat = cat; section = "live" })
                }
            }
            return@Column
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
        val recoGroups = remember(items, recents, favCh, section, likedKeys, dislikedKeys) {
            if (isVodSec) recommend(items, recents.mapNotNull { it.url }.toSet(), favCh, likedKeys, dislikedKeys) else emptyList()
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

            // ----- Centre ----- (mémorisé : évite de refiltrer/regrouper à chaque image)
            val railsMode = (section == "vod" || section == "series") && selCat.isEmpty() && search.isEmpty() && !showFavOnly
            val groups = remember(srcItems, hiddenCats, selCat, showFavOnly, search, favCh, searchByActor, actorTitles, railsMode) {
                if (railsMode) emptyList() else srcItems.filter {
                    it.group !in hiddenCats &&
                        (selCat.isEmpty() || it.group == selCat) &&
                        (!showFavOnly || favKey(it) in favCh) &&
                        (if (searchByActor) (actorTitles.isNotEmpty() && it.nk in actorTitles)
                         else it.name.contains(search, true))
                }.groupBy { it.nk }.values.toList()
            }
            val reps = remember(groups) { groups.map { it[0] } }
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
                            item { Rail("▶ Continuer à regarder", recentGroups, null) { g -> openPlayer(g[0]) } }
                            item { Rail("✨ Pour vous", recoGroups, null) { g -> onItem(g[0], recoGroups.map { it[0] }, g) } }
                            val tv = section == "series"
                            val trendList = if (tv) trendTv else trendMovies
                            val keySet = if (tv) tvKeys else movieKeys
                            if (trendList.isNotEmpty()) item {
                                TrendRail("🔥 Tendances", trendList, { normKey(it.title) in keySet }) { openTrend(it, tv) }
                            }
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
                        PillButton("🇫🇷 Garder seulement les francophones", filled = true) {
                            hiddenCats = allCats.filter { !isFranco(it) }.toSet(); saveHidden(ctx, section, hiddenCats); selCat = ""
                            if (section == "vod" || section == "series") { dropCats(section, hiddenCats); reloadVisible(section) }
                        }
                        Spacer(Modifier.height(8.dp))
                        PillButton("🔞 Masquer les catégories adultes") {
                            hiddenCats = hiddenCats + allCats.filter { isAdult(it) }; saveHidden(ctx, section, hiddenCats); selCat = ""
                            if (section == "vod" || section == "series") dropCats(section, hiddenCats)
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
                                            if (section == "vod" || section == "series") { if (visible) dropCats(section, setOf(g)) else loadOneCat(section, g) }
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

// Recommandations, 100 % sur l'appareil : catégories des titres aimés, favoris et déjà vus
fun recommend(l: List<Ch>, seen: Set<String>, fav: Set<String>, liked: Set<String>, disliked: Set<String>): List<List<Ch>> {
    if (l.isEmpty() || (seen.isEmpty() && fav.isEmpty() && liked.isEmpty())) return emptyList()
    val score = HashMap<String, Int>()
    fun add(g: String, n: Int) { score[g] = (score[g] ?: 0) + n }
    l.forEach { c ->
        if (c.group.isEmpty()) return@forEach
        val k = tasteKey(c)
        if (k in liked) add(c.group, 4)
        if (k in disliked) add(c.group, -2)
        if (favKey(c) in fav) add(c.group, 3)
        if (c.url != null && c.url in seen) add(c.group, 1)
    }
    val pos = score.filterValues { it > 0 }
    return l.filter { c ->
        c.group in pos && favKey(c) !in fav && (c.url == null || c.url !in seen) && tasteKey(c).let { it !in liked && it !in disliked }
    }.groupBy { it.nk }.values.sortedByDescending { pos[it[0].group] ?: 0 }.take(18).toList()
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
