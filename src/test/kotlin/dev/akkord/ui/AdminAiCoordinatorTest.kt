package dev.akkord.ui

import dev.akkord.audio.AiRuntime
import dev.akkord.audio.OpenCodeCliClient
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.AiBackend
import dev.akkord.data.Repository
import dev.akkord.data.Store
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Живая проверка админского сценария «манхва → книга». Использует текущий
 * OpenCode CLI как OCR-движок; если CLI не установлен, тест пропускается.
 */
class AdminAiCoordinatorTest {

    @Test
    fun convertsManhwaChapterIntoTextBookAndAddsItToLibrary() = runBlocking {
        assumeTrue(OpenCodeCliClient.isAvailable(AiRuntime.openCodeCliPath), "OpenCode CLI не установлен")
        val temp = createTempDirectory("akkord-admin-ai-")
        val previousRoot = Sources.local.root
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var coordinator: AdminAiCoordinator? = null
        try {
            Sources.local.root = temp.resolve("library")
            val repo = Repository(Store(temp.resolve("data")))
            val image = temp.resolve("page.png").toFile()
            val bitmap = BufferedImage(900, 420, BufferedImage.TYPE_INT_RGB)
            val g = bitmap.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.color = Color.WHITE
            g.fillRect(0, 0, bitmap.width, bitmap.height)
            g.color = Color.BLACK
            g.font = Font("Segoe UI", Font.BOLD, 78)
            g.drawString("AKKORD OCR TEST 123", 60, 240)
            g.dispose()
            ImageIO.write(bitmap, "png", image)
            bitmap.flush()

            val manga = Manga(
                id = "test:manhwa",
                sourceId = "test",
                url = "manhwa",
                title = "Тестовая манхва",
                kind = ContentKind.MANGA,
                format = MangaFormat.MANHWA,
            )
            val chapter = Chapter(
                id = "${manga.id}/1",
                mangaId = manga.id,
                url = "1",
                name = "Глава 1",
                number = 1.0,
            )
            repo.addManga(manga, listOf(chapter))
            repo.saveOfflinePayload(
                chapter.id,
                ChapterPayload(ContentKind.MANGA, images = listOf(image.absolutePath)),
            )
            AiRuntime.backend = AiBackend.OPENCODE_CLI

            val lab = AdminAiCoordinator(repo, scope) {}
            coordinator = lab
            lab.select(manga.id)
            lab.startTest()
            val finished = withTimeout(180_000) {
                lab.state.filter { !it.busy && (it.result != null || it.error != null) }.first()
            }
            val result = finished.result
            if (result == null) {
                throw AssertionError("AI-тест не дал результата: ${finished.error}; ${finished.logs.takeLast(4)}")
            }
            assertTrue(result.text.contains("AKKORD", ignoreCase = true), result.text.take(300))
            assertEquals(1, result.chaptersWithText)
            assertEquals(1, result.recognizedPages)
            assertTrue(result.text.contains("Глава 1"))

            lab.saveToLibrary()
            val saved = withTimeout(60_000) {
                lab.state.filter { it.result?.addedToLibrary == true }.first()
            }
            val created = saved.result?.createdManga
            assertNotNull(created)
            assertTrue(repo.inLibrary(created.id))
            assertTrue(repo.chaptersOf(created.id).isNotEmpty())
            assertTrue(repo.chaptersOf(created.id).first().name.contains("Глава", ignoreCase = true))
        } finally {
            coordinator?.close()
            Sources.local.root = previousRoot
            scope.cancel()
            temp.toFile().deleteRecursively()
        }
    }
}
