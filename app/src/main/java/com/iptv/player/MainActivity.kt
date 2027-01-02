package com.iptv.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color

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
