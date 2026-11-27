package dev.akkord.data.sources

import dev.akkord.core.MangaFormat
import kotlin.test.Test
import kotlin.test.assertEquals

class ComXSourceFormatTest {
    @Test
    fun `catalog extracts manga format from card category`() {
        val html = """
            <html><body>
              <article class="readed">
                <div class="genres"><a href="/genre/manhwa/">Манхва</a></div>
                <a href="/123-sample-title.html"><img src="/cover.jpg" alt="Sample"></a>
                <h2><a href="/123-sample-title.html">Sample title</a></h2>
              </article>
            </body></html>
        """.trimIndent()

        val manga = ComXParser.catalog(html, ComXSource.BASE_URL, ComXSource.DIRECT_ID).single()

        assertEquals(MangaFormat.MANHWA, manga.format)
    }
    @Test
    fun genericMangaCategoryRemainsUnknownForOtherAsianFormats() {
        val html = """
            <html><body>
              <article class="readed">
                <div class="genres"><a href="/genre/manga/">Manga</a></div>
                <a href="/124-generic-title.html"><img src="/cover.jpg" alt="Generic"></a>
                <h2><a href="/124-generic-title.html">Generic title</a></h2>
              </article>
            </body></html>
        """.trimIndent()

        val manga = ComXParser.catalog(html, ComXSource.BASE_URL, ComXSource.DIRECT_ID).single()
        assertEquals(MangaFormat.UNKNOWN, manga.format)
    }

    @Test
    fun `format category route assigns the known category to sparse cards`() {
        val html = """
            <html><body>
              <div class="catalog-item">
                <a href="/34273-stat-zlodejkoj.html"><img src="/cover.jpg" alt="Стать злодейкой"></a>
                <h3><a href="/34273-stat-zlodejkoj.html">Стать злодейкой</a></h3>
              </div>
            </body></html>
        """.trimIndent()

        val manga = ComXParser.catalogForFormat(
            html,
            ComXSource.BASE_URL,
            ComXSource.DIRECT_ID,
            MangaFormat.MANHUA,
        ).single()

        assertEquals(MangaFormat.MANHUA, manga.format)
        assertEquals("Стать злодейкой", manga.title)
    }

    @Test
    fun `Com-X maps only its real format categories`() {
        assertEquals(3, ComXParser.categoryIdForFormat(MangaFormat.MANGA))
        assertEquals(44, ComXParser.categoryIdForFormat(MangaFormat.MANHWA))
        assertEquals(45, ComXParser.categoryIdForFormat(MangaFormat.MANHUA))
        assertEquals(18, ComXParser.categoryIdForFormat(MangaFormat.COMIC))
        assertEquals(null, ComXParser.categoryIdForFormat(MangaFormat.WEBTOON))
    }

    @Test
    fun `image link is not parsed as a separate card before title metadata`() {
        val html = """
            <html><body>
              <div class="catalog-item">
                <a href="/125-sample-manhwa.html"><img src="/cover.jpg" alt="Sample"></a>
                <div class="genres"><a href="/genre/manhwa/">Манхва</a></div>
                <h3><a href="/125-sample-manhwa.html">Sample manhwa</a></h3>
              </div>
            </body></html>
        """.trimIndent()

        val manga = ComXParser.catalog(html, ComXSource.BASE_URL, ComXSource.DIRECT_ID).single()

        assertEquals("Sample manhwa", manga.title)
        assertEquals(MangaFormat.MANHWA, manga.format)
        assertEquals(listOf("Манхва"), manga.genres)
    }

    @Test
    fun `Com-X uses numeric categories exposed by the current catalog`() {
        assertEquals("/ComicList/p.cat=3/", ComXParser.catalogPathForFormat(MangaFormat.MANGA))
        assertEquals("/ComicList/p.cat=44/", ComXParser.catalogPathForFormat(MangaFormat.MANHWA))
        assertEquals("/ComicList/p.cat=45/", ComXParser.catalogPathForFormat(MangaFormat.MANHUA))
        assertEquals("/ComicList/p.cat=18/", ComXParser.catalogPathForFormat(MangaFormat.COMIC))
    }

}
