package com.iptv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Élément reprenable de « Continuer à regarder »
class Resume(val ch: Ch, val percent: Int)

// Titre mis en avant en haut de l'Accueil (et dont l'image sert de fond)
class Hero(val title: String, val kicker: String, val poster: String, val tv: Boolean, val art: Art? = null,
           val play: (() -> Unit)? = null, val playLabel: String = "Regarder", val info: (() -> Unit)? = null)

@Composable
fun HeroBlock(h: Hero, art: Art, short: Boolean) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (short) 10.dp else 22.dp, bottom = 6.dp)) {
        Text(h.kicker, color = Neo.Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(h.title, color = Color.White, fontSize = if (h.title.length > 22) 28.sp else 38.sp, lineHeight = if (h.title.length > 22) 32.sp else 42.sp,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 520.dp).padding(top = 2.dp))
        if (art.overview.isNotBlank() && !short)
            Text(art.overview, color = Neo.Soft, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontFamily = FontFamily.SansSerif, modifier = Modifier.widthIn(max = 460.dp).padding(top = 6.dp))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            h.play?.let { NeoButton(h.playLabel, style = 1, icon = Ic.Play, big = true, onClick = it) }
            h.info?.let { NeoButton(if (h.play == null) h.playLabel else "Voir la fiche", style = if (h.play == null) 1 else 2, big = true, onClick = it) }
            if (h.play == null && h.info == null) Text("Pas dans ton catalogue", color = Neo.Soft, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
}

// Accueil : Tendances, Pour vous, Continuer à regarder. Rien d'autre.
@Composable
fun HomeContent(
    hero: Hero?, art: Art, fixedHero: Boolean, short: Boolean, state: LazyListState, message: String?,
    trends: List<Pair<TrendItem, Ch?>>, recoFilms: List<List<Ch>>, recoShows: List<List<Ch>>, resume: List<Resume>,
    onFocusTrend: (TrendItem, Ch?) -> Unit, onTrend: (TrendItem, Ch?) -> Unit,
    onFocusReco: (List<Ch>) -> Unit, onReco: (List<Ch>) -> Unit,
    onFocusResume: (Resume) -> Unit, onResume: (Resume) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        if (fixedHero && hero != null) HeroBlock(hero, art, short)
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state, contentPadding = PaddingValues(bottom = 16.dp)) {
            // Sur téléphone, l'image reste dégagée au-dessus du titre
            if (!fixedHero && hero != null) item { if (!short) Spacer(Modifier.height(150.dp)); HeroBlock(hero, art, short) }
            if (message != null) item { Text(message, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
            if (trends.isNotEmpty()) item {
                PosterRail("Tendances", trends.map { (t, c) -> Poster(t.title, t.poster, c?.rating ?: "", dimmed = c == null) },
                    onFocus = { i -> onFocusTrend(trends[i].first, trends[i].second) }) { i -> onTrend(trends[i].first, trends[i].second) }
            }
            listOf("Pour vous · Films" to recoFilms, "Pour vous · Séries" to recoShows).forEach { (title, reco) -> if (reco.isNotEmpty()) item {
                PosterRail(title, reco.map { Poster(it[0].name, it[0].logo, it[0].rating, count = it.size) },
                    onFocus = { i -> onFocusReco(reco[i]) }) { i -> onReco(reco[i]) }
            } }
            if (resume.isNotEmpty()) item {
                WideRail("Continuer à regarder", resume.map { r ->
                    WideItem(r.ch.name.substringBefore(" · "), r.ch.name.substringAfter(" · ", ""), "", r.ch.logo, crop = true, percent = r.percent, onFocus = { onFocusResume(r) }) { onResume(r) }
                })
            }
            if (trends.isEmpty() && recoFilms.isEmpty() && recoShows.isEmpty() && resume.isEmpty() && message == null) item {
                Text("Regarde un film ou note quelques titres dans Films › Découverte : ton Accueil se remplira tout seul.",
                    color = Neo.Soft, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.widthIn(max = 460.dp).padding(16.dp))
            }
        }
    }
}
