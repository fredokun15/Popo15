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
    // Live : variantes de la chaîne en cours ; film ou épisode : liste reçue à l'ouverture
    var curQualities by remember { mutableStateOf(if (resumable) qualities ?: emptyList() else liveVariants(ch)) }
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
        val pk = "pct_" + favKey(c)   // avancement affiché dans « Continuer à regarder » ; 100 = terminé
        if (d > 0 && player.currentPosition > d - 20000) prefs.edit().remove(k).remove("pos_" + c.url.hashCode()).putLong(pk, 100L).apply()
        else prefs.edit().putLong(k, player.currentPosition).putLong(pk, if (d > 0) player.currentPosition * 100 / d else 0L).apply()
    }
    fun playCh(target: Ch) {
        savePosOf(curCh)
        curCh = target
        if (!resumable) curQualities = liveVariants(target)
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
                PillButton("Réessayer", filled = true) { recovery = 0; playError = null; loadMedia(curCh) }
            }
        }
        // Contrôle central lecture/pause + saut (overlay perso)
        if (uiVisible && !showChanList && playError == null) {
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                CircleBtn(Ic.Rewind, "Reculer de 10 s", 54) { player.seekTo((player.currentPosition - 10000).coerceAtLeast(0L)) }
                Spacer(Modifier.width(28.dp))
                CircleBtn(if (isPlaying) Ic.Pause else Ic.Play, if (isPlaying) "Pause" else "Lecture", 76, primary = true) { if (player.isPlaying) player.pause() else player.play() }
                Spacer(Modifier.width(28.dp))
                CircleBtn(Ic.Forward, "Avancer de 10 s", 54) { player.seekTo(player.currentPosition + 10000) }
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
                CircleBtn(Ic.Back, "Retour", 42) { onBack() }
                Spacer(Modifier.width(8.dp))
                if (curCh.logo.isNotEmpty())
                    Box(Modifier.size(44.dp).clip(cutShape(8.dp)).background(Color(0x33000000))) {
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
                        Modifier.padding(start = 6.dp).clip(cutShape(10.dp)).background(Color(0x4D000000))
                            .border(1.dp, Color(0x59FFFFFF), cutShape(10.dp)).padding(horizontal = 9.dp, vertical = 4.dp)
                    ) { Text(b, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
                if (curCh.url != null)
                    Box(Modifier.padding(start = 8.dp)) { CircleBtn(if (favTop) Ic.HeartOn else Ic.Heart, "Favori", 42, tint = if (favTop) Neo.Pink else Color.White) { onFav(curCh) } }
            }
        }
        if (hud.isNotEmpty()) {
            Box(
                Modifier.align(Alignment.Center)
                    .background(Color(0xAA000000), cutShape(10.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) { Text(hud, color = Color.White, fontSize = 18.sp) }
        }
        // EPG (programme en cours / suivant) + nom de la chaîne + playlist (éphémère, quand les contrôles sont masqués)
        if (!uiVisible && (nameFlash || epg?.first != null)) Box(
            Modifier.align(Alignment.BottomStart).padding(16.dp)
                .background(Color(0x99000000), cutShape(8.dp))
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
            val tv = tracksVer
            val subs = remember(tv) { trackList(C.TRACK_TYPE_TEXT) }
            val auds = remember(tv) { trackList(C.TRACK_TYPE_AUDIO) }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC07090D))) {
                if (menu == "quality" && curQualities.size > 1) {
                    val qs = curQualities
                    PlayerSubMenu(qs.map { qualityLabel(it) }, qs.indexOfFirst { it.url == curCh.url }) { i -> playCh(qs[i]); menu = "" }
                }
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
                        Text(if (resumable) "Chargement…" else "En direct", color = Color.White, fontSize = 13.sp)
                    }
                }
                // Barre d'outils : icône + libellé
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    curList?.let { l ->
                        if (l.size > 1) {
                            PlayerTool(Ic.List, "Chaînes") { chanSel = l.indexOfFirst { it.url == curCh.url }.coerceAtLeast(0); showChanList = true; uiVisible = false }
                            PlayerTool(Ic.Prev, "Préc.") { zap(-1) }
                            PlayerTool(Ic.Next, "Suiv.") { zap(1) }
                        }
                    }
                    PlayerTool(Ic.Ratio, resizeLabels[resize]) { resize = (resize + 1) % resizeModes.size }
                    PlayerTool(Ic.Info, "Infos", menu == "info") { menu = if (menu == "info") "" else "info" }
                    PlayerTool(Ic.TextSize, "Taille du texte") { subScale = when { subScale < 1.2f -> 1.4f; subScale < 1.6f -> 1.8f; else -> 1f }; saveSubScale(ctx, subScale) }
                    if (curQualities.size > 1)
                        PlayerTool(Ic.Quality, "Qualité", menu == "quality") { menu = if (menu == "quality") "" else "quality" }
                    if (auds.size > 1)
                        PlayerTool(Ic.Audio, "Audio", menu == "audio") { menu = if (menu == "audio") "" else "audio" }
                    if (subs.isNotEmpty())
                        PlayerTool(Ic.Subs, "Sous-titres", menu == "subs") { menu = if (menu == "subs") "" else "subs" }
                    if (resumable) {
                        PlayerTool(Ic.Restart, "Recommencer") { player.seekTo(0) }
                        PlayerTool(Ic.Forward, "Passer l'intro") { player.seekTo(player.currentPosition + 85000) }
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

// Résolution courte pour les badges (top-droite du lecteur, panneau infos)
fun resShort(w: Int, h: Int): String? = if (h <= 0) null else when {
    h >= 2160 -> "4K"; h >= 1080 -> "1080p"; h >= 720 -> "720p"; h >= 1 -> "${h}p"; else -> null
}

@Composable
fun PlayerTool(ic: Ic, label: String, active: Boolean = false, onClick: () -> Unit) {
    val shape = cutShape(12.dp)
    val fg = if (active) Neo.Ink else Color.White
    Row(
        Modifier.tvFocus(shape).clip(shape).background(if (active) Neo.Cyan else Color.Transparent)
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
fun PlayerSubMenu(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xF20D1117)).padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Text(
                o, color = if (sel) Neo.Ink else Color(0xFFCAD4E0), fontSize = 14.sp, maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .clip(cutShape(10.dp))
                    .background(if (sel) Color(0xFF22E5FF) else Color(0x14FFFFFF))
                    .clickable { onPick(i) }.padding(horizontal = 16.dp, vertical = 11.dp)
            )
        }
    }
}
