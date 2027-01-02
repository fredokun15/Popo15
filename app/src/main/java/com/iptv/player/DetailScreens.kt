package com.iptv.player

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SeriesScreen(data: SeriesData, lastKey: String, followed: Boolean, onFollow: () -> Unit, onPlay: (Ch, List<Ch>) -> Unit,
                 copies: List<Ch> = emptyList(), current: Ch? = null, copyLoading: Boolean = false, onCopy: (Ch) -> Unit = {}, onBack: () -> Unit) {
    BackHandler { onBack() }
    // S'ouvre sur la saison du dernier épisode lancé
    var picked by remember {
        mutableStateOf(data.seasons.firstOrNull { s -> data.episodesBySeason[s]?.any { favKey(it) == lastKey } == true } ?: data.seasons.firstOrNull() ?: "")
    }
    // Autre copie : on reste sur la même saison si elle existe (« 2 » ou « Saison 2 »)
    val season = if (picked in data.seasons) picked else data.seasons.firstOrNull { it.filter(Char::isDigit) == picked.filter(Char::isDigit) } ?: data.seasons.firstOrNull() ?: ""
    var tv by remember(data.name) { mutableStateOf<Tv.Info?>(null) }
    LaunchedEffect(data.name) { tv = try { withContext(Dispatchers.IO) { Tv.lookup(data.name) } } catch (_: Exception) { null } }
    val eps = data.episodesBySeason[season] ?: emptyList()
    val art = rememberArt(data.name, true)
    NeoScreen(art.image, data.cover) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                DetailHead(data.name, listOfNotNull(
                    ratingNum(data.rating)?.let { "%.1f / 10".format(it) }, data.releaseDate.take(4).takeIf { it.length == 4 }, data.genre.takeIf { it.isNotBlank() },
                    tv?.let { when (it.status) { "Running", "To Be Determined", "In Development" -> "En cours"; "Ended" -> "Terminée"; else -> null } }
                ), onBack)
                Column(Modifier.padding(horizontal = 16.dp)) {
                    tv?.nextDate?.takeIf { it.isNotBlank() }?.let { Text("Prochain épisode : ${fmtDate(it)}", color = Neo.Cyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
                    Row(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val last = eps.firstOrNull { favKey(it) == lastKey }
                        if (eps.isNotEmpty()) NeoButton(if (last != null) "Reprendre ${last.name.substringBefore(" · ")}" else "Regarder ${eps[0].name.substringBefore(" · ")}", style = 1, icon = Ic.Play, big = true) { onPlay(last ?: eps[0], eps) }
                        if (current != null) CopyButton(copies, current, copyLoading, onCopy)
                        if (eps.isNotEmpty()) NeoButton(if (followed) "Suivie" else "Suivre", style = if (followed) 0 else 2, icon = if (followed) Ic.Check else Ic.Plus, big = true) { onFollow() }
                    }
                    Synopsis(data.plot.ifBlank { art.overview })
                }
                if (data.seasons.size > 1)
                    LazyRow(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                        items(data.seasons) { se -> NeoChip(if (se.toIntOrNull() != null) "Saison $se" else se, se == season) { picked = se } }
                    }
                else Spacer(Modifier.height(14.dp))
            }
            items(eps) { ep ->
                val cur = lastKey.isNotEmpty() && favKey(ep) == lastKey
                val shape = cutShape(14.dp)
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).widthIn(max = 720.dp).fillMaxWidth().tvFocus(shape).clip(shape)
                        .background(Color(0xD90E1320)).clickable { onPlay(ep, eps) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(104.dp).height(58.dp).clip(cutShape(10.dp)).background(Neo.Card), contentAlignment = Alignment.Center) {
                        if (ep.logo.isNotEmpty()) AsyncImage(model = ep.logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else NeoIcon(Ic.Play, 18.dp, Neo.Cyan)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ep.name, color = Color.White, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, fontWeight = FontWeight.SemiBold)
                        if (cur) Text("Dernier vu", color = Neo.Cyan, fontSize = 12.sp)
                    }
                }
            }
            if (eps.isEmpty()) item { Text("Aucun épisode disponible.", color = Neo.Dim, modifier = Modifier.padding(16.dp)) }
        }
    }
}

