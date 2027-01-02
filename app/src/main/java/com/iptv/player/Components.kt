package com.iptv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class WideItem(val title: String, val line: String, val sub: String, val image: String, val crop: Boolean, val onClick: () -> Unit)
// Rangée de vignettes paysage : prochains épisodes, chaînes
@Composable
fun WideRail(title: String, list: List<WideItem>, onTitle: (() -> Unit)? = null) {
    if (list.isEmpty()) return
    RailTitle(title, onTitle)
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(list) { w ->
            val width = if (w.crop) 210.dp else 130.dp
            Box(
                Modifier.width(width).padding(end = 10.dp).tvFocus(RoundedCornerShape(12.dp), grow = true).clickable { w.onClick() }
                    .aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF141B2B))
            ) {
                if (w.image.isNotEmpty()) AsyncImage(model = w.image, contentDescription = null,
                    contentScale = if (w.crop) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(if (w.crop) 0.dp else 14.dp))
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xF207080F))))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(w.title, color = Color.White, fontSize = if (w.crop) 13.sp else 11.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                    if (w.line.isNotEmpty()) Text(w.line, color = Color(0xFF22E5FF), fontSize = 11.sp, maxLines = 1)
                    if (w.sub.isNotEmpty()) Text(w.sub, color = Color(0xFFB9C2CE), fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }
}

fun ratingNum(r: String): Double? {
    val v = r.trim().replace(',', '.').toDoubleOrNull() ?: return null
    return if (v > 0.0) v else null
}

@Composable
fun RatingRing(rating: String, modifier: Modifier = Modifier) {
    val v = ratingNum(rating) ?: return
    val pct = (v / 10.0).coerceIn(0.0, 1.0).toFloat()
    val col = when { v >= 7.0 -> Color(0xFF21D07A); v >= 5.0 -> Color(0xFFD2D531); else -> Color(0xFFDB2360) }
    Box(modifier.size(34.dp).clip(CircleShape).background(Color(0xE6081C22)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(28.dp)) {
            drawArc(Color(0x33FFFFFF), -90f, 360f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            drawArc(col, -90f, 360f * pct, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
        Text("${(pct * 100).toInt()}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun RatingBadge(rating: String, modifier: Modifier = Modifier) {
    val v = ratingNum(rating) ?: return
    Box(
        modifier.background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text("⭐ ${"%.1f".format(v)}", color = Color(0xFFF5C518), fontSize = 10.sp, maxLines = 1)
    }
}

// Indicateur de focus pour la télécommande (Android TV) : liseré + léger agrandissement
@Composable
fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(10.dp), grow: Boolean = false): Modifier {
    var f by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { f = it.isFocused }
        .then(if (f && grow) Modifier.scale(1.08f) else Modifier)
        .border(if (f) 2.5.dp else 0.dp, if (f) Color(0xFF22E5FF) else Color.Transparent, shape)
}

// Palette néon : une teinte par playlist (source)
val SRC_COLORS = listOf(
    Color(0xFF22E5FF), Color(0xFFFF3D8B), Color(0xFFF5F547), Color(0xFF9D5CFF),
    Color(0xFF39FF88), Color(0xFFFF8A3D), Color(0xFF4DA3FF), Color(0xFFFF5CE1)
)
fun srcColor(idx: Int): Color = SRC_COLORS[((idx % SRC_COLORS.size) + SRC_COLORS.size) % SRC_COLORS.size]

@Composable
fun SectionBtn(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp),
        color = if (active) Color(0xFF22E5FF) else Color.Transparent,
        modifier = Modifier.tvFocus(RoundedCornerShape(22.dp))
    ) {
        Text(
            label, color = if (active) Color(0xFF05080F) else Color(0xFF8FA0B5), fontSize = 13.sp, maxLines = 1,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        )
    }
}

@Composable
fun NavIcon(icon: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF0E1320)).tvFocus(CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(icon, fontSize = 15.sp, color = Color.White) }
}

@Composable
fun PillButton(label: String, filled: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp),
        color = if (filled) Color(0xFF22E5FF) else Color(0xFF141B2B)
    ) {
        Text(
            label, color = if (filled) Color(0xFF05080F) else Color(0xFFCAD4E0), fontSize = 13.sp, maxLines = 1,
            fontWeight = if (filled) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        )
    }
}

