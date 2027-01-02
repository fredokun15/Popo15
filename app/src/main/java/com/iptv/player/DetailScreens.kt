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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SeriesScreen(data: SeriesData, lastKey: String, followed: Boolean, onFollow: () -> Unit, onPlay: (Ch, List<Ch>) -> Unit, onBack: () -> Unit) {
    BackHandler { onBack() }
    // S'ouvre sur la saison du dernier épisode lancé
    var season by remember(data.name) {
        mutableStateOf(data.seasons.firstOrNull { s -> data.episodesBySeason[s]?.any { favKey(it) == lastKey } == true } ?: data.seasons.firstOrNull() ?: "")
    }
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
                    if (eps.isNotEmpty()) Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val last = eps.firstOrNull { favKey(it) == lastKey }
                        NeoButton(if (last != null) "Reprendre ${last.name.substringBefore(" · ")}" else "Regarder ${eps[0].name.substringBefore(" · ")}", style = 1, icon = Ic.Play, big = true) { onPlay(last ?: eps[0], eps) }
                        NeoButton(if (followed) "Suivie" else "Suivre", style = if (followed) 0 else 2, icon = if (followed) Ic.Check else Ic.Plus, big = true) { onFollow() }
                    }
                    Synopsis(data.plot.ifBlank { art.overview })
                }
                if (data.seasons.size > 1)
                    LazyRow(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                        items(data.seasons) { se -> NeoChip(if (se.toIntOrNull() != null) "Saison $se" else se, se == season) { season = se } }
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
    var matches by remember { mutableStateOf<List<FMatch>?>(null) }
    var err by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try { matches = withContext(Dispatchers.IO) { Foot.fixtures(ctx) } } catch (_: Exception) { err = true }
    }
    val sportReps = remember(liveItems) {
        // Diffuseurs francophones demandés
        val kw = listOf("CANAL+", "CANAL +", "BEIN", "DAZN", "DISNEY", "RMC SPORT", "EUROSPORT", "LIGUE 1")
        liveItems.filter { ch ->
            ch.url != null && kw.any { ch.name.uppercase().contains(it) } && (isFranco(ch.name) || isFranco(ch.group))
        }.groupBy { it.nk }.map { it.value[0] }.sortedBy { it.name }
    }
    fun channelsFor(m: FMatch): List<Ch> {
        val h = teamTokens(m.home); val a = teamTokens(m.away)
        if (h.isEmpty() || a.isEmpty()) return emptyList()
        return liveItems.asSequence().filter { ch ->
            ch.url != null && run { val n = footKey(ch.name); h.any { n.contains(it) } && a.any { n.contains(it) } }
        }.groupBy { it.nk }.map { it.value[0] }.take(6)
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
        if (matches == null && !err) item { Box(Modifier.fillMaxWidth().padding(26.dp), Alignment.Center) { CircularProgressIndicator() } }
        if (err) item { Text("Planning indisponible pour le moment (réseau). Les chaînes sport restent accessibles ci-dessus.", color = Color(0xFF8B98A9), fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
        matches?.let { ms ->
            if (ms.isEmpty() && !err) item { Text("Aucun match à venir trouvé.", color = Color(0xFF8B98A9), modifier = Modifier.padding(16.dp)) }
            Foot.LEAGUES.forEach { (lname, _) ->
                val lm = ms.filter { it.league == lname && it.ts > System.currentTimeMillis() - 2 * 60 * 60 * 1000L }
                if (lm.isNotEmpty()) {
                    item { RailTitle(lname, null) }
                    items(lm) { m -> MatchRow(m, channelsFor(m), onPlay) }
                }
            }
        }
    }
}

@Composable
fun MatchRow(m: FMatch, channels: List<Ch>, onPlay: (Ch) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(cutShape(16.dp)).background(Color(0xD90E1320)).padding(horizontal = 14.dp, vertical = 11.dp)) {
        Text(fmtMatch(m.ts), color = Color(0xFF8B98A9), fontSize = 11.sp)
        Text("${m.home}  —  ${m.away}", color = Color.White, fontSize = 16.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
        if (channels.isNotEmpty()) {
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

@Composable
fun RowScope.DiscoverBtn(icon: Ic, label: String, col: Color, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(cutShape(14.dp)).background(col.copy(alpha = 0.55f))
            .tvFocus(cutShape(14.dp)).clickable { onClick() }.padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        NeoIcon(icon, 24.dp, Color.White)
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1)
    }
}

// Découverte : note des films (aimé / pas pour moi / pas vu) pour affiner les recommandations
@Composable
fun DiscoverScreen(candidates: List<Ch>, onVerdict: (Ch, Int) -> Unit, onOpen: (Ch) -> Unit, onBack: () -> Unit) {
    BackHandler { onBack() }
    var idx by remember { mutableIntStateOf(0) }
    var rated by remember { mutableIntStateOf(0) }
    NeoScreen(poster = candidates.getOrNull(idx)?.logo ?: "", dim = 0.6f) { Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NeoIconBtn(Ic.Back, "Retour") { onBack() }
            Spacer(Modifier.weight(1f))
            Text("Découverte", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("$rated notés", color = Color(0xFF8B98A9), fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        val ch = candidates.getOrNull(idx)
        if (ch == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(
                    if (candidates.isEmpty()) "Ouvre d'abord tes films, puis reviens ici." else "Tout est noté ! Tes recommandations sont à jour.",
                    color = Color(0xFF8B98A9), fontSize = 14.sp
                )
            }
            return@Column
        }
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.weight(1f).fillMaxWidth().clip(cutShape(18.dp)).background(Color(0x990E1320)).clickable { onOpen(ch) },
                contentAlignment = Alignment.Center
            ) {
                if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(8.dp))
                else Text(ch.name, color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(16.dp))
                RatingRing(ch.rating, Modifier.align(Alignment.TopEnd).padding(10.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text(ch.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(catLabel(ch.group), color = Color(0xFF8B98A9), fontSize = 12.sp)
            Text("Appuie sur l'affiche pour voir la fiche", color = Color(0xFF66738A), fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiscoverBtn(Ic.Dislike, "Pas pour moi", Color(0xFFDB2360)) { onVerdict(ch, -1); rated++; idx++ }
            DiscoverBtn(Ic.Next, "Pas vu", Color(0xFF3A4252)) { idx++ }
            DiscoverBtn(Ic.Like, "J'aime", Color(0xFF21D07A)) { onVerdict(ch, 1); rated++; idx++ }
        }
    } }
}

@Composable
fun VodInfoScreen(ch: Ch, cfg: Cfg, resumed: Boolean, fav: Boolean, onFav: () -> Unit, onPlay: (String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    var info by remember { mutableStateOf<VodInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    val sid = ch.streamId
    LaunchedEffect(sid) {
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
