package com.iptv.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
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
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.File
import java.security.MessageDigest

/* ---------------- Activity ---------------- */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Chargeur d'images commun : cache mémoire + disque + fondu (défilement des affiches plus fluide)
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(this)
                .crossfade(true)
                .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.25).build() }
                .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("img_cache")).maxSizeBytes(250L * 1024 * 1024).build() }
                .respectCacheHeaders(false)
                .build()
        )
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF22E5FF),
                    onPrimary = Color(0xFF05080F),
                    secondary = Color(0xFFFF3D8B),
                    tertiary = Color(0xFFF5F547),
                    background = Color(0xFF07080F),
                    surface = Color(0xFF0E1320)
                )
            ) { App() }
        }
    }
}

/* ---------------- UI ---------------- */
@Composable
fun App() {
    val ctx = LocalContextSafe()
    var sources by remember { mutableStateOf(loadSources(ctx)) }
    var reloadKey by remember { mutableStateOf(0) }
    var screen by remember { mutableStateOf(if (sources.isEmpty()) "setup" else "main") }
    when (screen) {
        "setup" -> SetupScreen(
            canCancel = sources.isNotEmpty(),
            onAdded = { cfg -> val ns = sources + cfg; saveSources(ctx, ns); sources = ns; screen = "main" },
            onCancel = { screen = "main" }
        )
        "sources" -> SourcesScreen(
            sources = sources,
            onAdd = { screen = "setup" },
            onDelete = { idx ->
                clearSourceCache(ctx, sources[idx]); EpgStore.reset()
                val ns = sources.toMutableList().also { it.removeAt(idx) }
                saveSources(ctx, ns); sources = ns
                if (ns.isEmpty()) screen = "setup"
            },
            onRename = { idx, newName ->
                val ns = sources.toMutableList()
                ns[idx] = ns[idx].copy(name = newName)
                saveSources(ctx, ns); sources = ns
            },
            onToggle = { idx ->
                val ns = sources.toMutableList()
                ns[idx] = ns[idx].copy(enabled = !ns[idx].enabled)
                saveSources(ctx, ns); sources = ns; reloadKey++
            },
            onReload = { idx ->
                clearSourceCache(ctx, sources[idx]); EpgStore.reset(); reloadKey++
            },
            onEdit = { idx, newCfg ->
                val old = sources[idx]
                val ns = sources.toMutableList(); ns[idx] = newCfg
                saveSources(ctx, ns); sources = ns
                migrateSource(ctx, old, newCfg)
                clearSourceCache(ctx, old); clearSourceCache(ctx, newCfg); EpgStore.reset(); reloadKey++
            },
            onBack = { screen = "main" }
        )
        else -> MainScreen(sources, reloadKey) { screen = "sources" }
    }
}

@Composable
fun LocalContextSafe(): Context = androidx.compose.ui.platform.LocalContext.current

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