@Composable
fun CatRow(name: String, selected: Boolean, fav: Boolean, onPick: () -> Unit, onFav: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0x3322E5FF) else Color.Transparent)
    ) {
        Text(catLabel(name), color = if (selected) Color(0xFF22E5FF) else Color(0xFFE6EDF3), maxLines = 2, fontSize = 13.sp, lineHeight = 15.sp,
            modifier = Modifier.weight(1f).tvFocus().clickable { onPick() }.padding(horizontal = 8.dp, vertical = 9.dp))
        Text(if (fav) "★" else "☆", color = if (fav) Color(0xFFF5A623) else Color(0xFF66738A),
            fontSize = 15.sp, modifier = Modifier.tvFocus(CircleShape).clickable { onFav() }.padding(8.dp))
    }
}

@Composable
fun ChannelList(
    groups: List<List<Ch>>,
    liveEpg: Boolean,
    favUrls: Set<String>,
    onFav: (Ch) -> Unit,
    epgReady: Int,
    multiSource: Boolean = false,
    onClick: (List<Ch>) -> Unit
) {
    if (groups.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Rien ici.", color = Color.Gray) }; return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(groups.take(3000)) { g ->
            val ch = g[0]
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp)).tvFocus(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0E1320)).clickable { onClick(g) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF07080F)),
                    contentAlignment = Alignment.Center) {
                    if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(3.dp))
                    else Text("TV", color = Color(0xFF8B98A9), fontSize = 11.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ch.name, color = Color.White, fontSize = 15.sp, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (multiSource) {
                            g.distinctBy { it.srcIdx }.filter { it.sourceName.isNotBlank() }.take(2).forEach { v ->
                                val col = srcColor(v.srcIdx)
                                Box(
                                    Modifier.padding(end = 5.dp, top = 2.dp).clip(RoundedCornerShape(6.dp))
                                        .background(col.copy(alpha = 0.22f)).padding(horizontal = 6.dp, vertical = 1.dp)
                                ) { Text(v.sourceName, color = col, fontSize = 10.sp, maxLines = 1) }
                            }
                        }
                        if (liveEpg && ch.epgId.isNotEmpty()) {
                            val now = remember(epgReady, ch.epgId, ch.srcIdx) { EpgStore.nowNext(ch.srcIdx, ch.epgId).first }
                            if (!now.isNullOrBlank()) Text(now, color = Color(0xFF8B98A9), fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                if (g.size > 1) QualityBadge(g.size)
                if (ch.url != null) {
                    Text(if (favKey(ch) in favUrls) "♥" else "♡",
                        color = if (favKey(ch) in favUrls) Color(0xFFE53964) else Color(0xFF66738A),
                        fontSize = 18.sp, modifier = Modifier.tvFocus(CircleShape).clickable { onFav(ch) }.padding(start = 8.dp, end = 4.dp))
                }
                if (ch.seriesId != null) Text("›", color = Color.Gray, fontSize = 18.sp)
            }
        }
    }
}

@Composable
fun QualityBadge(n: Int) {
    Box(
        Modifier.padding(start = 6.dp).background(Color(0xFF22E5FF), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) { Text("×$n", color = Color.White, fontSize = 11.sp) }
}

// Rangée horizontale façon Netflix (une catégorie = une ligne qui défile)
@Composable
fun RailTitle(title: String, onTitle: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(3.dp).height(15.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF22E5FF)))
        Spacer(Modifier.width(8.dp))
        Text(title.uppercase(), color = Color.White, fontSize = 13.sp, maxLines = 1, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (onTitle != null) Text("TOUT ›", color = Color(0xFF22E5FF), fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.clickable { onTitle() })
    }
}

@Composable
fun Rail(title: String, groups: List<List<Ch>>, onTitle: (() -> Unit)?, onItem: (List<Ch>) -> Unit) {
    if (groups.isEmpty()) return
    RailTitle(title, onTitle)
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(groups) { g -> PosterCard(g, 104.dp) { onItem(g) } }
    }
}

// Rangée Tendances (TMDB) : affiches externes, matchées avec le catalogue
@Composable
fun TrendRail(title: String, list: List<TrendItem>, inCatalog: (TrendItem) -> Boolean, onClick: (TrendItem) -> Unit) {
    if (list.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(3.dp).height(15.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF3D8B)))
        Spacer(Modifier.width(8.dp))
        Text(title.uppercase(), color = Color.White, fontSize = 13.sp, maxLines = 1, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
    }
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(list) { t ->
            val has = inCatalog(t)
            Column(Modifier.width(104.dp).padding(end = 10.dp).tvFocus(RoundedCornerShape(12.dp), grow = true).clickable { onClick(t) }) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF141B2B)), contentAlignment = Alignment.Center) {
                    if (t.poster.isNotEmpty()) AsyncImage(model = t.poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text(t.title, color = Color.White, fontSize = 11.sp, maxLines = 3, modifier = Modifier.padding(6.dp))
                    if (!has) {
                        Box(Modifier.fillMaxSize().background(Color(0x99000000)))
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC000000)).padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
                            Text("Pas au catalogue", color = Color(0xFFB9C2CE), fontSize = 9.sp, maxLines = 1)
                        }
                    }
                }
                Text(t.title, color = Color.White, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                if (t.year.isNotBlank()) Text(t.year, color = Color(0xFF8B98A9), fontSize = 10.sp)
            }
        }
    }
}

