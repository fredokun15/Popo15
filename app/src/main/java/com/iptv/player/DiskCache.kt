package com.iptv.player

import java.io.File
import java.util.concurrent.atomic.AtomicInteger

// Comment lire le catalogue :
// DISK  : ce qui est déjà sur l'appareil, même ancien (affichage immédiat) ; réseau seulement si absent
// FRESH : réseau si la copie a dépassé sa durée de vie (nouveautés, en arrière-plan)
// FORCE : toujours le réseau (bouton ↻)
enum class Load { DISK, FRESH, FORCE }

object DiskCache {
    // Nombre de copies périmées servues par DISK : s'il augmente, une mise à jour de fond est utile
    val stale = AtomicInteger(0)

    fun read(f: File, mode: Load, ttl: Long): String? {
        if (mode == Load.FORCE || !f.exists()) return null
        val old = System.currentTimeMillis() - f.lastModified() >= ttl
        if (old && mode == Load.FRESH) return null
        return try { f.readText().also { if (old) stale.incrementAndGet() } } catch (_: Exception) { null }
    }
    // Écriture en deux temps : une app fermée en plein téléchargement ne laisse pas de fichier tronqué
    fun write(f: File, data: String) {
        try {
            val tmp = File(f.path + "." + Thread.currentThread().id + ".tmp")
            tmp.writeText(data)
            if (!tmp.renameTo(f)) { f.writeText(data); tmp.delete() }
        } catch (_: Exception) {}
    }
}

// Nombre de pages d'une catégorie, d'après la première
fun pageCount(total: Int, firstPage: Int): Int =
    if (firstPage <= 0 || total <= firstPage) 1 else ((total + firstPage - 1) / firstPage).coerceAtMost(500)
