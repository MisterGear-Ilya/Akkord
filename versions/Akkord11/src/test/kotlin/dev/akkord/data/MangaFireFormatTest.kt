package dev.akkord.data

import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.MangaFireSource
import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals

class MangaFireFormatTest {
    @Test
    fun detectsAllThreeMangaFireCategories() {
        val html = """
            <div class="unit"><a href="/manga/one-piece"><img alt="One Piece"></a><span>Manga</span></div>
            <div class="unit"><a href="/manga/solo-leveling"><img alt="Solo Leveling"></a><span>Manhwa</span></div>
            <div class="unit"><a href="/manga/magic-emperor"><img alt="Magic Emperor"></a><span>Manhua</span></div>
        """.trimIndent()
        val results = MangaFireSource().parseMangaList(Jsoup.parse(html, "https://mangafire.cc"))

        assertEquals(3, results.size)
        assertEquals(MangaFormat.MANGA, results[0].format)
        assertEquals(MangaFormat.MANHWA, results[1].format)
        assertEquals(MangaFormat.MANHUA, results[2].format)
    }
}