// Retour, titre et repères d'une fiche (film ou série), posés sur la grande image
@Composable
fun DetailHead(title: String, facts: List<String>, onBack: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
        val phone = maxWidth < 600.dp
        Column {
            NeoIconBtn(Ic.Back, "Retour") { onBack() }
            Spacer(Modifier.height(if (phone) 170.dp else 26.dp))
            Text(title, color = Color.White, fontSize = if (title.length > 22) 28.sp else 38.sp, lineHeight = if (title.length > 22) 32.sp else 42.sp,
                fontWeight = FontWeight.Bold, maxLines = 3, modifier = Modifier.widthIn(max = 560.dp))
            if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = Neo.Soft, fontSize = 14.sp, modifier = Modifier.widthIn(max = 560.dp).padding(top = 6.dp))
        }
    }
}
@Composable
fun Synopsis(t: String) {
    if (t.isNotBlank()) Text(t, color = Neo.Soft, fontSize = 15.sp, lineHeight = 22.sp, fontFamily = FontFamily.SansSerif, modifier = Modifier.widthIn(max = 560.dp).padding(top = 16.dp))
}

@Composable
fun FootballContent(liveItems: List<Ch>, onPlay: (Ch) -> Unit) {
    val ctx = LocalContextSafe()
    var token by remember { mutableStateOf(Foot.token(ctx)) }
    var draft by remember { mutableStateOf("") }
    var off by remember { mutableStateOf(Foot.clubsOff(ctx)) }
    var tries by remember { mutableIntStateOf(0) }
    var res by remember { mutableStateOf<FResult?>(null) }
    LaunchedEffect(token, tries) {
        res = null
        res = withContext(Dispatchers.IO) { Foot.load(ctx) }
    }
    val sportReps = remember(liveItems) {
        // Diffuseurs francophones demandés
        val kw = listOf("CANAL+", "CANAL +", "BEIN", "DAZN", "DISNEY", "RMC SPORT", "EUROSPORT", "LIGUE 1")
        liveItems.filter { ch ->
            ch.url != null && kw.any { ch.name.uppercase().contains(it) } && (isFranco(ch.name) || isFranco(ch.group))
        }.groupBy { it.nk }.map { it.value[0] }.sortedBy { it.name }
    }
    // Chaînes de la playlist susceptibles de diffuser chaque compétition, francophones d'abord
    val airing = remember(liveItems) {
        Foot.COMPS.associate { (code, _) ->
            code to liveItems.filter { it.url != null && Foot.airs(code, it.name) }.groupBy { it.nk }.map { it.value[0] }
                .sortedByDescending { isFranco(it.name) || isFranco(it.group) }.take(8)
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (sportReps.isNotEmpty()) {
            item { RailTitle("Chaînes sport", null) }
            item {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(sportReps) { ch ->
                        Row(
                            Modifier.padding(end = 8.dp).tvFocus(cutShape(10.dp)).clip(cutShape(10.dp)).background(Color(0xFF141B2B))
                                .clickable { onPlay(ch) }.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(26.dp).clip(cutShape(6.dp)).background(Color(0xFF07080F)), contentAlignment = Alignment.Center) {
                                if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                else NeoIcon(Ic.Foot, 16.dp, Neo.Cyan)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(ch.name, color = Color.White, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (token.isBlank()) item {
            Column(Modifier.widthIn(max = 560.dp).padding(16.dp)) {
                Text("Colle ta clé gratuite football-data.org pour voir les matchs de tes clubs.", color = Neo.Soft, fontSize = 14.sp, lineHeight = 20.sp)
                OutlinedTextField(draft, { draft = it }, label = { Text("Clé football-data.org") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp))
                NeoButton("Enregistrer", style = 1, icon = Ic.Check) { if (draft.isNotBlank()) { Foot.saveToken(ctx, draft); token = Foot.token(ctx); draft = "" } }
            }
        } else {
            item { RailTitle("Mes clubs", null) }
            item {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(Foot.CLUBS) { c ->
                        NeoChip(c.name, c.name !in off) { off = if (c.name in off) off - c.name else off + c.name; Foot.saveClubsOff(ctx, off) }
                    }
                }
            }
            val r = res
            if (r == null) item { Box(Modifier.fillMaxWidth().padding(26.dp), Alignment.Center) { CircularProgressIndicator() } }
            else {
                r.error?.let { e ->
                    item {
                        Column(Modifier.padding(16.dp)) {
                            Text(e, color = Color(0xFFFF8A80), fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp))
                            NeoButton("Réessayer", icon = Ic.Refresh) { tries++ }
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (r.matches.isNotEmpty()) items(Foot.CLUBS.filter { it.name !in off }) { c ->
                    val next = Foot.nextOf(r.matches, c, now); val last = Foot.lastOf(r.matches, c)
                    RailTitle(c.name, null)
                    if (next != null) MatchRow(if (next.live) "En cours" else "Prochain match", next, airing[next.comp].orEmpty(), onPlay)
                    if (last != null) MatchRow("Dernier match", last, null, onPlay)
                    if (next == null && last == null) Text("Aucun match sur cette période.", color = Neo.Dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                else if (r.error == null) item { Text("Aucun match sur cette période.", color = Neo.Dim, modifier = Modifier.padding(16.dp)) }
            }
            item { Box(Modifier.padding(16.dp)) { NeoButton("Changer la clé") { Foot.saveToken(ctx, ""); token = "" } } }
        }
    }
}

// channels = null : match terminé, pas de chaîne à proposer
@Composable
fun MatchRow(label: String, m: FMatch, channels: List<Ch>?, onPlay: (Ch) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(cutShape(16.dp)).background(Color(0xD90E1320)).padding(horizontal = 14.dp, vertical = 11.dp)) {
        Text("$label  ·  ${Foot.COMPS.toMap()[m.comp]}  ·  ${fmtMatch(m.ts)}", color = Neo.Dim, fontSize = 12.sp)
        val score = if ((m.done || m.live) && m.hs >= 0 && m.aws >= 0) "${m.hs} - ${m.aws}" else "—"
        Text("${m.home}  $score  ${m.away}", color = Color.White, fontSize = 16.sp, maxLines = 2, fontWeight = FontWeight.SemiBold)
        if (channels != null && channels.isEmpty()) Text("Aucune chaîne correspondante", color = Neo.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        if (!channels.isNullOrEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState())) {
                channels.forEach { ch ->
                    Text(
                        ch.name, color = Color(0xFF22E5FF), fontSize = 12.sp, maxLines = 1,
                        modifier = Modifier.padding(end = 8.dp).tvFocus(cutShape(8.dp)).clip(cutShape(8.dp))
                            .background(Color(0x2622E5FF)).clickable { onPlay(ch) }.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

// Cartes d'un type (films ou séries), gardées quand on change d'onglet
private class DiscoverTab {
    var cards by mutableStateOf(List<TasteCard?>(Taste.CARDS) { null })
    var pools by mutableStateOf<TastePools?>(null)
    val gone = HashMap<Int, Double>()        // score de la carte partie, par place
    val shown = HashMap<String, Int>()       // dossiers déjà montrés
}

// Découverte : 6 cartes à noter (1 = j'aime, -1 = pas pour moi, 0 = pas vu)
@Composable
fun DiscoverScreen(films: List<Ch>, shows: List<Ch>, startTv: Boolean, fav: Set<String>, liked: Set<String>, disliked: Set<String>, skipped: Set<String>,
                   onVerdict: (Ch, Int) -> Unit, onReset: () -> Unit, onOpen: (Ch) -> Unit, onBack: () -> Unit) {
    BackHandler { onBack() }
    val ctx = LocalContextSafe()
    var tv by remember { mutableStateOf(startTv) }
    val tabs = remember { listOf(DiscoverTab(), DiscoverTab()) }
    val tab = tabs[if (tv) 1 else 0]
    val catalog = if (tv) shows else films
    val mine = Taste.ofType(liked, tv)
    var askReset by remember { mutableStateOf(false) }
    LaunchedEffect(tv, films, shows, liked, disliked, skipped) {
        if (catalog.isEmpty()) return@LaunchedEffect
        val p = withContext(Dispatchers.IO) { Taste.pools(ctx, films, shows, tv, fav, liked, disliked, skipped) }
        val before = tab.cards
        tab.cards = Taste.fill(before, p, tab.gone, tab.shown)
        tab.cards.forEachIndexed { i, c -> if (c != null && before[i] == null) { tab.shown[c.item.folder] = (tab.shown[c.item.folder] ?: 0) + 1 } }
        tab.gone.clear()
        tab.pools = p
    }
    fun vote(i: Int, c: TasteCard, v: Int) {
        tab.gone[i] = c.score
        tab.cards = tab.cards.mapIndexed { j, x -> if (j == i) null else x }
        onVerdict(c.item.ch, v)
    }
    val cards = tab.cards; val gone = tab.gone
    val kind = if (tv) "séries" else "films"
    NeoScreen(dim = 0.6f) { Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            NeoIconBtn(Ic.Back, "Retour") { onBack() }
            Text("Découverte", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            NeoChip("Films", !tv) { tv = false }
            NeoChip("Séries", tv) { tv = true }
            Spacer(Modifier.weight(1f))
            NeoButton("Tout réinitialiser", icon = Ic.Restart) { askReset = true }
        }
        val p = tab.pools
        Text(when {
            catalog.isEmpty() -> "Les $kind se chargent…"
            p == null -> "Je prépare tes cartes…"
            p.learning && mine.isEmpty() -> "Je ne connais pas encore tes goûts en $kind. Note des titres que tu as vus (${p.votes} sur ${Taste.LEARN})."
            p.learning -> "J'apprends tes goûts en $kind (${p.votes} sur ${Taste.LEARN})."
            p.top.isEmpty() -> "${p.votes} votes sur les $kind."
            else -> "Surtout ${p.top.joinToString(" et ")}, d'après ${p.votes} votes sur les $kind."
        }, color = Neo.Soft, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 10.dp))
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(Triple(Ic.Dislike, "Pas pour moi", Neo.Pink), Triple(Ic.Next, "Pas vu", Neo.Soft), Triple(Ic.Like, "J'aime", Neo.Cyan)).forEach { (ic, label, col) ->
                NeoIcon(ic, 14.dp, col); Text(label, color = Neo.Soft, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, end = 16.dp))
            }
        }
        if (p != null && cards.all { it == null }) Text("Plus rien à proposer pour l'instant.", color = Neo.Dim, fontSize = 14.sp)
        LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(Taste.CARDS) { i ->
                val c = cards[i]
                if (c == null) Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f), Alignment.Center) { if (p == null || gone.containsKey(i)) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
                else Column {
                    PosterView(posterOf(c.item.group), Modifier.fillMaxWidth()) { onOpen(c.item.ch) }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        NeoIconBtn(Ic.Dislike, "Pas pour moi", tint = Neo.Pink) { vote(i, c, -1) }
                        NeoIconBtn(Ic.Next, "Pas vu", tint = Neo.Soft) { vote(i, c, 0) }
                        NeoIconBtn(Ic.Like, "J'aime", tint = Neo.Ink, fill = Neo.Cyan) { vote(i, c, 1) }
                    }
                }
            }
        }
    } }
    if (askReset) AlertDialog(
        onDismissRequest = { askReset = false },
        title = { Text("Tout réinitialiser, films et séries ?", color = Color.White) },
        text = { Text("Tes J'aime, Pas pour moi et Pas vu seront effacés pour les films ET pour les séries. Tes favoris restent.", color = Neo.Soft) },
        confirmButton = { NeoButton("Effacer les deux", style = 2) {
            askReset = false
            tabs.forEach { t -> t.gone.clear(); t.shown.clear(); t.pools = null; t.cards = List(Taste.CARDS) { null } }
            onReset()
        } },
        dismissButton = { NeoButton("Annuler") { askReset = false } }
    )
}

// Réglages du Live : catégories affichées et guide de secours
@Composable
fun LiveSettings(counts: Map<String, Int>, hidden: Set<String>, onHidden: (Set<String>) -> Unit,
                 backupOn: Boolean, backupUrl: String, backupBusy: Boolean, backup: EpgStore.Backup?,
                 onBackup: (Boolean, String) -> Unit, onTest: (String) -> Unit, onClose: () -> Unit) {
    var guide by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(backupUrl) }
    var sorted by remember { mutableIntStateOf(0) }
    val all = counts.keys
    fun put(ns: Set<String>) { onHidden(ns); sorted++ }
    fun close() { if (url.trim() != backupUrl) onBackup(backupOn, url); onClose() }
    // Cochées d'abord, puis A-Z. Une case cochée ne change de place qu'à la prochaine ouverture, pour garder le focus.
    val order = remember(all, sorted, query) {
        val abc = java.text.Collator.getInstance(java.util.Locale.FRENCH)
        all.filter { catLabel(it).contains(query.trim(), true) }
            .sortedWith { a, b -> val d = (a in hidden).compareTo(b in hidden); if (d != 0) d else abc.compare(catLabel(a), catLabel(b)) }
    }
    val checked = remember(all, hidden) { all.filter { it !in hidden }.sortedBy { catLabel(it).lowercase() } }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.95f).widthIn(max = 820.dp).fillMaxHeight(0.94f).clip(cutShape(16.dp)).background(Color(0xFF0E1320)).padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeoButton("Catégories", style = if (guide) 0 else 1, big = true) { guide = false }
                    NeoButton("Guide TV", style = if (guide) 1 else 0, big = true) { guide = true }
                }
                NeoIconBtn(Ic.Close, "Fermer", size = 48.dp) { close() }
            }
            Spacer(Modifier.height(10.dp))
            if (guide) Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                Text("Guide de secours", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("Complète seulement les chaînes sans programme. Le guide de ta playlist reste prioritaire.", color = Neo.Soft, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 8.dp))
                Row(Modifier.fillMaxWidth().tvFocus(cutShape(12.dp)).clip(cutShape(12.dp)).background(Color(0x14FFFFFF))
                    .toggleable(backupOn, role = Role.Switch) { onBackup(it, url) }.heightIn(min = 60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Utiliser le guide de secours", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(checked = backupOn, onCheckedChange = null)
                }
                OutlinedTextField(url, { url = it }, label = { Text("Adresse XMLTV (.xml ou .gz)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
                Text("Choisis le guide d'un seul pays : c'est plus léger.", color = Neo.Dim, fontSize = 16.sp, modifier = Modifier.padding(bottom = 12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NeoButton(if (backup?.failed == true) "Réessayer" else "Tester", style = 1, icon = if (backup?.failed == true) Ic.Refresh else Ic.Check, big = true) { if (!backupBusy) onTest(url) }
                    if (backupBusy) CircularProgressIndicator(Modifier.padding(start = 14.dp).size(24.dp), strokeWidth = 2.dp)
                }
                if (backup != null && !backupBusy) Text(backup.message, color = if (backup.failed) Color(0xFFFF8A80) else Neo.Cyan, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 12.dp))
            }
            else LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item {
                    OutlinedTextField(query, { query = it }, label = { Text("Rechercher une catégorie") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("${checked.size} cochées / ${all.size}", color = Neo.Cyan, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
                }
                if (checked.isNotEmpty()) item {
                    LazyRow(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(checked) { g ->
                            Row(Modifier.tvFocus(cutShape(12.dp)).clip(cutShape(12.dp)).background(Neo.Cyan).clickable { onHidden(hidden + g) }
                                .heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(catLabel(g), color = Neo.Ink, fontSize = 16.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(8.dp)); NeoIcon(Ic.Close, 13.dp, Neo.Ink)
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeoButton("Tout afficher", big = true) { put(hidden - all) }
                        NeoButton("Tout masquer", big = true) { put(hidden + all) }
                        NeoButton("Inverser", big = true) { put((hidden - all) + (all - hidden)) }
                        NeoButton("Francophones seulement", big = true) { put((hidden - all) + all.filter { !isFranco(it) }) }
                        NeoButton("Masquer les adultes", big = true) { put(hidden + all.filter { isAdult(it) }) }
                    }
                }
                items(order, key = { it }) { g ->
                    val on = g !in hidden
                    Row(Modifier.padding(vertical = 4.dp).fillMaxWidth().tvFocus(cutShape(14.dp)).clip(cutShape(14.dp)).background(if (on) Color(0x2622E5FF) else Color(0x0DFFFFFF))
                        .toggleable(on, role = Role.Checkbox) { onHidden(if (on) hidden + g else hidden - g) }.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(catLabel(g), color = Color.White, fontSize = 18.sp, lineHeight = 22.sp, maxLines = 2, fontWeight = FontWeight.SemiBold)
                            Text("${counts[g]} ${if (counts[g] == 1) "chaîne" else "chaînes"}", color = Neo.Soft, fontSize = 16.sp)
                        }
                        Box(Modifier.size(34.dp).clip(cutShape(10.dp)).background(if (on) Neo.Cyan else Color(0x33FFFFFF)), contentAlignment = Alignment.Center) { if (on) NeoIcon(Ic.Check, 20.dp, Neo.Ink) }
                    }
                }
                if (order.isEmpty()) item { Text("Aucune catégorie trouvée.", color = Neo.Dim, fontSize = 16.sp, modifier = Modifier.padding(12.dp)) }
            }
        }
    }
}

@Composable
fun VodInfoScreen(ch: Ch, cfg: Cfg, resumed: Boolean, fav: Boolean, onFav: () -> Unit, onPlay: (String) -> Unit,
                  copies: List<Ch> = emptyList(), onCopy: (Ch) -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    var info by remember { mutableStateOf<VodInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    val sid = ch.streamId
    LaunchedEffect(ch.url, ch.srcIdx) {
        loading = true
        try { info = withContext(Dispatchers.IO) { if (sid != null && cfg.kind != "stalker") Api.vodInfo(cfg, sid) else null } }
        catch (_: Exception) { info = null }
        finally { loading = false }
    }
    BackHandler { onBack() }
    val art = rememberArt(ch.name, false)
    val i = info
    val plot = (i?.plot ?: "").ifBlank { art.overview }
    NeoScreen(art.image, i?.image?.ifEmpty { ch.logo } ?: ch.logo) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            DetailHead(ch.name, listOfNotNull(ratingNum(i?.rating?.ifBlank { ch.rating } ?: ch.rating)?.let { "%.1f / 10".format(it) },
                i?.genre?.takeIf { it.isNotBlank() }, i?.duration?.takeIf { it.isNotBlank() }), onBack)
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    NeoButton(if (resumed) "Reprendre" else "Regarder", style = 1, icon = Ic.Play, big = true) { onPlay(plot) }
                    CopyButton(copies, ch, onPick = onCopy)
                    i?.trailer?.takeIf { it.isNotBlank() }?.let { tr ->
                        NeoButton("Bande-annonce", style = 2, big = true) {
                            val url = if (tr.startsWith("http")) tr
                            else "https://www.youtube.com/watch?v=" + tr.substringAfterLast("=").substringAfterLast("/").substringBefore("&")
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        }
                    }
                    NeoIconBtn(if (fav) Ic.HeartOn else Ic.Heart, "Favori", tint = if (fav) Neo.Pink else Color.White, size = 48.dp) { onFav() }
                }
                if (loading) Text("Chargement des infos…", color = Neo.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                Synopsis(plot)
                i?.director?.takeIf { it.isNotBlank() }?.let { Text("Réalisation : $it", color = Neo.Dim, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp)) }
                i?.cast?.takeIf { it.isNotBlank() }?.let { Text("Avec $it", color = Neo.Dim, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.widthIn(max = 560.dp).padding(top = 4.dp)) }
            }
        }
    }
}
