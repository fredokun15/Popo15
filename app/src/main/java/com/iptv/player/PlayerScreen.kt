package com.iptv.player

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PlayerScreen(ch: Ch, resumable: Boolean, cfg: Cfg, playlist: List<Ch>? = null, qualities: List<Ch>? = null, liveCats: List<Pair<String, List<Ch>>>? = null, favUrls: Set<String> = emptySet(), plot: String = "", urlFor: (Ch) -> String? = { it.url }, liveVariants: (Ch) -> List<Ch> = { emptyList() }, onFav: (Ch) -> Unit = {}, onNext: (Ch) -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    val activity = remember { ctx.findActivity() }
    var uiVisible by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf("") } // "", "quality", "info", "more", "subs", "audio"
    // Télécommande : bouton choisi dans la barre (0 = actions, 1 = lecture VOD) et ligne choisie dans un panneau
    var barRow by remember { mutableIntStateOf(0) }
    var barSel by remember { mutableIntStateOf(0) }
    var panelSel by remember { mutableIntStateOf(0) }
    var dpad by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf("") }
    var tracksVer by remember { mutableIntStateOf(0) }
    var showChanList by remember { mutableStateOf(false) }
    var chanSel by remember { mutableIntStateOf(0) }
    var curList by remember { mutableStateOf(playlist) }
    var curCatName by remember { mutableStateOf(ch.group) }
    var showCatPick by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    val focusReq = remember { FocusRequester() }
    val prefs = remember { ctx.iptvPrefs() }
    fun posKeyFor(c: Ch): String? = if (resumable) "pos_" + favKey(c) else null
    var curCh by remember { mutableStateOf(ch) }
    // Live : variantes de la chaîne en cours ; film ou épisode : liste reçue à l'ouverture
    var curQualities by remember { mutableStateOf(if (resumable) qualities ?: emptyList() else liveVariants(ch)) }
    var epg by remember { mutableStateOf<Pair<String?, String?>?>(null) }
    var epgDesc by remember { mutableStateOf<String?>(null) }
    var nameFlash by remember { mutableStateOf(false) }
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    val scope = rememberCoroutineScope()
    val player = remember { buildPlayer(ctx).apply { playWhenReady = true } }
    var playError by remember { mutableStateOf<String?>(null) }
    var lastErr by remember { mutableStateOf("Lecture impossible.") }
    var failTick by remember { mutableIntStateOf(0) }
    var recovery by remember { mutableIntStateOf(0) }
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
        val pk = "pct_" + favKey(c)   // avancement affiché dans « Continuer à regarder » ; 100 = terminé
        if (d > 0 && player.currentPosition > d - 20000) prefs.edit().remove(k).remove("pos_" + c.url.hashCode()).putLong(pk, 100L).apply()
        else prefs.edit().putLong(k, player.currentPosition).putLong(pk, if (d > 0) player.currentPosition * 100 / d else 0L).apply()
    }
    fun playCh(target: Ch) {
        savePosOf(curCh)
        nameFlash = target.nk != curCh.nk || target.nk.isBlank()   // pas de rappel du nom pour un simple changement de qualité
        curCh = target
        if (!resumable) curQualities = liveVariants(target)
        onNext(target)
        recovery = 0
        loadMedia(target)
    }
    // Place de la chaîne en cours, même si on lit une autre de ses qualités
    fun placeIn(l: List<Ch>): Int = l.indexOfFirst { it.url == curCh.url }.let { i -> if (i >= 0 || curCh.nk.isBlank()) i else l.indexOfFirst { it.nk == curCh.nk } }
    fun zap(delta: Int) {
        val list = curList ?: return
        val idx = placeIn(list)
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
    // Le programme a pu changer depuis l'ouverture de la chaîne
    LaunchedEffect(uiVisible) {
        if (uiVisible && !resumable && curCh.epgId.isNotEmpty()) { epg = EpgStore.nowNext(curCh.srcIdx, curCh.epgId); epgDesc = EpgStore.nowDesc(curCh.srcIdx, curCh.epgId) }
    }
    // Affiche puis masque le nom de la chaîne à chaque changement
    LaunchedEffect(curCh.url, nameFlash) { if (nameFlash) { kotlinx.coroutines.delay(1000); nameFlash = false } }
    // Position de lecture pour la barre de progression (VOD)
    LaunchedEffect(Unit) {
        val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE)
        while (true) {
            clock = hm.format(java.util.Date())
            posMs = player.currentPosition
            durMs = player.duration.coerceAtLeast(0L)
            kotlinx.coroutines.delay(500)
        }
    }
    // Masquage auto des contrôles après quelques secondes
    LaunchedEffect(uiVisible, menu, showChanList, barRow, barSel) {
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
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) { paused = !ready }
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
        val qs = curQualities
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
    fun openBar() { menu = ""; barRow = 0; barSel = 0; uiVisible = true }
    fun openList() {
        val l = curList ?: return
        if (l.size > 1) { chanSel = placeIn(l).coerceAtLeast(0); menu = ""; uiVisible = false; showChanList = true }
    }
    fun openPanel(m: String) { panelSel = if (m == "quality") curQualities.indexOfFirst { it.url == curCh.url }.coerceAtLeast(0) else 0; menu = if (menu == m) "" else m }
    fun playPause() { if (player.playWhenReady) player.pause() else player.play() }
    fun jump(d: Long) { player.seekTo((player.currentPosition + d).coerceAtLeast(0L)) }
    fun resNow(): String? { val vs = player.videoSize; val vf = player.videoFormat; return if (vs.height > 0) resShort(vs.width, vs.height) else resShort(vf?.width ?: 0, vf?.height ?: 0) }
    // Panneau, liste, barre, puis sortie
    fun goBack() {
        when {
            menu != "" -> menu = ""
            showChanList -> showChanList = false
            uiVisible -> uiVisible = false
            else -> onBack()
        }
    }
    fun barActions(): List<BarAction> = buildList {
        if ((curList?.size ?: 0) > 1) {
            add(BarAction(Ic.List, "Chaînes") { openList() })
            add(BarAction(Ic.Prev, "Préc.") { zap(-1) })
            add(BarAction(Ic.Next, "Suiv.") { zap(1) })
        }
        add(BarAction(Ic.Quality, "Qualité" + (if (curQualities.size > 1) resNow()?.let { " · $it" } ?: "" else " · Auto"), menu == "quality") { openPanel("quality") })
        add(BarAction(Ic.Info, "Infos", menu == "info") { openPanel("info") })
        add(BarAction(Ic.Plus, "Plus", menu == "more" || menu == "audio" || menu == "subs") { openPanel("more") })
    }
    fun vodActions(): List<BarAction> = if (!resumable) emptyList() else listOf(
        BarAction(Ic.Rewind, "-10 s") { jump(-10000) },
        BarAction(if (paused) Ic.Play else Ic.Pause, if (paused) "Lecture" else "Pause") { playPause() },
        BarAction(Ic.Forward, "+10 s") { jump(10000) },
        BarAction(Ic.Restart, "Recommencer") { player.seekTo(0) },
        BarAction(Ic.Next, "Passer l'intro") { jump(85000) }
    )
    // Lignes du panneau ouvert (vide pour Infos, ou Qualité avec une seule version)
    fun panelLines(): List<Pair<String, () -> Unit>> = when (menu) {
        "quality" -> if (curQualities.size > 1) curQualities.map { q -> qualityLabel(q) to { playCh(q); menu = "" } } else emptyList()
        "subs" -> listOf("Désactivés" to { selectTrack(C.TRACK_TYPE_TEXT, null, 0); menu = "" }) +
            trackList(C.TRACK_TYPE_TEXT).map { t -> t.first to { selectTrack(C.TRACK_TYPE_TEXT, t.second, t.third); menu = "" } }
        "audio" -> trackList(C.TRACK_TYPE_AUDIO).map { t -> t.first to { selectTrack(C.TRACK_TYPE_AUDIO, t.second, t.third); menu = "" } }
        "more" -> buildList<Pair<String, () -> Unit>> {
            if (!resumable) add((if (paused) "Reprendre la lecture" else "Mettre en pause") to { playPause(); menu = "" })
            add("Format : ${resizeLabels[resize]}" to { resize = (resize + 1) % resizeModes.size })
            add("Taille du texte : ${when { subScale < 1.2f -> "normale"; subScale < 1.6f -> "grande"; else -> "très grande" }}" to {
                subScale = when { subScale < 1.2f -> 1.4f; subScale < 1.6f -> 1.8f; else -> 1f }; saveSubScale(ctx, subScale)
            })
            if (trackList(C.TRACK_TYPE_AUDIO).size > 1) add("Audio" to { panelSel = 0; menu = "audio" })
            if (trackList(C.TRACK_TYPE_TEXT).isNotEmpty()) add("Sous-titres" to { panelSel = 0; menu = "subs" })
            if (curCh.url != null) add((if (favKey(curCh) in favUrls) "Retirer des favoris" else "Ajouter aux favoris") to { onFav(curCh) })
        }
        else -> emptyList()
    }
    fun retry() { recovery = 0; playError = null; loadMedia(curCh) }
    BackHandler { goBack() }
    LaunchedEffect(hud) { if (hud.isNotEmpty()) { kotlinx.coroutines.delay(800); hud = "" } }

    LaunchedEffect(Unit) { try { focusReq.requestFocus() } catch (_: Exception) {} }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focusReq).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else if (e.key == Key.MediaPlayPause) { playPause(); true }
                else { dpad = true; when {
                    showChanList && curList != null -> when (e.key) {
                        Key.DirectionUp -> { chanSel = (chanSel - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { chanSel = (chanSel + 1).coerceAtMost(curList!!.size - 1); true }
                        Key.DirectionCenter, Key.Enter -> { curList!!.getOrNull(chanSel)?.let { playCh(it) }; true }
                        Key.DirectionLeft -> { showChanList = false; true }
                        else -> false
                    }
                    !uiVisible -> when (e.key) {
                        Key.DirectionLeft -> { zap(-1); true }
                        Key.DirectionRight -> { zap(1); true }
                        Key.DirectionUp -> { openList(); true }
                        Key.DirectionCenter, Key.Enter -> { if (playError != null) retry() else openBar(); true }
                        Key.DirectionDown -> { openBar(); true }
                        else -> false
                    }
                    panelLines().isNotEmpty() -> { val l = panelLines(); when (e.key) {
                        Key.DirectionUp -> { panelSel = (panelSel - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { panelSel = (panelSel + 1).coerceAtMost(l.size - 1); true }
                        Key.DirectionCenter, Key.Enter -> { l.getOrNull(panelSel)?.second?.invoke(); true }
                        Key.DirectionLeft, Key.DirectionRight -> true
                        else -> false
                    } }
                    else -> { val l = if (barRow == 1) vodActions() else barActions(); when (e.key) {
                        Key.DirectionLeft -> { barSel = (barSel - 1).coerceAtLeast(0); true }
                        Key.DirectionRight -> { barSel = (barSel + 1).coerceAtMost(l.size - 1); true }
                        Key.DirectionUp -> { if (resumable) { if (barRow == 0) { barRow = 1; barSel = 1 } } else openList(); true }
                        Key.DirectionDown -> { if (barRow == 1) { barRow = 0; barSel = 0 }; true }
                        Key.DirectionCenter, Key.Enter -> { l.getOrNull(barSel)?.run?.invoke(); true }
                        else -> false
                    } }
                } }
            }
            .onSizeChanged { boxW = it.width; boxH = it.height }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (showChanList) { showChanList = false }
                        else { dpad = false; if (uiVisible) { uiVisible = false; menu = "" } else openBar() }
                    },
                    onDoubleTap = { offset ->
                        val d = if (offset.x < boxW / 2f) -10000L else 10000L
                        player.seekTo((player.currentPosition + d).coerceAtLeast(0L))
                        hud = if (d < 0) "-10 s" else "+10 s"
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
                            hud = "Luminosité ${(bright * 100).toInt()} %"
                        } else {
                            vol = (vol + delta).coerceIn(0f, 1f)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (vol * maxVol).toInt(), 0)
                            hud = "Volume ${(vol * 100).toInt()} %"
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
                Modifier.align(Alignment.Center).background(Color(0xCC07090D), cutShape(16.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(playError!!, color = Color.White, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                PillButton("Réessayer", filled = true) { retry() }
            }
        }
        // Gros bouton, seulement quand la lecture est vraiment en pause
        if (paused && playError == null && !showChanList && menu == "")
            Box(Modifier.align(Alignment.Center)) { CircleBtn(Ic.Play, "Lecture", 76, primary = true) { player.play() } }
        val prog = remember(curCh.srcIdx, curCh.epgId, epg, uiVisible) { if (resumable) null else EpgStore.cur(curCh.srcIdx, curCh.epgId) }
        val hours = remember(prog) { prog?.let { p -> val f = java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE); f.format(java.util.Date(p.start)) + " – " + f.format(java.util.Date(p.stop)) } }
        val title = remember(curCh.name) { shownName(curCh.name).title }
        if (uiVisible) {
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(96.dp)
                    .background(Brush.verticalGradient(0f to Color(0xCC000000), 1f to Color.Transparent))
            )
            // Une seule ligne : retour, logo, nom, programme et horaire ; résolution et heure à droite
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleBtn(Ic.Back, "Retour", 42) { goBack() }
                Spacer(Modifier.width(10.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    if (curCh.logo.isNotEmpty()) {
                        AsyncImage(model = curCh.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(38.dp))
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    val now = epg?.first
                    if (!now.isNullOrBlank()) {
                        Text(now, color = Neo.Soft, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.4f, fill = false).padding(start = 12.dp))
                        if (hours != null) Text(hours, color = Neo.Dim, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
                    }
                }
                val tick = posMs   // la résolution arrive après le début de la lecture
                remember(tick, tracksVer) { resNow() }?.let { ResBadge(it) }
                Text(clock, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
            }
        }
        if (hud.isNotEmpty()) {
            Box(
                Modifier.align(Alignment.Center)
                    .background(Color(0xAA000000), cutShape(10.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) { Text(hud, color = Color.White, fontSize = 18.sp) }
        }
        // Changement de chaîne : logo et nom, une seconde
        if (nameFlash && playError == null) Row(
            Modifier.align(Alignment.Center).clip(cutShape(14.dp)).background(Color(0xCC07090D)).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (curCh.logo.isNotEmpty()) {
                AsyncImage(model = curCh.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(44.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        // Liste des chaînes façon box TV (flèche haut) : défile pendant que la lecture continue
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
                        Text("Catégorie", color = Neo.Dim, fontSize = 11.sp)
                        Text(curCatName.ifEmpty { "Chaînes" }, color = Color.White, fontSize = 14.sp, maxLines = 1)
                    }
                    if (liveCats != null) NeoIcon(if (showCatPick) Ic.Up else Ic.Down, 14.dp, Neo.Cyan)
                }
                if (showCatPick && liveCats != null) {
                    LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        items(liveCats) { (cat, reps) ->
                            val sel = cat == curCatName
                            Text(
                                cat, color = if (sel) Neo.Ink else Color(0xFFCAD4E0), fontSize = 13.sp, maxLines = 1,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    .clip(cutShape(10.dp))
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
                                    Modifier.size(38.dp).clip(cutShape(7.dp)).background(Color(0xFF141B2B)),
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
                                if (isCur) NeoIcon(Ic.Play, 11.dp, Neo.Cyan)
                            }
                        }
                    }
                }
            }
        }
        // Menu du bas (OK / flèche bas / toucher l'écran)
        if (uiVisible) {
            val refresh = tracksVer + (posMs / 1000).toInt()   // pistes et résolution évoluent pendant la lecture
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC07090D))) {
                val lines = remember(refresh, menu, curCh, curQualities, resize, subScale, paused, favUrls) { panelLines() }
                if (lines.isNotEmpty())
                    PlayerSubMenu(lines.map { it.first }, if (menu == "quality") curQualities.indexOfFirst { it.url == curCh.url } else -1, if (dpad) panelSel else -1) { i -> lines[i].second() }
                else if (menu == "quality") Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Une seule version disponible", color = Color.White, fontSize = 15.sp)
                    resNow()?.let { ResBadge(it) }
                }
                if (menu == "info") {
                    val t = tracksVer; val p = posMs // rafraîchit le panneau pendant la lecture
                    val vf = remember(t, p) { player.videoFormat }
                    val af = remember(t, p) { player.audioFormat }
                    val vs = player.videoSize
                    val w = if (vs.width > 0) vs.width else vf?.width ?: 0
                    val h = if (vs.height > 0) vs.height else vf?.height ?: 0
                    val vbr = vf?.bitrate?.takeIf { it > 0 } ?: vf?.averageBitrate?.takeIf { it > 0 }
                    val tech = buildList {
                        add("Résolution" to (if (w > 0 && h > 0) "$w × $h${resLabel(h)}" else "en cours…"))
                        codecName(vf?.sampleMimeType, vf?.codecs)?.let { add("Codec vidéo" to it) }
                        vf?.frameRate?.takeIf { it > 0f }?.let { add("Images/s" to "%.0f fps".format(it)) }
                        vbr?.let { add("Débit vidéo" to "${it / 1000} kb/s") }
                        codecName(af?.sampleMimeType, af?.codecs)?.let { add("Codec audio" to it) }
                        af?.channelCount?.takeIf { it > 0 }?.let { add("Canaux audio" to channelsLabel(it)) }
                        af?.sampleRate?.takeIf { it > 0 }?.let { add("Échantillonnage" to "${it / 1000f} kHz".replace(".0 kHz", " kHz")) }
                        add("Qualité" to qualityLabel(curCh))
                    }
                    Column(Modifier.widthIn(max = 760.dp).heightIn(max = 230.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        val head = if (resumable) title else epg?.first
                        if (!head.isNullOrBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(head, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (hours != null) Text(hours, color = Neo.Cyan, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
                        } else Text("Pas de programme pour cette chaîne", color = Neo.Soft, fontSize = 15.sp)
                        if (prog != null && prog.stop > prog.start) {
                            val done = ((System.currentTimeMillis() - prog.start).toFloat() / (prog.stop - prog.start)).coerceIn(0f, 1f)
                            Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(4.dp).background(Color(0x33FFFFFF))) { Box(Modifier.fillMaxWidth(done).fillMaxHeight().background(Neo.Cyan)) }
                        }
                        if (!resumable) epg?.second?.let { Text("Ensuite : $it", color = Neo.Soft, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        val desc = if (resumable) plot else epgDesc
                        if (!desc.isNullOrBlank()) Text(desc, color = Neo.Soft, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                        Text(tech.joinToString("  ·  ") { it.second.trim() }, color = Neo.Dim, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 10.dp))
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
                        Text(if (resumable) "Chargement…" else "En direct", color = Color.White, fontSize = 13.sp)
                    }
                }
                // Film ou série : commandes de lecture
                if (resumable) ActionRow(vodActions(), if (dpad && barRow == 1 && lines.isEmpty()) barSel else -1)
                ActionRow(remember(refresh, menu, curCh, curQualities, curList) { barActions() }, if (dpad && barRow == 0 && lines.isEmpty()) barSel else -1)
            }
        }
    }
}

class BarAction(val ic: Ic, val label: String, val active: Boolean = false, val run: () -> Unit)

@Composable
private fun ActionRow(actions: List<BarAction>, focus: Int) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        actions.forEachIndexed { i, a -> PlayerTool(a.ic, a.label, a.active, i == focus, a.run) }
    }
}

