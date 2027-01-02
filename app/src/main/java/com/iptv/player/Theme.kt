package com.iptv.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* ---------------- Habillage « Néon City » ---------------- */
object Neo {
    val Bg = Color(0xFF07080F)
    val Panel = Color(0xFF0E1320)
    val Card = Color(0xFF141B2B)
    val Line = Color(0xFF5A6B82)
    val Cyan = Color(0xFF22E5FF)
    val Pink = Color(0xFFFF3D8B)
    val Yellow = Color(0xFFF5F547)
    val Ink = Color(0xFF05080F)       // texte posé sur une couleur vive
    val Text = Color(0xFFEEF4FA)
    val Soft = Color(0xFFCFDAE6)
    val Dim = Color(0xFF9AAABD)
}
val Chakra = FontFamily(
    Font(R.font.chakra_petch_medium, FontWeight.Normal), Font(R.font.chakra_petch_medium, FontWeight.Medium),
    Font(R.font.chakra_petch_semibold, FontWeight.SemiBold), Font(R.font.chakra_petch_bold, FontWeight.Bold)
)
// Coin inférieur droit coupé : la signature de toute l'app
fun cutShape(size: Dp): CutCornerShape = CutCornerShape(bottomEnd = (size * 0.85f).coerceAtMost(14.dp))

@Composable
fun NeoTheme(content: @Composable () -> Unit) {
    fun Typography.chakra(): Typography {
        fun TextStyle.c() = copy(fontFamily = Chakra)
        return Typography(displayLarge.c(), displayMedium.c(), displaySmall.c(), headlineLarge.c(), headlineMedium.c(), headlineSmall.c(),
            titleLarge.c(), titleMedium.c(), titleSmall.c(), bodyLarge.c(), bodyMedium.c(), bodySmall.c(), labelLarge.c(), labelMedium.c(), labelSmall.c())
    }
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Neo.Cyan, onPrimary = Neo.Ink, secondary = Neo.Pink, tertiary = Neo.Yellow,
            background = Neo.Bg, onBackground = Neo.Text, surface = Neo.Panel, onSurface = Neo.Text, onSurfaceVariant = Neo.Dim,
            outline = Neo.Line, secondaryContainer = Neo.Cyan, onSecondaryContainer = Neo.Ink
        ),
        typography = Typography().chakra(),
        shapes = Shapes(extraSmall = cutShape(10.dp), small = cutShape(12.dp), medium = cutShape(14.dp), large = cutShape(16.dp), extraLarge = cutShape(16.dp)),
        content = content
    )
}

