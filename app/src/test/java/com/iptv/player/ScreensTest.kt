package com.iptv.player

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.decode.DataSource
import coil.request.SuccessResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

// Ouvre l'app avec un faux catalogue (aucun réseau) et parcourt les écrans
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-hdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val cfg = Cfg("http://127.0.0.1:1", "u", "p", "ts", "Démo")
    private val names = listOf("Marée haute", "Désert rouge", "Le phare", "Nuit blanche", "Atlas", "Orbite", "Haute ville", "Crête nord")

    private fun put(action: String, json: String) =
        File(ctx.catalogDir(), "xt_" + srcTag(cfg) + "_" + action.hashCode() + ".json").writeText(json)

    @Before fun catalogue() {
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(ctx).components {
            add(coil.intercept.Interceptor { chain -> SuccessResult(image(chain.request.data.toString()), chain.request, DataSource.MEMORY) })
        }.build())
        ctx.iptvPrefs().edit().clear().commit()
        val cats = """[{"category_id":"1","category_name":"Action"},{"category_id":"2","category_name":"Comédie"},{"category_id":"3","category_name":"Thriller"}]"""
        listOf("get_vod_categories", "get_series_categories", "get_live_categories").forEach { put(it, cats) }
        for (c in 1..3) {
            put("get_vod_streams&category_id=$c", names.mapIndexed { i, n -> """{"name":"$n${if (c > 1) " $c" else ""}","stream_id":"$c$i","stream_icon":"http://img/p$i","rating":"${5 + i % 5}.2","container_extension":"mp4"}""" }.joinToString(",", "[", "]"))
            put("get_series&category_id=$c", names.mapIndexed { i, n -> """{"name":"Série $n $c","series_id":"$c$i","cover":"http://img/p${i + 1}","rating":"7"}""" }.joinToString(",", "[", "]"))
        }
        put("get_live_streams", (1..9).joinToString(",", "[", "]") { """{"name":"Chaîne $it","stream_id":"$it","stream_icon":"","category_id":"${1 + it % 3}"}""" })
        for (t in listOf("movie", "tv")) File(ctx.catalogDir(), "trend_$t.json").writeText(
            names.mapIndexed { i, n -> """{"title":"$n","name":"Série $n 1","release_date":"2026-01-01","first_air_date":"2026-02-01","poster_path":"/p$i","backdrop_path":"/fond$i","overview":"Une géologue traverse seule trois cents kilomètres de dunes pour retrouver son équipe."}""" }.take(5).joinToString(",", "{\"results\":[", "]}"))
        saveTmdbKey(ctx, "test")
        pushRecent(ctx, "vod", Ch("Désert rouge", "http://img/fond1", "", "http://127.0.0.1:1/movie/u/p/11.mp4"), cfg)
        pushRecent(ctx, "series", Ch("Ligne 9 · Saison 2 · E4", "http://img/fond3", "", "http://127.0.0.1:1/series/u/p/77.mp4"), cfg)
        pushRecent(ctx, "live", Ch("Chaîne 1", "", "", "http://127.0.0.1:1/live/u/p/1.ts"), cfg)
        ctx.iptvPrefs().edit().putLong("pct_movie:11@http://127.0.0.1:1", 62L).putLong("pct_series:77@http://127.0.0.1:1", 30L).commit()
        saveTastes(ctx, setOf("t:atlas"), emptySet())
    }

    private fun image(url: String): BitmapDrawable {
        val i = url.takeLastWhile { it.isDigit() }.toIntOrNull() ?: 0
        val wide = url.contains("fond")
        val b = Bitmap.createBitmap(if (wide) 640 else 240, 360, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val cols = intArrayOf(0xFF0F5C6E.toInt(), 0xFFC4512C.toInt(), 0xFF6A3472.toInt(), 0xFF2F3A85.toInt(), 0xFF2C6040.toInt(), 0xFF5A22A0.toInt(), 0xFF8A5A12.toInt(), 0xFF3C5F7D.toInt())
        c.drawColor(cols[i % 8]); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFD9A3.toInt(); c.drawCircle(b.width * .68f, 120f, 56f, p)
        p.color = 0xCC10080C.toInt(); c.drawOval(RectF(-80f, 230f, b.width + 80f, 560f), p)
        return BitmapDrawable(ctx.resources, b)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(name: String, wait: Long = 1500) {
        rule.mainClock.advanceTimeBy(wait); if (wait > 1000) rule.waitForIdle()
        val f = File("build/shots/$name.png"); f.parentFile?.mkdirs()
        rule.onAllNodes(isRoot())[0].captureRoboImage(f)
        // L'image passe par le journal de compilation : seul moyen de la relire sans téléphone
        val b = BitmapFactory.decodeFile(f.path) ?: return
        val out = java.io.ByteArrayOutputStream()
        val s = minOf(1f, 1100f / maxOf(b.width, b.height))
        Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true).compress(Bitmap.CompressFormat.JPEG, 78, out)
        java.util.Base64.getEncoder().encodeToString(out.toByteArray()).chunked(3000).forEachIndexed { i, x -> println("SHOT|$name|$i|$x") }
    }
    private fun waitText(t: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun open() { rule.setContent { NeoTheme { MainScreen(listOf(cfg), 0) {} } }; waitText("Ligne 9") }

    private fun tour(prefix: String) {
        open(); waitText("Tendance"); waitText("Pour vous")
        rule.onAllNodesWithText("Chaîne 1").assertCountEquals(0)          // pas de Live dans l'Accueil
        rule.onAllNodesWithText("Prochains épisodes").assertCountEquals(0)
        shot("$prefix-accueil")
        rule.onNodeWithContentDescription("Films").performClick(); waitText("Comédie"); waitText("Marée haute"); shot("$prefix-films")
        rule.onAllNodesWithText("Marée haute")[0].performClick(); waitText("Regarder"); shot("$prefix-fiche")
        rule.onNodeWithContentDescription("Retour").performClick()
        rule.onNodeWithContentDescription("Live").performClick(); waitText("Chaîne 2"); shot("$prefix-live")
    }

    @Test fun telephone() = tour("tel")
    @Test @Config(sdk = [34], qualifiers = "w960dp-h540dp-land-hdpi") fun television() = tour("tv")

    @Test @Config(sdk = [34], qualifiers = "w844dp-h390dp-land-hdpi") fun telephoneCouche() { open(); shot("couche-accueil") }

    @Test @Config(sdk = [30], qualifiers = "w844dp-h390dp-land-hdpi") fun lecteur() {
        rule.mainClock.autoAdvance = false
        rule.setContent { NeoTheme { PlayerScreen(Ch("Désert rouge", "http://img/p1", "Action", "http://127.0.0.1:1/movie/u/p/11.mp4"), true, cfg, plot = "Une géologue traverse seule trois cents kilomètres de dunes.", urlFor = { Thread.sleep(8000); null }, onBack = {}) } }
        rule.mainClock.advanceTimeBy(600)
        rule.onRoot().performTouchInput { click() }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithContentDescription("Retour").assertExists()
        shot("lecteur", 200)
    }

    @Test fun serie() {
        val eps = (1..4).map { Ch("E$it · Épisode $it", "http://img/fond$it", "Saison 1", "http://127.0.0.1:1/series/u/p/$it.mp4") }
        val d = SeriesData("Ligne 9", "Une rame disparaît entre deux stations.", "8.1", "Policier", "http://img/p3", "2025-01-01", "", listOf("1", "2"), mapOf("1" to eps, "2" to eps))
        rule.setContent { NeoTheme { SeriesScreen(d, favKey(eps[1]), true, {}, { _, _ -> }) {} } }
        waitText("Reprendre E2"); shot("tel-serie")
    }
    @Test fun reglages() {
        rule.setContent { NeoTheme { SourcesScreen(listOf(cfg, cfg.copy(name = "Autre", kind = "stalker", enabled = false)), {}, {}, { _, _ -> }, {}, {}, { _, _ -> }) {} } }
        waitText("Ajouter une playlist"); shot("tel-reglages")
    }
}