@Composable
private fun ResBadge(t: String) {
    Box(
        Modifier.padding(start = 10.dp).clip(cutShape(10.dp)).background(Color(0x4D000000))
            .border(1.dp, Color(0x59FFFFFF), cutShape(10.dp)).padding(horizontal = 9.dp, vertical = 4.dp)
    ) { Text(t, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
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

// Résolution courte pour les badges (top-droite du lecteur, panneau infos)
fun resShort(w: Int, h: Int): String? = if (h <= 0) null else when {
    h >= 2160 -> "4K"; h >= 1080 -> "1080p"; h >= 720 -> "720p"; h >= 1 -> "${h}p"; else -> null
}

@Composable
fun PlayerTool(ic: Ic, label: String, active: Boolean = false, focused: Boolean = false, onClick: () -> Unit) {
    val shape = cutShape(12.dp)
    val fg = if (active) Neo.Ink else Color.White
    Row(
        Modifier.padding(horizontal = 2.dp).clip(shape).background(if (active) Neo.Cyan else if (focused) Color(0x40FFFFFF) else Color.Transparent)
            .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, shape)
            .clickable { onClick() }.padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NeoIcon(ic, 17.dp, if (active) Neo.Ink else Neo.Cyan)
        Spacer(Modifier.width(8.dp))
        Text(label, color = fg, fontSize = 13.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun CircleBtn(ic: Ic, label: String, sizeDp: Int, primary: Boolean = false, tint: Color = Color.White, onClick: () -> Unit) =
    NeoIconBtn(ic, label, tint = if (primary) Neo.Ink else tint, fill = if (primary) Neo.Cyan else Color(0xB307080F), size = sizeDp.dp, onClick = onClick)

@Composable
fun PlayerSubMenu(options: List<String>, selected: Int, focus: Int = -1, onPick: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(focus) { if (focus in options.indices) state.animateScrollToItem(focus) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp).background(Color(0xF20D1117)).padding(horizontal = 8.dp), state = state, contentPadding = PaddingValues(vertical = 8.dp)) {
        itemsIndexed(options) { i, o ->
            val sel = i == selected; val on = i == focus; val shape = cutShape(10.dp)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(shape)
                    .background(if (sel) Color(0xFF22E5FF) else if (on) Color(0x40FFFFFF) else Color(0x14FFFFFF))
                    .border(if (on) 3.dp else 0.dp, if (on) Color.White else Color.Transparent, shape)
                    .clickable { onPick(i) }.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(o, color = if (sel) Neo.Ink else Color(0xFFCAD4E0), fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
                if (sel) NeoIcon(Ic.Check, 15.dp, Neo.Ink)
            }
        }
    }
}