/* ---------------- Icônes (tracés 24 × 24) ---------------- */
enum class Ic(val d: String, val fill: Boolean = false) {
    Home("M3 11L12 4L21 11V20H15V14H9V20H3Z"),
    Live("M3 7H21V19H3ZM8 3L12 7L16 3"),
    Film("M3 5H21V19H3ZM7 5V19M17 5V19M3 12H7M17 12H21"),
    Series("M3 9H21V20H3ZM5 6H19M7 3H17"),
    Foot("M12 3A9 9 0 1 1 12 21A9 9 0 1 1 12 3ZM12 8L16 11L14.5 15.5H9.5L8 11ZM12 3V8M16 11L20.5 9.5M14.5 15.5L17 19.5M9.5 15.5L7 19.5M8 11L3.5 9.5"),
    Settings("M4 7H14M18 7H20M4 17H6M10 17H20M16 5A2 2 0 1 1 16 9A2 2 0 1 1 16 5ZM8 15A2 2 0 1 1 8 19A2 2 0 1 1 8 15Z"),
    Search("M10.5 4A6.5 6.5 0 1 1 10.5 17A6.5 6.5 0 1 1 10.5 4ZM15.5 15.5L21 21"),
    Sort("M4 6H20M7 12H17M10 18H14"),
    Refresh("M20 11A8 8 0 1 0 18 17M20 5V11H14"),
    Heart("M12 20C12 20 4 15 4 9A4 4 0 0 1 12 7.5A4 4 0 0 1 20 9C20 15 12 20 12 20Z"),
    HeartOn("M12 20C12 20 4 15 4 9A4 4 0 0 1 12 7.5A4 4 0 0 1 20 9C20 15 12 20 12 20Z", true),
    Star("M12 3.5L14.6 9L20.5 9.7L16.1 13.8L17.3 19.7L12 16.7L6.7 19.7L7.9 13.8L3.5 9.7L9.4 9Z"),
    StarOn("M12 3.5L14.6 9L20.5 9.7L16.1 13.8L17.3 19.7L12 16.7L6.7 19.7L7.9 13.8L3.5 9.7L9.4 9Z", true),
    Spark("M12 3L14 10L21 12L14 14L12 21L10 14L3 12L10 10Z"),
    Play("M6 3L20 12L6 21Z", true),
    Pause("M6 4H10V20H6ZM14 4H18V20H14Z", true),
    Rewind("M12 5L3 12L12 19ZM21 5L12 12L21 19Z", true),
    Forward("M3 5L12 12L3 19ZM12 5L21 12L12 19Z", true),
    Prev("M5 4H8V20H5ZM20 4L9 12L20 20Z", true),
    Next("M16 4H19V20H16ZM4 4L15 12L4 20Z", true),
    Back("M20 12H5M11 5L4 12L11 19"),
    List("M8 6H21M8 12H21M8 18H21M3 6H4M3 12H4M3 18H4"),
    Ratio("M3 5H21V19H3ZM7 12V9H10M17 12V15H14"),
    Info("M12 3A9 9 0 1 1 12 21A9 9 0 1 1 12 3ZM12 11V16M12 7V8"),
    TextSize("M3 19L8 6L13 19M5 15H11M15 19L18 11L21 19M16 16H20"),
    Subs("M3 5H21V17H13L8 21V17H3ZM7 11H11M14 11H17"),
    Audio("M4 9V15H8L13 19V5L8 9ZM16 9A4 4 0 0 1 16 15M18.5 6A8 8 0 0 1 18.5 18"),
    Quality("M4 20V14M9 20V10M14 20V7M19 20V4"),
    Restart("M5 11A7 7 0 1 1 7 17M5 5V11H11"),
    Plus("M12 5V19M5 12H19"), Check("M4 12L10 18L20 6"), Close("M5 5L19 19M19 5L5 19"),
    Up("M5 15L12 8L19 15"), Down("M5 9L12 16L19 9"), Right("M9 5L16 12L9 19"),
    Like("M7 11L11 3C13 3 14 4 14 6V9H20L18 20H7ZM3 11H7V20H3Z"),
    Dislike("M7 13L11 21C13 21 14 20 14 18V15H20L18 4H7ZM3 4H7V13H3Z"),
    Expand("M4 9V4H9M15 4H20V9M20 15V20H15M9 20H4V15")
}

@Composable
fun NeoIcon(ic: Ic, size: Dp = 22.dp, color: Color = Neo.Text, modifier: Modifier = Modifier) {
    val path = remember(ic) { PathParser().parsePathString(ic.d).toPath() }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, this.size.height / 24f, androidx.compose.ui.geometry.Offset.Zero) {
            if (ic.fill) drawPath(path, color)
            else drawPath(path, color, style = Stroke(2f, cap = StrokeCap.Square, join = StrokeJoin.Miter))
        }
    }
}