@Composable
fun SetupScreen(canCancel: Boolean, onAdded: (Cfg) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContextSafe()
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("http://") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var ext by remember { mutableStateOf("m3u8") }
    var kind by remember { mutableStateOf("xtream") }
    var mac by remember { mutableStateOf("00:1A:79:") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    BackHandler(enabled = canCancel && !loading) { onCancel() }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Text(if (canCancel) "Ajouter une playlist" else "Mon lecteur IPTV", color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(16.dp))
        Row {
            FilterChip(kind == "xtream", { kind = "xtream" }, { Text("Xtream Codes") })
            Spacer(Modifier.width(8.dp))
            FilterChip(kind == "stalker", { kind = "stalker" }, { Text("Stalker (MAC)") })
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(name, { name = it }, label = { Text("Nom de la playlist (optionnel)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(host, { host = it },
            label = { Text(if (kind == "stalker") "URL du portail (ex: http://serveur:port/c/)" else "Hôte (ex: http://mon-serveur.com:8080)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        if (kind == "stalker") {
            OutlinedTextField(mac, { mac = it }, label = { Text("Adresse MAC (ex: 00:1A:79:xx:xx:xx)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
        } else {
            OutlinedTextField(user, { user = it }, label = { Text("Nom d'utilisateur") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions.Default, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Row {
                FilterChip(ext == "m3u8", { ext = "m3u8" }, { Text("HLS (.m3u8)") })
                Spacer(Modifier.width(8.dp))
                FilterChip(ext == "ts", { ext = "ts" }, { Text("MPEG-TS (.ts)") })
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                loading = true; error = ""
                if (kind == "stalker") {
                    if (host.isBlank() || mac.isBlank()) { error = "Indique le portail et la MAC."; loading = false; return@Button }
                    val c = Cfg(host.trim().trimEnd('/'), "", "", "ts", name.trim(), kind = "stalker", mac = mac.trim().uppercase())
                    scope.launch {
                        try {
                            val (_, chs) = withContext(Dispatchers.IO) { Stalker.loadLive(ctx, c) }
                            if (chs.isEmpty()) { error = "Connecté, mais aucune chaîne reçue."; loading = false; return@launch }
                            // Préchargement complet du catalogue (mise en cache)
                            withContext(Dispatchers.IO) { Stalker.prefetchAll(ctx, c) { msg -> scope.launch(Dispatchers.Main) { progress = msg } } }
                            onAdded(c)
                        } catch (e: Exception) { error = "Échec : ${e.message ?: e}" } finally { loading = false; progress = "" }
                    }
                } else {
                    if (host.isBlank() || user.isBlank() || pass.isBlank()) { error = "Remplis tous les champs."; loading = false; return@Button }
                    val c = Cfg(host.trim().trimEnd('/'), user.trim(), pass.trim(), ext, name.trim())
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { Api.prefetchAll(ctx, c) { msg -> scope.launch(Dispatchers.Main) { progress = msg } } }
                            onAdded(c)
                        } catch (e: Exception) { error = "Échec : ${e.message ?: e}" } finally { loading = false; progress = "" }
                    }
                }
            },
            enabled = !loading, modifier = Modifier.fillMaxWidth()
        ) { Text(if (loading) (if (progress.isNotBlank()) "Téléchargement… $progress" else "Connexion…") else "Valider la playlist") }
        if (loading) { Spacer(Modifier.height(8.dp)); Text("Le catalogue est téléchargé et mis en cache (ça peut prendre quelques minutes).", color = Color(0xFF8B98A9), fontSize = 12.sp) }
        if (canCancel) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Annuler") }
        }
        if (error.isNotEmpty()) { Spacer(Modifier.height(12.dp)); Text(error, color = Color(0xFFF85149)) }
    }
}

@Composable
fun SourcesScreen(sources: List<Cfg>, onAdd: () -> Unit, onDelete: (Int) -> Unit, onRename: (Int, String) -> Unit, onToggle: (Int) -> Unit, onReload: (Int) -> Unit, onEdit: (Int, Cfg) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    var renameIdx by remember { mutableStateOf(-1) }
    var renameText by remember { mutableStateOf("") }
    var editIdx by remember { mutableStateOf(-1) }
    var tmdbKey by remember { mutableStateOf(loadTmdbKey(ctx)) }
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().background(Color(0xFF07080F)).statusBarsPadding().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("← Retour", color = Color(0xFF22E5FF)) }
        Text("Mes playlists", color = Color.White, fontSize = 22.sp)
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(sources.size) { idx ->
                val s = sources[idx]
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(if (s.enabled) srcColor(idx) else Color(0xFF3A4252)))
                        Spacer(Modifier.width(8.dp))
                        Text(s.name.ifEmpty { "Source ${idx + 1}" }, color = if (s.enabled) Color.White else Color(0xFF6B7688), fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x1AFFFFFF)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                            Text(if (s.kind == "stalker") "Stalker" else "Xtream", color = Color(0xFF9DB7FF), fontSize = 10.sp)
                        }
                        if (!s.enabled) {
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x33FF8A80)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                                Text("Désactivée", color = Color(0xFFFF8A80), fontSize = 10.sp)
                            }
                        }
                    }
                    Text(s.host, color = Color(0xFF8B98A9), fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(start = 20.dp))
                    Row(Modifier.padding(start = 16.dp, top = 2.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = { editIdx = idx }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Éditer", color = Color(0xFF22E5FF), fontSize = 13.sp) }
                        TextButton(onClick = { renameIdx = idx; renameText = s.name }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Renommer", color = Color(0xFF22E5FF), fontSize = 13.sp) }
                        TextButton(onClick = { onToggle(idx) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if (s.enabled) "Désactiver" else "Réactiver", color = Color(0xFFF5F547), fontSize = 13.sp) }
                        TextButton(onClick = { onReload(idx) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Recharger", color = Color(0xFF21D07A), fontSize = 13.sp) }
                        TextButton(onClick = { onDelete(idx) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Supprimer", color = Color(0xFFF85149), fontSize = 13.sp) }
                    }
                }
                Divider(color = Color(0x11FFFFFF))
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("➕ Ajouter une playlist") }
        Spacer(Modifier.height(16.dp))
        Divider(color = Color(0x14FFFFFF))
        Spacer(Modifier.height(10.dp))
        Text("🔥 Tendances", color = Color.White, fontSize = 15.sp)
        OutlinedTextField(
            tmdbKey, { tmdbKey = it; saveTmdbKey(ctx, it.trim()) }, singleLine = true,
            label = { Text("Clé API TMDB (gratuite)") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
        Text("Crée une clé gratuite sur themoviedb.org (Réglages → API), colle-la ici pour activer la rangée Tendances dans Accueil, Films et Séries.",
            color = Color(0xFF66738A), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
    if (renameIdx >= 0) {
        AlertDialog(
            onDismissRequest = { renameIdx = -1 },
            containerColor = Color(0xFF0E1320),
            title = { Text("Renommer la playlist", color = Color.White) },
            text = {
                OutlinedTextField(renameText, { renameText = it }, singleLine = true,
                    label = { Text("Alias") }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { PillButton("Enregistrer", filled = true) { onRename(renameIdx, renameText.trim()); renameIdx = -1 } },
            dismissButton = { PillButton("Annuler") { renameIdx = -1 } }
        )
    }
    if (editIdx >= 0 && editIdx < sources.size) {
        val s = sources[editIdx]
        var eHost by remember(editIdx) { mutableStateOf(s.host) }
        var eUser by remember(editIdx) { mutableStateOf(s.user) }
        var ePass by remember(editIdx) { mutableStateOf(s.pass) }
        var eMac by remember(editIdx) { mutableStateOf(s.mac) }
        var eName by remember(editIdx) { mutableStateOf(s.name) }
        AlertDialog(
            onDismissRequest = { editIdx = -1 },
            containerColor = Color(0xFF0E1320),
            title = { Text("Éditer la playlist", color = Color.White) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(eName, { eName = it }, singleLine = true, label = { Text("Nom") }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(eHost, { eHost = it }, singleLine = true, label = { Text(if (s.kind == "stalker") "URL du portail" else "Hôte") }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    if (s.kind == "stalker") {
                        OutlinedTextField(eMac, { eMac = it }, singleLine = true, label = { Text("Adresse MAC") }, modifier = Modifier.fillMaxWidth())
                    } else {
                        OutlinedTextField(eUser, { eUser = it }, singleLine = true, label = { Text("Nom d'utilisateur") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(ePass, { ePass = it }, singleLine = true, label = { Text("Mot de passe") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    }
                    Text("Enregistrer recharge cette playlist.", color = Color(0xFF66738A), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                PillButton("Enregistrer", filled = true) {
                    onEdit(editIdx, s.copy(host = eHost.trim().trimEnd('/'), user = eUser.trim(), pass = ePass.trim(), mac = eMac.trim().uppercase(), name = eName.trim()))
                    editIdx = -1
                }
            },
            dismissButton = { PillButton("Annuler") { editIdx = -1 } }
        )
    }
}

@Composable
fun MainScreen(sources: List<Cfg>, reloadKey: Int, onManageSources: () -> Unit) {
    val ctx = LocalContextSafe()
    val scope = rememberCoroutineScope()
    val memCache = remember(reloadKey) { mutableStateMapOf<String, List<Ch>>() }   // vidé quand une playlist change
    var section by remember { mutableStateOf("home") }
    // Chaque section a ses propres données : rien ne peut se mélanger d'un onglet à l'autre
    val curSec = when (section) { "home" -> "vod"; "foot" -> "live"; else -> section }
    val busySecs = remember(reloadKey) { mutableStateMapOf<String, Boolean>() }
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

    suspend fun fetchSection(sec: String, force: Boolean): List<String> = coroutineScope {
        val res = arrayOfNulls<List<Ch>>(sources.size)
        val errors = ArrayList<String>()
        val hiddenAtStart = loadHidden(ctx, sec)
        var lastPublish = 0L
        // Affichage progressif, au plus une fois par seconde pour ne pas saccader
        fun publish(final: Boolean) {
            val now = System.currentTimeMillis()
            if (!final && memCache[sec] != null && now - lastPublish < 1000) return
            val merged = ArrayList<Ch>(); res.forEach { l -> if (l != null) merged.addAll(l) }
            val shown = memCache[sec]
            if (final) {
                if (merged.isEmpty() && errors.isNotEmpty() && !shown.isNullOrEmpty()) return   // panne : on garde l'affichage
            } else if (merged.isEmpty() || merged.size < (shown?.size ?: 0)) return
            lastPublish = now
            memCache[sec] = if (sec == "live") merged else { val h = loadHidden(ctx, sec); merged.filter { it.group !in h } }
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
                            tag(if (src.kind == "stalker") Stalker.loadLive(ctx, src, force).second else Api.loadLive(ctx, src, force).second)
                        }
                        publish(false)
                    } else {
                        val acc = ArrayList<Ch>()
                        val loaders: List<() -> List<Ch>>
                        if (src.kind == "stalker") {
                            val cats = withContext(Dispatchers.IO) { Stalker.categories(ctx, src, sec, force) }
                            stCats[sec] = (stCats[sec] ?: emptyMap()) + (idx to cats)
                            loaders = cats.filter { it.second !in hiddenAtStart }.map { (id, t) ->
                                { if (sec == "vod") Stalker.loadVodCategory(ctx, src, id, t, force) else Stalker.loadSeriesCategory(ctx, src, id, t, force) }
                            }
                        } else {
                            val cats = withContext(Dispatchers.IO) { Api.categoryList(ctx, src, sec, force) }
                            xtCats[sec] = (xtCats[sec] ?: emptyMap()) + (idx to cats)
                            loaders = cats.filter { it.name !in hiddenAtStart }.map { c -> { Api.streamsFor(ctx, src, sec, c, force) } }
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
                        (if (xt != null) Api.streamsFor(ctx, src, sec, xt, false)
                         else if (sec == "vod") Stalker.loadVodCategory(ctx, src, st!!.first, title)
                         else Stalker.loadSeriesCategory(ctx, src, st!!.first, title))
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
        secJobs[sec]?.cancel()
        busySecs[sec] = true
        secErrors.remove(sec)
        val hiddenBefore = loadHidden(ctx, sec)
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            val errs = fetchSection(sec, force)
            if (secJobs[sec] !== job) return@launch
            if (memCache[sec].isNullOrEmpty() && errs.isNotEmpty()) secErrors[sec] = errs.joinToString(" · ")
            doneSecs[sec] = true; busySecs[sec] = false
            if (sec != "live") (hiddenBefore - loadHidden(ctx, sec)).forEach { loadOneCat(sec, it) }
        }
        secJobs[sec] = job
        job.start()
    }
    // Après un réglage groupé (tout afficher, francophones…) : relit le disque avec les nouveaux choix
    fun reloadVisible(sec: String) {
        secJobs[sec]?.cancel(); busySecs[sec] = false; doneSecs[sec] = false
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
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 4.dp)) {
                        Text("// MON LECTEUR", color = Color(0xFF22E5FF), fontSize = 11.sp, letterSpacing = 3.sp)
                        Text("Accueil", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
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
fun PlayerScreen(ch: Ch, resumable: Boolean, cfg: Cfg, playlist: List<Ch>? = null, qualities: List<Ch>? = null, liveCats: List<Pair<String, List<Ch>>>? = null, favUrls: Set<String> = emptySet(), plot: String = "", urlFor: (Ch) -> String? = { it.url }, onFav: (Ch) -> Unit = {}, onNext: (Ch) -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    val activity = remember { ctx.findActivity() }
    var uiVisible by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf("") } // "", "quality", "subs", "audio"
    var tracksVer by remember { mutableIntStateOf(0) }
    var showChanList by remember { mutableStateOf(false) }
    var chanSel by remember { mutableIntStateOf(0) }
    var curList by remember { mutableStateOf(playlist) }
    var curCatName by remember { mutableStateOf(ch.group) }
    var showCatPick by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    val focusReq = remember { FocusRequester() }
    val prefs = remember { ctx.iptvPrefs() }
    fun posKeyFor(c: Ch): String? = if (resumable) "pos_" + favKey(c) else null
    var curCh by remember { mutableStateOf(ch) }
    var epg by remember { mutableStateOf<Pair<String?, String?>?>(null) }
    var epgDesc by remember { mutableStateOf<String?>(null) }
    var nameFlash by remember { mutableStateOf(true) }
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    val scope = rememberCoroutineScope()
    val player = remember { buildPlayer(ctx).apply { playWhenReady = true } }
    var playError by remember { mutableStateOf<String?>(null) }
    var lastErr by remember { mutableStateOf("Lecture impossible.") }
    var failTick by remember { mutableIntStateOf(0) }
    var recovery by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(false) }
    var subScale by remember { mutableStateOf(loadSubScale(ctx)) }

    fun loadMedia(target: Ch) {
        scope.launch {
            val u = try { withContext(Dispatchers.IO) { urlFor(target) } } catch (e: Exception) {
                playError = (e as? ApiException)?.message ?: "Lien de lecture impossible."; null
            }
            if (u.isNullOrBlank()) {
                if (playError == null) playError = "Pas d'adresse de lecture pour cette chaîne."
            } else {
                playError = null
                player.setMediaItem(MediaItem.fromUri(u)); player.prepare()
                val s = posKeyFor(target)?.let { k -> prefs.getLong(k, prefs.getLong("pos_" + target.url.hashCode(), 0L)) } ?: 0L   // + ancien format
                if (s > 5000) player.seekTo(s)
                player.play()
            }
        }
    }
    LaunchedEffect(Unit) { loadMedia(ch) }

    fun savePosOf(c: Ch) {
        val k = posKeyFor(c) ?: return
        val d = player.duration
        if (player.currentPosition < 5000) return   // lecture pas encore partie : on n'écrase pas la reprise
        if (d > 0 && player.currentPosition > d - 20000) prefs.edit().remove(k).remove("pos_" + c.url.hashCode()).apply()
        else prefs.edit().putLong(k, player.currentPosition).apply()
    }
    fun playCh(target: Ch) {
        savePosOf(curCh)
        curCh = target
        onNext(target)
        nameFlash = true
        recovery = 0
        loadMedia(target)
    }
    fun zap(delta: Int) {
        val list = curList ?: return
        val idx = list.indexOfFirst { it.url == curCh.url }
        if (idx < 0) return
        val ni = idx + delta
        if (ni in list.indices) playCh(list[ni])
    }
    fun trackList(type: Int): List<Triple<String, TrackGroup, Int>> {
        val out = ArrayList<Triple<String, TrackGroup, Int>>()
        for (g in player.currentTracks.groups) {
            if (g.type == type) {
                for (i in 0 until g.length) {
                    if (g.isTrackSupported(i)) {
                        val fmt = g.getTrackFormat(i)
                        val lbl = fmt.label ?: fmt.language ?: "Piste ${i + 1}"
                        out.add(Triple(lbl, g.mediaTrackGroup, i))
                    }
                }
            }
        }
        return out
    }
    fun selectTrack(type: Int, group: TrackGroup?, index: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (group == null) b.setTrackTypeDisabled(type, true)
        else { b.setTrackTypeDisabled(type, false); b.setOverrideForType(TrackSelectionOverride(group, index)) }
        player.trackSelectionParameters = b.build()
    }

    // EPG qui suit la chaîne courante (depuis le guide en cache)
    LaunchedEffect(curCh.epgId, resumable) {
        if (!resumable && curCh.epgId.isNotEmpty()) {
            withContext(Dispatchers.IO) { try { EpgStore.ensure(ctx, cfg, curCh.srcIdx, false) } catch (_: Exception) {} }
            epg = EpgStore.nowNext(curCh.srcIdx, curCh.epgId)
            epgDesc = EpgStore.nowDesc(curCh.srcIdx, curCh.epgId)
        } else { epg = null; epgDesc = null }
    }
    // Affiche puis masque le nom de la chaîne à chaque changement
    LaunchedEffect(curCh.url, nameFlash) { if (nameFlash) { kotlinx.coroutines.delay(2800); nameFlash = false } }
    // Position de lecture pour la barre de progression (VOD)
    LaunchedEffect(Unit) {
        while (true) {
            posMs = player.currentPosition
            durMs = player.duration.coerceAtLeast(0L)
            kotlinx.coroutines.delay(500)
        }
    }
    // Masquage auto des contrôles après quelques secondes
    LaunchedEffect(uiVisible, menu, showChanList) {
        if (uiVisible && menu == "" && !showChanList) { kotlinx.coroutines.delay(4500); uiVisible = false }
    }

    // Lecture auto de l'élément suivant en fin de lecture
    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { playError = null; recovery = 0 }
                if (state == Player.STATE_ENDED) zap(1)
            }
            override fun onPlayerError(error: PlaybackException) {
                lastErr = friendlyPlayError(error)
                playError = lastErr
                failTick++
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { tracksVer++ }
            override fun onIsPlayingChanged(p: Boolean) { isPlaying = p }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }

    // Sur erreur : 1 nouvelle tentative, puis bascule vers la qualité suivante si dispo
    LaunchedEffect(failTick) {
        if (failTick == 0) return@LaunchedEffect
        val ticket = failTick
        kotlinx.coroutines.delay(500)
        if (ticket != failTick) return@LaunchedEffect
        if (player.playbackState == Player.STATE_READY) { playError = null; return@LaunchedEffect }
        if (recovery < 1) {
            recovery++
            playError = "Nouvelle tentative…"
            loadMedia(curCh)
            return@LaunchedEffect
        }
        val qs = qualities ?: emptyList()
        val idx = qs.indexOfFirst { it.url == curCh.url }
        val nxt = if (idx >= 0) qs.getOrNull(idx + 1) else null
        if (nxt != null && recovery < qs.size + 1) {
            recovery++
            playError = "Cette qualité a échoué. Passage à la suivante…"
            playCh(nxt)
        } else playError = lastErr
    }

    var resize by remember { mutableIntStateOf(0) } // 0=Ajusté 1=Zoom 2=Étiré
    val resizeModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )
    val resizeLabels = arrayOf("Ajusté", "Zoom", "Étiré")

    var boxW by remember { mutableIntStateOf(1) }
    var boxH by remember { mutableIntStateOf(1) }
    var hud by remember { mutableStateOf("") }
    val maxVol = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol) }
    var bright by remember { mutableFloatStateOf(0.5f) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    fun savePos() { savePosOf(curCh) }

    // Pause en arrière-plan + plein écran paysage + barres masquées ; tout est restauré à la sortie
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val prevOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val window = activity?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, it.decorView) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { savePos(); player.pause() }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            savePos()
            lifecycleOwner.lifecycle.removeObserver(obs)
            player.release()
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (prevOrientation != null) activity?.requestedOrientation = prevOrientation
        }
    }
    BackHandler(enabled = showChanList || menu != "" || uiVisible) {
        when {
            showChanList -> showChanList = false
            menu != "" -> menu = ""
            else -> uiVisible = false
        }
    }
    BackHandler(enabled = !(showChanList || menu != "" || uiVisible)) { onBack() }
    LaunchedEffect(hud) { if (hud.isNotEmpty()) { kotlinx.coroutines.delay(800); hud = "" } }

    LaunchedEffect(Unit) { try { focusReq.requestFocus() } catch (_: Exception) {} }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focusReq).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else when {
                    showChanList && curList != null -> when (e.key) {
                        Key.DirectionUp -> { chanSel = (chanSel - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { chanSel = (chanSel + 1).coerceAtMost(curList!!.size - 1); true }
                        Key.DirectionCenter, Key.Enter -> { curList!!.getOrNull(chanSel)?.let { playCh(it) }; true }
                        Key.DirectionLeft, Key.Back -> { showChanList = false; true }
                        else -> false
                    }
                    menu != "" -> when (e.key) {
                        Key.DirectionUp, Key.Back -> { menu = ""; true }
                        else -> false
                    }
                    else -> when (e.key) {
                        Key.DirectionLeft -> {
                            curList?.let { l ->
                                if (l.size > 1) {
                                    chanSel = l.indexOfFirst { it.url == curCh.url }.coerceAtLeast(0)
                                    showChanList = true
                                }
                            }
                            true
                        }
                        Key.DirectionRight -> { zap(1); true }
                        Key.DirectionCenter, Key.Enter, Key.DirectionDown -> { uiVisible = true; true }
                        else -> false
                    }
                }
            }
            .onSizeChanged { boxW = it.width; boxH = it.height }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (showChanList) { showChanList = false }
                        else { uiVisible = !uiVisible; if (!uiVisible) menu = "" }
                    },
                    onDoubleTap = { offset ->
                        val d = if (offset.x < boxW / 2f) -10000L else 10000L
                        player.seekTo((player.currentPosition + d).coerceAtLeast(0L))
                        hud = if (d < 0) "⏪ -10 s" else "⏩ +10 s"
                    }
                )
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { hud = "" },
                    onVerticalDrag = { change, dragAmount ->
                        val delta = -dragAmount / boxH.toFloat().coerceAtLeast(1f)
                        if (change.position.x < boxW / 2f) {
                            bright = (bright + delta).coerceIn(0.01f, 1f)
                            activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = bright } }
                            hud = "☀️ ${(bright * 100).toInt()} %"
                        } else {
                            vol = (vol + delta).coerceIn(0f, 1f)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (vol * maxVol).toInt(), 0)
                            hud = "🔊 ${(vol * 100).toInt()} %"
                        }
                    }
                )
            }
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                    playerViewRef = this
                }
            },
            update = {
                it.resizeMode = resizeModes[resize]
                it.subtitleView?.setFractionalTextSize(0.0533f * subScale)
            },
            modifier = Modifier.fillMaxSize()
        )
        // Message d'erreur + bouton Réessayer (au centre)
        if (playError != null) {
            Column(
                Modifier.align(Alignment.Center).background(Color(0xCC07090D), RoundedCornerShape(16.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(playError!!, color = Color.White, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                PillButton("Réessayer", filled = true) { recovery = 0; playError = null; loadMedia(curCh) }
            }
        }
        // Contrôle central lecture/pause + saut (overlay perso)
        if (uiVisible && !showChanList && playError == null) {
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                CircleBtn("⏪", 54) { player.seekTo((player.currentPosition - 10000).coerceAtLeast(0L)) }
                Spacer(Modifier.width(28.dp))
                CircleBtn(if (isPlaying) "⏸" else "▶", 74) { if (player.isPlaying) player.pause() else player.play() }
                Spacer(Modifier.width(28.dp))
                CircleBtn("⏩", 54) { player.seekTo(player.currentPosition + 10000) }
            }
        }
        if (uiVisible) {
            val favTop = favKey(curCh) in favUrls
            // Dégradé haut pour la lisibilité
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(160.dp)
                    .background(Brush.verticalGradient(0f to Color(0xCC000000), 1f to Color.Transparent))
            )
            // Infos + affiche + description, en haut à gauche
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth(0.70f).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top
            ) {
                CircleBtn("←", 40) { onBack() }
                Spacer(Modifier.width(8.dp))
                if (curCh.logo.isNotEmpty())
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x33000000))) {
                        AsyncImage(model = curCh.logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(curCh.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    val sub = epg?.first
                    if (!sub.isNullOrBlank()) Text(sub, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    else if (curCh.group.isNotEmpty()) Text(catLabel(curCh.group), color = Color(0xFFB9C2CE), fontSize = 12.sp, maxLines = 1)
                    // Description du programme (EPG en live, synopsis en VOD/série) quand dispo
                    val desc = if (plot.isNotBlank()) plot else epgDesc
                    if (!desc.isNullOrBlank()) Text(desc, color = Color(0xFFCAD4E0), fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, modifier = Modifier.padding(top = 4.dp))
                }
            }
            // Pastilles résolution / FPS / audio + favori, en haut à droite
            Row(Modifier.align(Alignment.TopEnd).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val _tick = posMs
                val vs = player.videoSize; val vf = player.videoFormat; val af = player.audioFormat
                val badges = buildList {
                    (if (vs.width > 0 && vs.height > 0) "${vs.width}x${vs.height}" else resShort(vf?.width ?: 0, vf?.height ?: 0))?.let { add(it) }
                    vf?.frameRate?.takeIf { it > 0f }?.let { add("${it.toInt()} FPS") }
                    af?.channelCount?.takeIf { it > 0 }?.let { add(channelsLabel(it).uppercase()) }
                }
                badges.forEach { b ->
                    Box(
                        Modifier.padding(start = 6.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x4D000000))
                            .border(1.dp, Color(0x59FFFFFF), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 4.dp)
                    ) { Text(b, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
                if (curCh.url != null)
                    Text(
                        if (favTop) "♥" else "♡", color = if (favTop) Color(0xFFE53964) else Color.White, fontSize = 22.sp,
                        modifier = Modifier.padding(start = 8.dp).tvFocus(CircleShape).clickable { onFav(curCh) }.padding(6.dp)
                    )
            }
        }
        if (hud.isNotEmpty()) {
            Box(
                Modifier.align(Alignment.Center)
                    .background(Color(0xAA000000), RoundedCornerShape(10.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) { Text(hud, color = Color.White, fontSize = 18.sp) }
        }
        // EPG (programme en cours / suivant) + nom de la chaîne + playlist (éphémère, quand les contrôles sont masqués)
        if (!uiVisible && (nameFlash || epg?.first != null)) Box(
            Modifier.align(Alignment.BottomStart).padding(16.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column {
                if (nameFlash) {
                    Text(curCh.name, color = Color.White, fontSize = 15.sp, maxLines = 1)
                    if (curCh.sourceName.isNotBlank())
                        Text("Playlist : ${curCh.sourceName}", color = Color(0xFF8B98A9), fontSize = 11.sp, maxLines = 1)
                }
                epg?.let { (now, next) ->
                    if (now != null) {
                        Text("En cours : $now", color = Color(0xFFDDDDDD), fontSize = 13.sp, maxLines = 1)
                        if (next != null) Text("Ensuite : $next", color = Color(0xFFBBBBBB), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
        // Liste des chaînes façon box TV (flèche gauche) : défile pendant que la lecture continue
        if (showChanList && curList != null) {
            val list = curList!!
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(320.dp)
                    .background(Color(0xF20D1117))
            ) {
                // En-tête catégorie (cliquable pour changer de catégorie)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = liveCats != null) { showCatPick = !showCatPick }
                        .background(Color(0xFF0E1320)).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("CATÉGORIE", color = Color(0xFF66738A), fontSize = 9.sp)
                        Text(curCatName.ifEmpty { "Chaînes" }, color = Color.White, fontSize = 14.sp, maxLines = 1)
                    }
                    if (liveCats != null) Text(if (showCatPick) "▲" else "▼", color = Color(0xFF22E5FF), fontSize = 12.sp)
                }
                if (showCatPick && liveCats != null) {
                    LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        items(liveCats) { (cat, reps) ->
                            val sel = cat == curCatName
                            Text(
                                cat, color = if (sel) Color.White else Color(0xFFCAD4E0), fontSize = 13.sp, maxLines = 1,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) Color(0xFF22E5FF) else Color(0x14FFFFFF))
                                    .clickable { curCatName = cat; curList = reps; chanSel = 0; showCatPick = false }
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                            )
                        }
                    }
                } else {
                    val listState = rememberLazyListState()
                    LaunchedEffect(chanSel, list) { if (chanSel in list.indices) listState.animateScrollToItem(chanSel) }
                    LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                        itemsIndexed(list) { i, c ->
                            val isCur = c.url == curCh.url
                            val isSel = i == chanSel
                            Row(
                                Modifier.fillMaxWidth().clickable { chanSel = i; playCh(c) }
                                    .background(if (isSel) Color(0x3322E5FF) else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(38.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFF141B2B)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (c.logo.isNotEmpty()) AsyncImage(model = c.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                    else Text("${i + 1}", color = Color(0xFF66738A), fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.name, color = if (isCur) Color(0xFF22E5FF) else Color.White, fontSize = 13.sp, maxLines = 1)
                                    if (c.epgId.isNotEmpty()) {
                                        val now = remember(c.epgId, c.srcIdx) { EpgStore.nowNext(c.srcIdx, c.epgId).first }
                                        if (!now.isNullOrBlank())
                                            Text(now, color = Color(0xFF8B98A9), fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                                if (isCur) Text("▶", color = Color(0xFF22E5FF), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        // Menu du bas (OK / flèche bas / toucher l'écran)
        if (uiVisible) {
            val tv = tracksVer
            val subs = remember(tv) { trackList(C.TRACK_TYPE_TEXT) }
            val auds = remember(tv) { trackList(C.TRACK_TYPE_AUDIO) }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC07090D))) {
                if (menu == "quality" && qualities != null)
                    PlayerSubMenu(qualities.map { qualityLabel(it) }, qualities.indexOfFirst { it.url == curCh.url }) { i -> playCh(qualities[i]); menu = "" }
                if (menu == "subs")
                    PlayerSubMenu(listOf("Désactivés") + subs.map { it.first }, 0) { i ->
                        if (i == 0) selectTrack(C.TRACK_TYPE_TEXT, null, 0)
                        else { val t = subs[i - 1]; selectTrack(C.TRACK_TYPE_TEXT, t.second, t.third) }
                        menu = ""
                    }
                if (menu == "audio")
                    PlayerSubMenu(auds.map { it.first }, -1) { i -> val t = auds[i]; selectTrack(C.TRACK_TYPE_AUDIO, t.second, t.third); menu = "" }
                if (menu == "info") {
                    val t = tracksVer; val p = posMs // rafraîchit le panneau pendant la lecture
                    val vf = remember(t, p) { player.videoFormat }
                    val af = remember(t, p) { player.audioFormat }
                    val vs = player.videoSize
                    val w = if (vs.width > 0) vs.width else vf?.width ?: 0
                    val h = if (vs.height > 0) vs.height else vf?.height ?: 0
                    val vbr = vf?.bitrate?.takeIf { it > 0 } ?: vf?.averageBitrate?.takeIf { it > 0 }
                    val lines = buildList {
                        add("Résolution" to (if (w > 0 && h > 0) "$w × $h${resLabel(h)}" else "en cours…"))
                        codecName(vf?.sampleMimeType, vf?.codecs)?.let { add("Codec vidéo" to it) }
                        vf?.frameRate?.takeIf { it > 0f }?.let { add("Images/s" to "%.0f fps".format(it)) }
                        vbr?.let { add("Débit vidéo" to "${it / 1000} kb/s") }
                        codecName(af?.sampleMimeType, af?.codecs)?.let { add("Codec audio" to it) }
                        af?.channelCount?.takeIf { it > 0 }?.let { add("Canaux audio" to channelsLabel(it)) }
                        af?.sampleRate?.takeIf { it > 0 }?.let { add("Échantillonnage" to "${it / 1000f} kHz".replace(".0 kHz", " kHz")) }
                        add("Qualité" to qualityLabel(curCh))
                    }
                    Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Infos du flux", color = Color(0xFF22E5FF), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(bottom = 4.dp))
                        lines.forEach { (k, v) ->
                            Text("$k : $v", color = Color(0xFFD7E0EC), fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
                // Barre de progression (VOD) ou statut EN DIRECT (Live)
                if (resumable && durMs > 0) {
                    val remMin = ((durMs - posMs).coerceAtLeast(0L) / 60000L)
                    Text("Reste $remMin min", color = Color(0xFFD7E0EC), fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtT(posMs), color = Color.White, fontSize = 11.sp)
                        Slider(
                            value = posMs.coerceIn(0L, durMs).toFloat(),
                            onValueChange = { posMs = it.toLong() },
                            onValueChangeFinished = { player.seekTo(posMs) },
                            valueRange = 0f..durMs.toFloat(),
                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                        )
                        Text(fmtT(durMs), color = Color.White, fontSize = 11.sp)
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFE53964)))
                        Spacer(Modifier.width(6.dp))
                        Text("EN DIRECT", color = Color.White, fontSize = 12.sp)
                    }
                }
                // Barre d'outils : icône + libellé
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    curList?.let { l ->
                        if (l.size > 1) {
                            PlayerTool("📺", "Chaînes") { chanSel = l.indexOfFirst { it.url == curCh.url }.coerceAtLeast(0); showChanList = true; uiVisible = false }
                            PlayerTool("⏮", "Préc.") { zap(-1) }
                            PlayerTool("⏭", "Suiv.") { zap(1) }
                        }
                    }
                    PlayerTool("⛶", resizeLabels[resize]) { resize = (resize + 1) % resizeModes.size }
                    PlayerTool("ⓘ", "Infos", menu == "info") { menu = if (menu == "info") "" else "info" }
                    PlayerTool("Aa", "Sous-titres +") { subScale = when { subScale < 1.2f -> 1.4f; subScale < 1.6f -> 1.8f; else -> 1f }; saveSubScale(ctx, subScale) }
                    if (qualities != null && qualities.size > 1)
                        PlayerTool("🎚", "Qualité", menu == "quality") { menu = if (menu == "quality") "" else "quality" }
                    if (auds.size > 1)
                        PlayerTool("🔊", "Audio", menu == "audio") { menu = if (menu == "audio") "" else "audio" }
                    if (subs.isNotEmpty())
                        PlayerTool("💬", "Sous-titres", menu == "subs") { menu = if (menu == "subs") "" else "subs" }
                    if (resumable) {
                        PlayerTool("↺", "Recommencer") { player.seekTo(0) }
                        PlayerTool("⏭", "Intro") { player.seekTo(player.currentPosition + 85000) }
                    }
                }
            }
        }
    }
}

fun fmtT(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val se = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, se) else "%d:%02d".format(m, se)
}

// Libellés pour le panneau d'infos du flux
fun resLabel(h: Int): String = when {
    h >= 2160 -> "  (4K)"; h >= 1080 -> "  (Full HD)"; h >= 720 -> "  (HD)"; h in 1..719 -> "  (SD)"; else -> ""
}
fun channelsLabel(n: Int): String = when (n) { 1 -> "Mono"; 2 -> "Stéréo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$n canaux" }
fun codecName(mime: String?, codecs: String?): String? {
    val m = (mime ?: return codecs).substringAfter('/').uppercase()
    val pretty = when {
        m.contains("HEVC") || m.contains("H265") -> "HEVC (H.265)"
        m.contains("AVC") || m.contains("H264") -> "H.264 (AVC)"
        m.contains("MP4A") || m.contains("AAC") -> "AAC"
        m.contains("AC3") && m.contains("E") -> "E-AC3"
        m.contains("AC3") -> "AC3"
        m.contains("VP9") -> "VP9"
        m.contains("AV1") -> "AV1"
        m.contains("MPEG") -> "MPEG"
        else -> m
    }
    return pretty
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

// Résolution courte pour les badges (top-droite du lecteur, panneau infos)
fun resShort(w: Int, h: Int): String? = if (h <= 0) null else when {
    h >= 2160 -> "4K"; h >= 1080 -> "1080p"; h >= 720 -> "720p"; h >= 1 -> "${h}p"; else -> null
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
fun PlayerTool(icon: String, label: String, active: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.tvFocus(RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
            .background(if (active) Color(0x3322E5FF) else Color.Transparent)
            .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 17.sp)
        Spacer(Modifier.width(7.dp))
        Text(label, color = if (active) Color(0xFF22E5FF) else Color.White, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
fun PlayerBarBtn(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, color = Color(0x22FFFFFF), shape = RoundedCornerShape(20.dp),
        modifier = Modifier.padding(horizontal = 4.dp)
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
fun CircleBtn(label: String, sizeDp: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(Color(0x40FFFFFF))
            .border(1.dp, Color(0x33FFFFFF), CircleShape).tvFocus(CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = Color.White, fontSize = (sizeDp / 2).sp) }
}

@Composable
fun PlayerSubMenu(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xF20D1117)).padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Text(
                o, color = if (sel) Color.White else Color(0xFFCAD4E0), fontSize = 14.sp, maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (sel) Color(0xFF22E5FF) else Color(0x14FFFFFF))
                    .clickable { onPick(i) }.padding(horizontal = 16.dp, vertical = 11.dp)
            )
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
