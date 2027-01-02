package com.iptv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class WideItem(val title: String, val line: String, val sub: String, val image: String, val crop: Boolean,
               val percent: Int = 0, val onFocus: () -> Unit = {}, val onClick: () -> Unit)
// Rangée de vignettes paysage : reprises, prochains épisodes
@Composable
fun WideRail(title: String, list: List<WideItem>, onTitle: (() -> Unit)? = null) {
    if (list.isEmpty()) return
    RailTitle(title, onTitle)
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(list) { w ->
            val shape = cutShape(16.dp)
            Box(
                Modifier.width(212.dp).aspectRatio(16f / 9f).onFocusChanged { if (it.isFocused) w.onFocus() }
                    .tvFocus(shape, grow = true).clip(shape).background(Neo.Card).border(1.dp, Color(0x2EFFFFFF), shape).clickable { w.onClick() }
            ) {
                if (w.image.isNotEmpty()) AsyncImage(model = w.image, contentDescription = null,
                    contentScale = if (w.crop) ContentScale.Crop else ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color(0xF507080F))))
                Column(Modifier.align(Alignment.BottomStart).padding(start = 11.dp, end = 20.dp, bottom = 12.dp)) {
                    Text(w.title, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    if (w.line.isNotEmpty()) Text(w.line, color = Neo.Cyan, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (w.sub.isNotEmpty()) Text(w.sub, color = Neo.Soft, fontSize = 11.sp, maxLines = 1)
                }
                if (w.percent in 1..99) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(w.percent / 100f).height(4.dp).background(Neo.Cyan))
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
        modifier.background(Color(0xCC000000), cutShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text("⭐ ${"%.1f".format(v)}", color = Color(0xFFF5C518), fontSize = 10.sp, maxLines = 1)
    }
}

// Indicateur de focus pour la télécommande (Android TV) : liseré + léger agrandissement
@Composable
fun Modifier.tvFocus(shape: Shape = cutShape(10.dp), grow: Boolean = false): Modifier {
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
fun PillButton(label: String, filled: Boolean = false, onClick: () -> Unit) = NeoButton(label, style = if (filled) 1 else 0, onClick = onClick)

@Composable
fun CatRow(name: String, selected: Boolean, fav: Boolean, onPick: () -> Unit, onFav: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(cutShape(10.dp))
            .background(if (selected) Neo.Cyan else Color.Transparent)
    ) {
        Text(catLabel(name), color = if (selected) Neo.Ink else Neo.Text, maxLines = 2, fontSize = 13.sp, lineHeight = 15.sp,
            modifier = Modifier.weight(1f).tvFocus().clickable { onPick() }.padding(horizontal = 8.dp, vertical = 9.dp))
        Box(Modifier.tvFocus().clickable { onFav() }.padding(9.dp)) { NeoIcon(if (fav) Ic.StarOn else Ic.Star, 15.dp, if (selected) Neo.Ink else if (fav) Neo.Yellow else Neo.Line) }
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
                    .clip(cutShape(14.dp)).tvFocus(cutShape(14.dp))
                    .background(Color(0xD90E1320)).clickable { onClick(g) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(46.dp).clip(cutShape(10.dp)).background(Color(0xFF07080F)),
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
                                    Modifier.padding(end = 5.dp, top = 2.dp).clip(cutShape(6.dp))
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
                    val on = favKey(ch) in favUrls
                    Box(Modifier.padding(start = 6.dp).tvFocus().clickable { onFav(ch) }.padding(9.dp)) { NeoIcon(if (on) Ic.HeartOn else Ic.Heart, 19.dp, if (on) Neo.Pink else Neo.Line) }
                }
                if (ch.seriesId != null) NeoIcon(Ic.Right, 16.dp, Neo.Line)
            }
        }
    }
}

@Composable
fun QualityBadge(n: Int) {
    Box(
        Modifier.padding(start = 6.dp).background(Color(0xFF22E5FF), cutShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) { Text("×$n", color = Neo.Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun RailTitle(title: String, onTitle: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(18.dp).height(4.dp).background(Neo.Pink))
        Spacer(Modifier.width(10.dp))
        Text(title, color = Color.White, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (onTitle != null) Row(Modifier.tvFocus().clickable { onTitle() }.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tout voir", color = Neo.Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(5.dp)); NeoIcon(Ic.Right, 11.dp, Neo.Cyan)
        }
    }
}

class Poster(val title: String, val image: String, val rating: String = "", val count: Int = 1, val dimmed: Boolean = false)

@Composable
fun PosterView(p: Poster, modifier: Modifier, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    val shape = cutShape(16.dp)
    Box(
        modifier.aspectRatio(2f / 3f).onFocusChanged { if (it.isFocused) onFocus() }
            .tvFocus(shape, grow = true).clip(shape).background(Neo.Card).border(1.dp, Color(0x2EFFFFFF), shape).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (p.image.isNotEmpty()) AsyncImage(model = p.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else NeoIcon(Ic.Film, 26.dp, Neo.Line)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xC807080F))))
        if (p.dimmed) Box(Modifier.matchParentSize().background(Color(0x9907080F)))
        if (p.count > 1) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { QualityBadge(p.count) }
        RatingRing(p.rating, Modifier.align(Alignment.TopStart).padding(6.dp))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 16.dp, bottom = 10.dp)) {
            Text(p.title, color = Color.White, fontSize = 13.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            if (p.dimmed) Text("Pas au catalogue", color = Neo.Soft, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
fun PosterRail(title: String, list: List<Poster>, onTitle: (() -> Unit)? = null, onFocus: (Int) -> Unit = {}, onClick: (Int) -> Unit) {
    if (list.isEmpty()) return
    RailTitle(title, onTitle)
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(list) { i, p -> PosterView(p, Modifier.width(116.dp), { onFocus(i) }) { onClick(i) } }
    }
}

fun posterOf(g: List<Ch>) = Poster(g[0].name, g[0].logo, g[0].rating, g.size)

@Composable
fun Rail(title: String, groups: List<List<Ch>>, onTitle: (() -> Unit)?, onItem: (List<Ch>) -> Unit) =
    PosterRail(title, groups.map { posterOf(it) }, onTitle) { onItem(groups[it]) }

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
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(cutShape(10.dp)).background(Color.Black).clickable { onFullscreen() }
        ) {
            AndroidView(
                factory = { PlayerView(it).apply { this.player = player; useController = false } },
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).clip(cutShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { NeoIcon(Ic.Expand, 11.dp, Color.White); Spacer(Modifier.width(5.dp)); Text("Plein écran", color = Color.White, fontSize = 11.sp) }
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
        items(groups.take(3000)) { g -> PosterView(posterOf(g), Modifier.padding(6.dp).fillMaxWidth()) { onClick(g) } }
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
