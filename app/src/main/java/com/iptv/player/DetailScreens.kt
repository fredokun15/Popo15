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
    Column(Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF0E1320)).clickable { onBack() }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("←", color = Color(0xFF22E5FF), fontSize = 20.sp)
            Spacer(Modifier.width(8.dp))
            Text("Retour", color = Color(0xFF22E5FF), fontSize = 15.sp)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().padding(12.dp)) {
                    AsyncImage(
                        model = data.cover.ifEmpty { null }, contentDescription = data.name, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(112.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF141B2B))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(data.name, color = Color.White, fontSize = 17.sp, maxLines = 3)
                        Spacer(Modifier.height(6.dp))
                        ratingNum(data.rating)?.let { Text("⭐ ${"%.1f".format(it)}", color = Color(0xFFF5C518), fontSize = 13.sp) }
                        if (data.genre.isNotBlank()) Text(data.genre, color = Color(0xFF8B98A9), fontSize = 12.sp, maxLines = 1)
                        if (data.releaseDate.length >= 4) Text(data.releaseDate.take(4), color = Color(0xFF8B98A9), fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        tv?.let { t ->
                            val (label, col) = when (t.status) {
                                "Running", "To Be Determined", "In Development" -> "🟢 En cours" to Color(0xFF22C55E)
                                "Ended" -> "⚪ Terminée" to Color(0xFF8B98A9)
                                else -> (if (t.status.isNotBlank()) t.status else "") to Color(0xFF8B98A9)
                            }
                            if (label.isNotBlank())
                                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(col.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                                    Text(label, color = col, fontSize = 12.sp)
                                }
                            if (t.nextDate.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("Prochain épisode : ${fmtDate(t.nextDate)}", color = Color(0xFF22E5FF), fontSize = 12.sp)
                            }
                        }
                        if (data.seasons.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            PillButton(if (followed) "✓ Suivie" else "+ Suivre", filled = followed) { onFollow() }
                        }
                    }
                }
                if (data.plot.isNotBlank())
                    Text(data.plot, color = Color(0xFFCAD4E0), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                if (data.seasons.size > 1)
                    LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                        items(data.seasons) { se ->
                            val sel = se == season
                            Text(
                                if (se.toIntOrNull() != null) "Saison $se" else se, color = if (sel) Color.White else Color(0xFFCAD4E0), fontSize = 13.sp,
                                modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                                    .background(if (sel) Color(0xFF22E5FF) else Color(0xFF141B2B))
                                    .clickable { season = se }.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                else Spacer(Modifier.height(6.dp))
            }
            items(eps) { ep ->
                Row(
                    Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(8.dp)).clickable { onPlay(ep, eps) }.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(98.dp).height(55.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF141B2B)), contentAlignment = Alignment.Center) {
                        if (ep.logo.isNotEmpty()) AsyncImage(model = ep.logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Text("▶", color = Color(0xFF22E5FF), fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(ep.name, color = Color.White, fontSize = 13.sp, maxLines = 2, modifier = Modifier.weight(1f))
                    if (lastKey.isNotEmpty() && favKey(ep) == lastKey) Text("Dernier vu", color = Color(0xFF22E5FF), fontSize = 10.sp)
                }
            }
            if (eps.isEmpty()) item { Text("Aucun épisode disponible.", color = Color(0xFF8B98A9), modifier = Modifier.padding(16.dp)) }
        }
    }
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
            item { Text("Chaînes sport", color = Color(0xFF8B98A9), fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) }
            item {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    items(sportReps) { ch ->
                        Row(
                            Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)).background(Color(0xFF141B2B))
                                .clickable { onPlay(ch) }.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF07080F)), contentAlignment = Alignment.Center) {
                                if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                else Text("⚽", fontSize = 12.sp)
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
                    item { Text(lname, color = Color(0xFF22E5FF), fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 2.dp)) }
                    items(lm) { m -> MatchRow(m, channelsFor(m), onPlay) }
                }
            }
        }
    }
}

@Composable
fun MatchRow(m: FMatch, channels: List<Ch>, onPlay: (Ch) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(fmtMatch(m.ts), color = Color(0xFF8B98A9), fontSize = 11.sp)
        Text("${m.home}  —  ${m.away}", color = Color.White, fontSize = 14.sp, maxLines = 1)
        if (channels.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState())) {
                channels.forEach { ch ->
                    Text(
                        "📺 ${ch.name}", color = Color(0xFF22E5FF), fontSize = 12.sp, maxLines = 1,
                        modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
                            .background(Color(0x2622E5FF)).clickable { onPlay(ch) }.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }
        Divider(color = Color(0x0DFFFFFF), modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun RowScope.DiscoverBtn(icon: String, label: String, col: Color, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(col.copy(alpha = 0.18f))
            .tvFocus(RoundedCornerShape(14.dp)).clickable { onClick() }.padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(icon, fontSize = 22.sp)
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
    Column(Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("← Retour", color = Color(0xFF22E5FF), fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onBack() }.padding(8.dp))
            Spacer(Modifier.weight(1f))
            Text("✨ Découverte", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF0E1320)).clickable { onOpen(ch) },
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
            DiscoverBtn("👎", "Pas pour moi", Color(0xFFDB2360)) { onVerdict(ch, -1); rated++; idx++ }
            DiscoverBtn("⏭", "Pas vu", Color(0xFF3A4252)) { idx++ }
            DiscoverBtn("👍", "J'aime", Color(0xFF21D07A)) { onVerdict(ch, 1); rated++; idx++ }
        }
    }
}

@Composable
fun VodInfoScreen(ch: Ch, cfg: Cfg, onPlay: (String) -> Unit, onBack: () -> Unit) {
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
    Column(
        Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Retour", color = Color(0xFF22E5FF)) }
        Row {
            val img = (info?.image?.ifEmpty { ch.logo } ?: ch.logo)
            AsyncImage(
                model = img.ifEmpty { null }, contentDescription = ch.name, contentScale = ContentScale.Crop,
                modifier = Modifier.width(120.dp).aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp)).background(Color(0xFF141B2B))
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(ch.name, color = Color.White, fontSize = 20.sp, maxLines = 3)
                info?.let { i ->
                    val chips = listOfNotNull(
                        i.rating.takeIf { it.isNotBlank() }?.let { "★ $it" },
                        i.genre.takeIf { it.isNotBlank() },
                        i.duration.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                    if (chips.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(chips, color = Color(0xFF8B98A9), fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { onPlay(info?.plot ?: "") }) { Text("▶ Lire") }
                info?.trailer?.takeIf { it.isNotBlank() }?.let { tr ->
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        val url = if (tr.startsWith("http")) tr
                        else "https://www.youtube.com/watch?v=" + tr.substringAfterLast("=").substringAfterLast("/").substringBefore("&")
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }) { Text("▶ Bande-annonce") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (loading) Text("Chargement des infos…", color = Color.Gray)
        info?.let { i ->
            if (i.director.isNotBlank()) { Text("Réalisation : ${i.director}", color = Color(0xFF8B98A9), fontSize = 13.sp); Spacer(Modifier.height(4.dp)) }
            if (i.cast.isNotBlank()) { Text("Casting : ${i.cast}", color = Color(0xFF8B98A9), fontSize = 13.sp); Spacer(Modifier.height(12.dp)) }
            if (i.plot.isNotBlank()) Text(i.plot, color = Color(0xFFCDD6E0), fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}
