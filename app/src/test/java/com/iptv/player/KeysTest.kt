package com.iptv.player

import org.junit.Assert.*
import org.junit.Test

class KeysTest {
    private val a = Cfg("http://a.tv:8080", "me@x", "p/1", "m3u8")
    private fun ch(url: String?, id: String? = null, name: String = "X", group: String = "", serie: String? = null) =
        Ch(name, "", group, url, seriesId = serie, streamId = id)
    private val live = ch("http://a.tv:8080/live/me%40x/p%2F1/123.m3u8", "123", "TF1")
    private val film = ch("http://a.tv:8080/movie/me%40x/p%2F1/123.mkv", "123", "Heat")

    @Test fun memeNumeroNeSeConfondPas() {
        assertEquals("live:123@http://a.tv:8080", favKey(live))
        assertNotEquals(favKey(live), favKey(film))
        assertNotEquals(favKey(film), favKey(ch("http://b.tv/movie/u/p/123.mkv", "123")))
        assertFalse(favKey(film).contains("me%40x"))
    }
    @Test fun episodesDistincts() {
        assertNotEquals(favKey(ch("stalkerseries://h#1#s1#ep=1", name = "E1")), favKey(ch("stalkerseries://h#1#s2#ep=1", name = "E1")))
        assertNotEquals(favKey(ch("stalkerseries://h#1#s1#ep=1", name = "E1")), favKey(ch("stalkerseries://h#2#s1#ep=1", name = "E1")))
    }
    @Test fun types() {
        assertEquals("live", kindOf(live)); assertEquals("vod", kindOf(film))
        assertEquals("series", kindOf(ch("http://a.tv:8080/series/u/p/9.mp4")))
        assertEquals("series", kindOf(ch(null, serie = "4")))
        assertEquals("vod", kindOf(ch("stalkervod://http://h#3"))); assertEquals("live", kindOf(ch("stalker://http://h#3")))
    }
    @Test fun changementDIdentifiants() {
        val n = a.copy(host = "https://new.tv", user = "u2", pass = "p2")
        assertEquals("https://new.tv/live/u2/p2/123.m3u8", remapUrl(live.url!!, a, n))
        assertEquals(urlKey(remapUrl(live.url!!, a, n)), remapKey(favKey(live), a, n))
        assertEquals("http://b.tv/live/u/p/1.ts", remapUrl("http://b.tv/live/u/p/1.ts", a, n))
        val s = Cfg("http://h/c", "", "", "ts", kind = "stalker"); val s2 = s.copy(host = "http://k/c")
        assertEquals("stalkervod://http://k/c#5", remapKey("stalkervod://http://h/c#5", s, s2))
    }
    @Test fun anciensFavorisRecuperes() {
        assertEquals(setOf(favKey(live)), normalizeFavs(setOf(live.url!!)))
        assertEquals(setOf(favKey(live)), upgradeFavs(setOf("123"), listOf(live)))
        assertEquals(setOf(favKey(film)), upgradeFavs(setOf(favKey(film)), listOf(live)))
    }
    @Test fun anciensGouts() {
        val t = normalizeTastes(setOf("123", "the wire", "t:dune"))
        assertEquals(setOf("t:heat", "t:the wire", "t:dune"), upgradeTastes(t, listOf(film)))
    }
    @Test fun episodeSuivant() {
        val e = (1..2).map { ch("http://a.tv:8080/series/u/p/$it.mp4", name = "E$it · Titre", group = "Saison 1") }
        val f = listOf(ch("http://a.tv:8080/series/u/p/3.mp4", name = "E1 · Titre", group = "Saison 2"))
        val d = SeriesData("S", "", "", "", "", "", "", listOf("1", "2"), mapOf("1" to e, "2" to f))
        assertEquals("Saison 1 · E1", nextEpisode(d, ""))
        assertEquals("Saison 2 · E1", nextEpisode(d, favKey(e[1])))
        assertEquals("", nextEpisode(d, favKey(f[0])))
    }
    @Test fun ordreDesSeries() {
        fun f(n: String, next: String, date: String, seen: Long) = Follow(n, "", n, "", next = next, nextDate = date, seenAt = seen)
        val l = sortFollows(listOf(f("fini", "", "", 9), f("bientot", "", "2027-01-05", 1), f("avoir", "E2", "", 1), f("passe", "", "2020-01-01", 10)), "2027-01-02")
        assertEquals(listOf("avoir", "bientot", "passe", "fini"), l.map { it.name })
    }
    @Test fun nombreDePages() {
        assertEquals(1, pageCount(0, 0)); assertEquals(1, pageCount(14, 14)); assertEquals(2, pageCount(15, 14))
        assertEquals(143, pageCount(2000, 14)); assertEquals(500, pageCount(99999, 14))
    }
    @Test fun lectureDuCache() {
        val f = java.io.File.createTempFile("cache", ".json"); DiskCache.write(f, "[1]")
        f.setLastModified(System.currentTimeMillis() - 10_000)
        val n = DiskCache.stale.get()
        assertEquals("[1]", DiskCache.read(f, Load.FRESH, 60_000)); assertEquals(n, DiskCache.stale.get())
        assertNull(DiskCache.read(f, Load.FRESH, 1_000)); assertNull(DiskCache.read(f, Load.FORCE, 60_000))
        assertEquals("[1]", DiskCache.read(f, Load.DISK, 1_000)); assertEquals(n + 1, DiskCache.stale.get())
        f.delete()
    }
    @Test fun titrePropre() {
        assertEquals("Dune", cleanTitle("FR - Dune (2021) [4K]"))
        assertEquals("Été brûlant", cleanTitle("|FR| Été brûlant 1080p".replace("|FR| ", "FR : ")))
        assertEquals("Ligne 9", cleanTitle("Ligne 9 · Saison 2 · E4"))
        assertEquals("Spider-Man", cleanTitle("Spider-Man"))
    }
}
