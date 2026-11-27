package dev.akkord.data

import dev.akkord.core.Manga
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir

class StoryAnalysisRepositoryTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `story analysis survives restart and can be cleared by work`() {
        val repository = Repository(Store(directory))
        val manga = Manga(
            id = "local:book",
            sourceId = "local",
            url = "local://book",
            title = "Test Book",
        )
        repository.addManga(manga, emptyList())
        val result = StoryAnalysisCache(
            cacheKey = "cache-1",
            mangaId = manga.id,
            chapterId = "chapter-1",
            contentHash = "hash",
            model = "qwen2.5:3b",
            promptVersion = StoryAnalysisEngine.PROMPT_VERSION,
            summary = "Герой нашёл карту.",
            characters = listOf(StoryCharacter(name = "Лан", role = "Герой")),
        )

        repository.saveStoryAnalysis(result)
        val reloaded = Repository(Store(directory))

        assertEquals(result, reloaded.storyAnalysis("cache-1"))
        reloaded.clearStoryAnalyses(manga.id)
        assertNull(Repository(Store(directory)).storyAnalysis("cache-1"))
    }
}
