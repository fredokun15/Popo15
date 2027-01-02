package com.iptv.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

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

    NeoScreen(dim = 0.45f) { Column(
        Modifier.align(Alignment.TopCenter).widthIn(max = 620.dp).fillMaxSize()
            .verticalScroll(rememberScrollState()).padding(24.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Text(if (canCancel) "Ajouter une playlist" else "Mon lecteur IPTV", color = Color.White, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        Row {
            NeoChip("Xtream Codes", kind == "xtream") { kind = "xtream" }
            NeoChip("Stalker (MAC)", kind == "stalker") { kind = "stalker" }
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
                NeoChip("HLS (.m3u8)", ext == "m3u8") { ext = "m3u8" }
                NeoChip("MPEG-TS (.ts)", ext == "ts") { ext = "ts" }
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(
            shape = cutShape(16.dp),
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
            enabled = !loading, modifier = Modifier.fillMaxWidth().height(50.dp)
        ) { Text(if (loading) (if (progress.isNotBlank()) "Téléchargement… $progress" else "Connexion…") else "Valider la playlist") }
        if (loading) { Spacer(Modifier.height(8.dp)); Text("Le catalogue est téléchargé et mis en cache (ça peut prendre quelques minutes).", color = Color(0xFF8B98A9), fontSize = 12.sp) }
        if (canCancel) {
            Spacer(Modifier.height(8.dp))
            NeoButton("Annuler", modifier = Modifier.fillMaxWidth()) { onCancel() }
        }
        if (error.isNotEmpty()) { Spacer(Modifier.height(12.dp)); Text(error, color = Color(0xFFFF8A80)) }
    } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcesScreen(sources: List<Cfg>, onAdd: () -> Unit, onDelete: (Int) -> Unit, onRename: (Int, String) -> Unit, onToggle: (Int) -> Unit, onReload: (Int) -> Unit, onEdit: (Int, Cfg) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContextSafe()
    var renameIdx by remember { mutableStateOf(-1) }
    var renameText by remember { mutableStateOf("") }
    var editIdx by remember { mutableStateOf(-1) }
    var tmdbKey by remember { mutableStateOf(loadTmdbKey(ctx)) }
    BackHandler { onBack() }
    NeoScreen(dim = 0.45f) { Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NeoIconBtn(Ic.Back, "Retour") { onBack() }
            Spacer(Modifier.width(14.dp))
            Text("Réglages", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(sources.size) { idx ->
                val s = sources[idx]
                Column(Modifier.padding(vertical = 5.dp).fillMaxWidth().clip(cutShape(16.dp)).background(Color(0xD90E1320)).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(cutShape(6.dp)).background(if (s.enabled) srcColor(idx) else Neo.Line))
                        Spacer(Modifier.width(10.dp))
                        Text(s.name.ifEmpty { "Source ${idx + 1}" }, color = if (s.enabled) Color.White else Neo.Dim, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(10.dp))
                        Text(if (s.kind == "stalker") "Stalker" else "Xtream", color = Neo.Cyan, fontSize = 12.sp)
                        if (!s.enabled) { Spacer(Modifier.width(10.dp)); Text("Désactivée", color = Color(0xFFFF8A80), fontSize = 12.sp) }
                    }
                    Text(s.host, color = Neo.Dim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(start = 22.dp, top = 2.dp))
                    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeoButton("Éditer") { editIdx = idx }
                        NeoButton("Renommer") { renameIdx = idx; renameText = s.name }
                        NeoButton("Recharger", icon = Ic.Refresh) { onReload(idx) }
                        NeoButton(if (s.enabled) "Désactiver" else "Réactiver") { onToggle(idx) }
                        NeoButton("Supprimer", style = 2) { onDelete(idx) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        NeoButton("Ajouter une playlist", style = 1, icon = Ic.Plus, big = true, modifier = Modifier.fillMaxWidth()) { onAdd() }
        Spacer(Modifier.height(16.dp))
        Spacer(Modifier.height(10.dp))
        Text("Tendances et images de fond", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            tmdbKey, { tmdbKey = it; saveTmdbKey(ctx, it.trim()) }, singleLine = true,
            label = { Text("Clé API TMDB (gratuite)") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
        Text("Crée une clé gratuite sur themoviedb.org (Réglages → API), colle-la ici pour activer les Tendances et les grandes images de fond des films et séries.",
            color = Neo.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    } }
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
