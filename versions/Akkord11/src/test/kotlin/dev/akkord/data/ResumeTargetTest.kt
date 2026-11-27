package dev.akkord.data

import dev.akkord.core.Chapter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResumeTargetTest {

    private fun chapter(number: Int, read: Boolean = false, page: Int = 0) = Chapter(
        id = "chapter-$number",
        mangaId = "manga",
        url = "",
        name = "Глава $number",
        number = number.toDouble(),
        read = read,
        lastPageRead = page,
    )

    @Test
    fun partiallyReadChapterIsResumed() {
        val saved = chapter(2, read = false, page = 4)
        val chapters = listOf(chapter(1, read = true), saved, chapter(3))
        assertEquals(saved, resumeTarget(chapters, saved))
    }

    @Test
    fun finishedChapterIsSkippedForNextUnread() {
        val saved = chapter(2, read = true)
        val chapters = listOf(chapter(1, read = true), saved, chapter(3), chapter(4))
        assertEquals("chapter-3", resumeTarget(chapters, saved)?.id)
    }

    @Test
    fun skippedEarlierChapterIsPreferredWhenNothingIsLeftAfterSaved() {
        val saved = chapter(3, read = true)
        val chapters = listOf(chapter(1, read = true), chapter(2, read = false, page = 2), saved)
        assertEquals("chapter-2", resumeTarget(chapters, saved)?.id)
    }

    @Test
    fun allReadFallsBackToSavedChapter() {
        val saved = chapter(2, read = true)
        val chapters = listOf(chapter(1, read = true), saved)
        assertEquals(saved, resumeTarget(chapters, saved))
    }

    @Test
    fun emptyListHasNoTarget() {
        assertNull(resumeTarget(emptyList(), null))
    }
}
