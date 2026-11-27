package dev.akkord.ui

import dev.akkord.core.Chapter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChapterFallbackMatchingTest {
    @Test
    fun legacyChapterCanOmitSourceId() {
        val chapter = Chapter(id = "manga:1/1", mangaId = "manga:1", url = "1", name = "Chapter 1")
        assertNull(chapter.sourceId)
    }
}
