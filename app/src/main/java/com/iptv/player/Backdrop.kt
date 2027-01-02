package com.iptv.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Décor de secours : ville de nuit et soleil rose, dessinés par l'app (aucune image à télécharger)
private const val FAR = "M560 420V250H606V210H644V280H696V180H756V270H800V210H834V320H894V230H944V150H1010V270H1050V220H1104V310H1150V200H1210V420Z"
private const val NEAR = "M480 440V330H540V280H584V350H650V260H698V320H768V280H810V360H890V290H948V350H1012V260H1062V330H1134V290H1280V440Z"
private val LIGHTS = listOf(560 to 300, 672 to 286, 672 to 304, 776 to 306, 916 to 312, 1040 to 288, 1040 to 306, 1160 to 312)

@Composable
fun CityBackdrop(modifier: Modifier = Modifier) {
    val far = remember { PathParser().parsePathString(FAR).toPath() }
    val near = remember { PathParser().parsePathString(NEAR).toPath() }
    Box(modifier.fillMaxSize().drawWithCache {
        val wide = size.width > size.height
        // Repère de 1280 × 720 ; en portrait, on cadre sur le soleil
        val s = if (wide) maxOf(size.width / 1280f, size.height / 720f) else size.height * 0.40f / 440f
        val ox = if (wide) 0f else 1060f - size.width / s
        val sky = Brush.verticalGradient(0f to Color(0xFF0A0B1E), 0.62f to Color(0xFF2A1040), 1f to Color(0xFF07080F), startY = 0f, endY = 720f)
        onDrawBehind {
            drawRect(Color(0xFF07080F))
            withTransform({ scale(s, s, Offset.Zero); translate(-ox, 0f) }) {
                drawRect(sky, size = Size(2400f, 720f))
                drawCircle(Color(0xFFFF3D8B), 150f, Offset(960f, 235f))
                listOf(238f to 7f, 264f to 10f, 294f to 13f, 328f to 17f).forEach { (y, h) -> drawRect(Color(0xFF2A1040), Offset(790f, y), Size(340f, h)) }
                drawPath(far, Color(0xFF170D2E)); drawPath(near, Color(0xFF0B0A1A))
                LIGHTS.forEachIndexed { i, (x, y) -> drawRect(if (i % 3 == 1) Color(0xFFF5F547) else Color(0xFF22E5FF), Offset(x.toFloat(), y.toFloat()), Size(5f, 5f)) }
                drawRect(Color(0xFF07080F), Offset(0f, 420f), Size(2400f, 2400f))
                val grid = Color(0x2622E5FF)
                listOf(440f, 462f, 494f, 540f, 606f).forEach { y -> drawLine(grid, Offset(0f, y), Offset(1280f, y)) }
                for (i in -4..4) drawLine(grid, Offset(640f + i * 80f, 420f), Offset(640f + i * 260f, 720f))
            }
        }
    })
}

// Image du film derrière l'écran ; `dim` assombrit quand il y a beaucoup de texte par-dessus
@Composable
fun FilmBackdrop(art: String, poster: String, dim: Float = 0f) {
    Box(Modifier.fillMaxSize().background(Neo.Bg)) {
        CityBackdrop()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            val h = maxHeight
            Crossfade(art.ifEmpty { poster }, animationSpec = tween(450), label = "fond") { img ->
                if (img.isNotEmpty()) Box(Modifier.fillMaxSize().background(Color(0xD907080F))) {   // la ville s'efface derrière l'image
                    val isArt = img == art
                    val req = ImageRequest.Builder(LocalContext.current).data(img).bitmapConfig(android.graphics.Bitmap.Config.ARGB_8888).build()
                    // Paysage : plein écran. Affiche verticale sur écran large : à droite, sans l'étirer.
                    val m = when {
                        !wide -> Modifier.fillMaxWidth().height(h * 0.58f)
                        isArt -> Modifier.fillMaxSize()
                        else -> Modifier.align(Alignment.TopEnd).fillMaxHeight().fillMaxWidth(0.46f)
                    }
                    // Bord gauche de l'affiche fondu dans le décor, sans couture
                    val fade = if (wide && !isArt) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
                        drawContent(); drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.6f to Color.Black), blendMode = BlendMode.DstIn)
                    } else Modifier
                    Box(m.then(fade)) {
                        AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                        if (!wide) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Transparent, 0.6f to Color(0xB807080F), 1f to Neo.Bg)))
                    }
                }
            }
            if (wide) {
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xF007080F), 0.36f to Color(0xB807080F), 0.7f to Color.Transparent)))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.72f to Color(0xE607080F), 1f to Neo.Bg)))
            }
            if (dim > 0f) Box(Modifier.fillMaxSize().background(Neo.Bg.copy(alpha = dim)))
        }
    }
}

// Écran complet avec décor (fiches, playlists, découverte…)
@Composable
fun NeoScreen(art: String = "", poster: String = "", dim: Float = 0f, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        FilmBackdrop(art, poster, dim)
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), content = content)
    }
}

// Grande image et résumé d'un titre (TMDB, si une clé est réglée) ; vide en attendant
@Composable
fun rememberArt(title: String, tv: Boolean, known: Art? = null): Art {
    val ctx = LocalContextSafe()
    var a by remember(title, tv) { mutableStateOf(known ?: Trending.cachedArt(title, tv) ?: Art()) }
    LaunchedEffect(title, tv) {
        if (title.isEmpty() || a.image.isNotEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(300)   // la télécommande peut traverser vite une rangée
        a = withContext(Dispatchers.IO) { Trending.art(ctx, loadTmdbKey(ctx), title, tv) }
    }
    return a
}