// Affiche cyberpunk : dégradé sombre + badges
@Composable
fun PosterCard(g: List<Ch>, width: Dp, onClick: () -> Unit) {
    val ch = g[0]
    Column(Modifier.width(width).padding(end = 10.dp).tvFocus(RoundedCornerShape(12.dp), grow = true).clickable { onClick() }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF141B2B)),
            contentAlignment = Alignment.Center
        ) {
            if (ch.logo.isNotEmpty()) AsyncImage(model = ch.logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text("▶", color = Color(0xFF22E5FF), fontSize = 18.sp)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xE607080F))))
            if (g.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { QualityBadge(g.size) }
            RatingRing(ch.rating, Modifier.align(Alignment.TopStart).padding(5.dp))
            Text(
                ch.name, color = Color.White, fontSize = 11.sp, maxLines = 2,
                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 7.dp, vertical = 6.dp)
            )
        }
    }
}

// Aperçu d'une chaîne Live dans un cadre (avec EPG) ; clic = plein écran
@Composable
fun LivePreview(ch: Ch, epgReady: Int, urlFor: (Ch) -> String? = { it.url }, onFullscreen: () -> Unit) {
    val ctx = LocalContextSafe()
    val player = remember { buildPlayer(ctx).apply { playWhenReady = true } }
    LaunchedEffect(ch.url) {
        val u = try { withContext(Dispatchers.IO) { urlFor(ch) } } catch (_: Exception) { ch.url }
        if (!u.isNullOrBlank()) { player.setMediaItem(MediaItem.fromUri(u)); player.prepare(); player.play() }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    val now = remember(ch.epgId, ch.srcIdx, epgReady) { EpgStore.nowNext(ch.srcIdx, ch.epgId) }
    Column(Modifier.fillMaxWidth().background(Color(0xFF07080F)).padding(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black).clickable { onFullscreen() }
        ) {
            AndroidView(
                factory = { PlayerView(it).apply { this.player = player; useController = false } },
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text("⛶ Plein écran", color = Color.White, fontSize = 10.sp)
            }
        }
        Text(ch.name, color = Color.White, fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        if (ch.sourceName.isNotBlank()) Text("Playlist : ${ch.sourceName}", color = Color(0xFF66738A), fontSize = 11.sp, maxLines = 1)
        now.first?.let { Text("En cours : $it", color = Color(0xFFCAD4E0), fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(top = 2.dp)) }
        now.second?.let { Text("Ensuite : $it", color = Color(0xFF8B98A9), fontSize = 11.sp, maxLines = 1) }
    }
}

@Composable
fun ChannelGrid(groups: List<List<Ch>>, onClick: (List<Ch>) -> Unit) {
    if (groups.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Rien ici.", color = Color.Gray) }; return }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp)
    ) {
        items(groups.take(3000)) { g ->
            val ch = g[0]
            Column(Modifier.padding(6.dp).tvFocus(RoundedCornerShape(12.dp), grow = true).clickable { onClick(g) }) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF141B2B)),
                    contentAlignment = Alignment.Center
                ) {
                    if (ch.logo.isNotEmpty()) AsyncImage(
                        model = ch.logo, contentDescription = ch.name, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    ) else Text("▶", color = Color(0xFF22E5FF), fontSize = 18.sp)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xE607080F))))
                    if (g.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { QualityBadge(g.size) }
                    RatingRing(ch.rating, Modifier.align(Alignment.TopStart).padding(5.dp))
                    Text(
                        ch.name, color = Color.White, fontSize = 11.sp, maxLines = 2,
                        modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 7.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

fun fmtMatch(ts: Long): String {
    if (ts <= 0) return "Date à confirmer"
    return java.text.SimpleDateFormat("EEE d MMM · HH:mm", java.util.Locale.FRENCH).format(java.util.Date(ts))
}

fun fmtDate(d: String): String = try {
    val p = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(d)
    java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.FRENCH).format(p!!)
} catch (_: Exception) { d }
