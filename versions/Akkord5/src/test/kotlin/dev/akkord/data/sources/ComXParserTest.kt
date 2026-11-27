package dev.akkord.data.sources

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComXParserTest {

    @Test
    fun `catalog finds title links without legacy card classes`() {
        val html = """
            <html><body>
              <div class="catalog-item">
                <a href="/12749-pick-me-up-infinite-gacha.html">
                  <img src="/covers/12749.jpg" alt="Pick Me Up">
                  <span>Pick Me Up / Выбери меня</span>
                </a>
              </div>
            </body></html>
        """.trimIndent()

        val items = ComXParser.catalog(html, "https://com-x.life", "com-x-direct")

        assertEquals(1, items.size)
        assertEquals("com-x-direct:12749", items.single().id)
        assertEquals("Выбери меня", items.single().title)
        assertEquals("https://com-x.life/covers/12749.jpg", items.single().coverUrl)
    }


    @Test
    fun `catalog does not truncate more than ten title cards`() {
        val cards = (1..15).joinToString("\n") { index ->
            """<div class="catalog-item"><a href="/$index-title-$index.html"><img src="/covers/$index.jpg" alt="Title $index"></a></div>"""
        }
        val html = "<html><body>$cards</body></html>"

        val items = ComXParser.catalog(html, "https://com-x.life", "com-x-direct")

        assertEquals(15, items.size)
    }

    @Test
    fun `chapters use html links when inline data is absent`() {
        val manga = Manga(
            id = "com-x-direct:12749",
            sourceId = "com-x-direct",
            url = "https://com-x.life/12749-pick-me-up.html",
            title = "Выбери меня",
        )
        val html = """
            <html><body>
              <a href="/reader/12749/501">Глава 1. Начало</a>
              <a href="/reader/12749/502">Глава 2. Продолжение</a>
            </body></html>
        """.trimIndent()

        val chapters = ComXParser.chapters(html, manga)

        assertEquals(2, chapters.size)
        assertEquals("/reader/12749/501", chapters.first().url)
        assertEquals(1.0, chapters.first().number)
        assertEquals(manga.id, chapters.first().mangaId)
    }

    @Test
    fun `pages use reader images when inline data is absent`() {
        val html = """
            <html><body><div class="reader">
              <img data-src="https://img.com-x.life/comix/001.jpg">
              <img data-src="https://img.com-x.life/comix/002.jpg">
            </div></body></html>
        """.trimIndent()

        val payload = ComXParser.pages(html)

        assertEquals(ContentKind.MANGA, payload.kind)
        assertEquals(2, payload.images.size)
        assertTrue(payload.images.first().endsWith("001.jpg"))
    }
}
