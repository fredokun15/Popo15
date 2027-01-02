package com.iptv.player

import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** User-Agent réaliste : beaucoup de portails refusent le flux sans lui. */
const val IPTV_UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

class ApiException(message: String) : Exception(message)

/** Préférences chiffrées (identifiants protégés + hors sauvegarde Google). */
fun Context.iptvPrefs(): SharedPreferences = SecureStore.prefs(this)

object SecureStore {
    @Volatile private var cached: SharedPreferences? = null

    fun prefs(c: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val app = c.applicationContext
            val p = open(app)
            migrate(app, p)
            cached = p
            return p
        }
    }

    private fun open(app: Context): SharedPreferences {
        return try {
            val key = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                app, "iptv_secure", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            app.getSharedPreferences("iptv_fallback", 0)
        }
    }

    // Reprend une seule fois les anciennes préférences en clair, puis les efface.
    private fun migrate(app: Context, dest: SharedPreferences) {
        if (dest.getBoolean("_migrated", false)) return
        val old = app.getSharedPreferences("iptv", 0)
        val ed = dest.edit()
        for ((k, v) in old.all) {
            when (v) {
                is String -> ed.putString(k, v)
                is Boolean -> ed.putBoolean(k, v)
                is Int -> ed.putInt(k, v)
                is Long -> ed.putLong(k, v)
                is Float -> ed.putFloat(k, v)
                is Set<*> -> ed.putStringSet(k, v.filterIsInstance<String>().toSet())
            }
        }
        ed.putBoolean("_migrated", true)
        if (ed.commit()) old.edit().clear().commit()
    }
}

/** Lecteur ExoPlayer avec User-Agent + délais réseau tolérants. */
fun buildPlayer(ctx: Context): ExoPlayer {
    val http = DefaultHttpDataSource.Factory()
        .setUserAgent(IPTV_UA)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15000)
        .setReadTimeoutMs(25000)
        .setDefaultRequestProperties(mapOf("Accept" to "*/*"))
    // Tampon plus large : moins de coupures sur flux/connexion capricieux
    val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
        .setBufferDurationsMs(50000, 120000, 2500, 5000)   // jusqu'à 2 min d'avance, dans la limite mémoire par défaut (box TV)
        .build()
    return ExoPlayer.Builder(ctx)
        .setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(http))
        .setLoadControl(loadControl)
        .build()
}

/** Traduit une erreur de lecture en message lisible. */
fun friendlyPlayError(e: PlaybackException): String {
    var cur: Throwable? = e
    var http: Int? = null
    while (cur != null && http == null) {
        (cur as? HttpDataSource.InvalidResponseCodeException)?.let { http = it.responseCode }
        cur = cur.cause
    }
    return when {
        http == 401 || http == 403 -> "Le serveur a refusé ce flux."
        http == 404 -> "Ce flux est introuvable."
        http != null && http!! >= 500 -> "Le serveur a un problème ($http)."
        http != null -> "Le serveur a répondu $http."
        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "Pas de connexion au serveur."
        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> "Le serveur ne répond pas."
        else -> "Lecture impossible."
    }
}