/* ---------------- Boutons ---------------- */
// Style : 0 = contour discret, 1 = plein cyan (action principale), 2 = contour rose (action secondaire)
@Composable
fun NeoButton(label: String, style: Int = 0, icon: Ic? = null, big: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = cutShape(if (big) 16.dp else 12.dp)
    val fg = if (style == 1) Neo.Ink else Color.White
    Row(
        modifier.tvFocus(shape, grow = true).clip(shape)
            .background(if (style == 1) Neo.Cyan else Color(0xD90E1320))
            .then(if (style == 1) Modifier else Modifier.border(if (style == 2) 2.dp else 1.dp, if (style == 2) Neo.Pink else Neo.Line, shape))
            .clickable { onClick() }
            .heightIn(min = if (big) 48.dp else 40.dp).padding(horizontal = if (big) 20.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) { NeoIcon(icon, if (big) 16.dp else 14.dp, fg); Spacer(Modifier.width(9.dp)) }
        Text(label, color = fg, fontSize = if (big) 16.sp else 13.sp, fontWeight = if (style == 1) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
    }
}

// Bouton icône carré. Le libellé est lu par l'accessibilité.
@Composable
fun NeoIconBtn(ic: Ic, label: String, tint: Color = Color.White, fill: Color = Color(0xD90E1320), size: Dp = 42.dp, onClick: () -> Unit) {
    val shape = cutShape(11.dp)
    Box(
        Modifier.size(size).tvFocus(shape, grow = true).clip(shape).background(fill).clickable { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { NeoIcon(ic, size * 0.48f, tint) }
}

// Onglet / catégorie
@Composable
fun NeoChip(label: String, selected: Boolean, color: Color = Neo.Cyan, tall: Boolean = false, tags: List<String> = emptyList(), onClick: () -> Unit) {
    val shape = cutShape(12.dp)
    Row(
        Modifier.padding(end = 8.dp).tvFocus(shape, color = if (selected) Color.White else Neo.Cyan).clip(shape).background(if (selected) color else Color(0xD90E1320))
            .then(if (selected) Modifier else Modifier.border(1.dp, if (color == Neo.Cyan) Color(0x995A6B82) else color.copy(alpha = 0.7f), shape))
            .clickable { onClick() }.heightIn(min = if (tall) 48.dp else 0.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = if (selected) Neo.Ink else Neo.Text, fontSize = if (tall) 15.sp else 13.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
        tags.forEach { TagPill(it, if (selected) Neo.Ink else Neo.Soft) }
    }
}

/* ---------------- Menus ---------------- */
private val TABS = listOf(
    Triple("home", "Accueil", Ic.Home), Triple("live", "Live", Ic.Live), Triple("vod", "Films", Ic.Film),
    Triple("series", "Séries", Ic.Series), Triple("foot", "Foot", Ic.Foot)
)

@Composable
private fun NavTab(label: String, ic: Ic, active: Boolean, modifier: Modifier, showLabel: Boolean = true, onClick: () -> Unit) {
    val shape = cutShape(16.dp)
    val fg = if (active) Neo.Ink else Color(0xFFB4C3D4)
    Column(
        modifier.tvFocus(shape).clip(shape).background(if (active) Neo.Cyan else Color.Transparent).clickable { onClick() }
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        NeoIcon(ic, 21.dp, fg)
        if (showLabel) { Spacer(Modifier.height(3.dp)); Text(label, color = fg, fontSize = 11.sp, maxLines = 1, fontWeight = FontWeight.SemiBold) }
    }
}

// TV et tablette : colonne à gauche
@Composable
fun NeoRail(section: String, compact: Boolean, onPick: (String) -> Unit, onSettings: () -> Unit) {
    val h = if (compact) 46.dp else 58.dp
    Column(
        Modifier.fillMaxHeight().background(Color(0xD907080F)).statusBarsPadding().navigationBarsPadding()
            .width(if (compact) 62.dp else 78.dp).padding(vertical = if (compact) 6.dp else 14.dp, horizontal = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TABS.forEach { (id, label, ic) ->
            NavTab(label, ic, section == id, Modifier.fillMaxWidth().height(h), !compact) { onPick(id) }
            Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
        }
        Spacer(Modifier.weight(1f))
        NavTab("Réglages", Ic.Settings, false, Modifier.fillMaxWidth().height(h), !compact) { onSettings() }
    }
}

// Téléphone : barre en bas
@Composable
fun NeoBottomBar(section: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF0A0E18))) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(Neo.Cyan))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TABS.forEach { (id, label, ic) -> NavTab(label, ic, section == id, Modifier.weight(1f).height(56.dp)) { onPick(id) } }
        }
    }
}
