package dev.akkord.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import dev.akkord.core.BlockType
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.ReadingMode
import dev.akkord.core.TextBlock
import dev.akkord.audio.AkkordPresenterScoreComposer
import dev.akkord.data.Repository
import dev.akkord.data.Store
import dev.akkord.data.sources.Sources
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Дымовой тест настоящего UI: библиотека → карточка → читалка → партитура.
 *
 * Музыка выключена, чтобы тест не играл звуки; сам синтез проверяется
 * отдельными тестами [dev.akkord.audio.MelodySynthTest].
 */
@OptIn(ExperimentalTestApi::class)
class ReaderUiTest {

    private val oldRoot = Sources.local.root
    private val temp: Path = createTempDirectory("akkord-ui-")
    private val dbDir: Path = createTempDirectory("akkord-ui-db-")

    @AfterTest
    fun cleanup() {
        Sources.local.root = oldRoot
        temp.toFile().deleteRecursively()
        dbDir.toFile().deleteRecursively()
    }

    private fun prepareLibrary(): String {
        val title = "Тихая книга"
        val dir = temp.resolve(title).createDirectories()
        dir.resolve("текст.txt").writeText(
            buildString {
                for (n in 1..2) {
                    appendLine("Глава $n. Проверка интерфейса")
                    appendLine()
                    appendLine("Первый абзац главы $n. Он должен появиться в читалке.")
                    appendLine()
                    appendLine("Второй абзац главы $n. Тоже видимый текст.")
                    appendLine()
                }
            },
            Charsets.UTF_8,
        )
        Sources.local.root = temp
        return title
    }

    @Test
    fun libraryOpensReaderAndScoreEditor() = runComposeUiTest {
        val title = prepareLibrary()
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(vm.repo.settings.copy(musicEnabled = false))
            val manga = kotlinx.coroutines.runBlocking { Sources.local.popular(0) }.first { it.title == title }
            val chapters = kotlinx.coroutines.runBlocking { Sources.local.chapters(manga) }
            vm.repo.addManga(manga, chapters)

            fun shoot(name: String) {
                val dir = Paths.get("build", "screenshots")
                Files.createDirectories(dir)
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", dir.resolve(name).toFile())
            }

            fun shootTop(name: String) {
                val dir = Paths.get("build", "screenshots")
                Files.createDirectories(dir)
                val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
                ImageIO.write(
                    onAllNodes(isRoot())[roots.lastIndex].captureToImage().toAwtImage(),
                    "png",
                    dir.resolve(name).toFile(),
                )
            }

            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            shoot("library.png")

            onNodeWithTag("library-card-${manga.id}").assertExists().performClick()
            waitForIdle()
            onNodeWithText("Читать").assertExists().performClick()
            if (vm.pendingTitleReading.value != null) vm.confirmTitleReadingMode(TitleReadingMode.AI_SILENT)

            waitUntil(timeoutMillis = 10_000) { vm.reader.value != null }
            waitForIdle()

            onNodeWithText("Первый абзац главы 1. Он должен появиться в читалке.").assertExists()
            shoot("reader.png")
            onNodeWithText("Akkord").performClick()
            waitForIdle()
            assertTrue(vm.reader.value?.score?.analysisEngine == AkkordPresenterScoreComposer.ENGINE)
            shoot("presenter.png")
            onNodeWithText("ИИ: включён").performClick()
            waitForIdle()
            onNodeWithText("Выбор чтения").assertExists()
            shootTop("reading-mode.png")
            onAllNodesWithText("Обычное чтение").onFirst().performClick()
            onNodeWithText("Применить").performClick()
            waitForIdle()
            onNodeWithText("ИИ: обычное чтение").assertExists()
            onNodeWithText("Помощник").performClick()
            waitForIdle()
            onNodeWithText("Спросить по прочитанному").assertExists()
            shootTop("assistant.png")
            onNodeWithText("ИИ").performClick()
            waitForIdle()
            onNodeWithText("Выбор ИИ").assertExists()
            shootTop("ai-choice.png")
            onAllNodesWithText("Закрыть").onLast().performClick()
            waitForIdle()
            onNodeWithText("Готово").performClick()
            waitForIdle()
            onNodeWithText("Главы").performClick()
            waitForIdle()
            onNodeWithText("Номер или название главы").assertExists()
            shootTop("chapters.png")
            onNodeWithText("Закрыть").performClick()
            waitForIdle()
            onNodeWithText("Клавиши").performClick()
            waitForIdle()
            onNodeWithText("Клавиши читалки").assertExists()
            onNodeWithText("Готово").performClick()
            waitForIdle()
            onNodeWithText("Партитура").assertExists().performClick()
            waitForIdle()
            onNodeWithText("Партитура главы").assertExists()
            shoot("score.png")
            onNodeWithText("Сохранить").performClick()
            waitForIdle()

            onNodeWithTag("reader-back").performClick()
            waitForIdle()
            assertTrue(vm.reader.value == null, "читалка не закрылась")
            onNodeWithTag("library-card-${manga.id}").assertExists()
        } finally {
            vm.close()
        }
    }

    /** Длинный список глав должен прокручиваться вместе с карточкой тайтла. */
    @Test
    fun manyChaptersCanBeScrolled() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            Sources.local.root = temp
            val chapterDir = temp.resolve("empty-chapters").createDirectories()
            val manga = Manga(
                id = "local:many-chapters",
                sourceId = "local",
                url = chapterDir.toString(),
                title = "Книга с сорока главами",
                kind = ContentKind.MANGA,
            )
            val chapters = (1..40).map { number ->
                Chapter(
                    id = "local:many-chapters:$number",
                    mangaId = manga.id,
                    url = "",
                    name = "Глава $number",
                )
            }
            vm.repo.addManga(manga, chapters)

            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            onNodeWithTag("library-card-${manga.id}").assertExists().performClick()
            waitUntil(timeoutMillis = 5000) { vm.chapters.value.size == 40 }
            waitForIdle()

            onNodeWithTag("manga-detail-list")
                .performScrollToNode(hasText("Глава 40", substring = false))
            waitForIdle()
            onNodeWithText("Глава 40").assertExists()
        } finally {
            vm.close()
        }
    }

    /** Карточка открывается сразу на последней прочитанной главе. */
    @Test
    fun detailScrollsToLastReadChapter() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            Sources.local.root = temp
            val manga = Manga(
                id = "local:auto-scroll",
                sourceId = "local",
                url = temp.resolve("empty-auto-scroll").createDirectories().toString(),
                title = "Книга с автопрокруткой",
                kind = ContentKind.MANGA,
            )
            val chapters = (1..40).map { number ->
                Chapter(
                    id = "local:auto-scroll:$number",
                    mangaId = manga.id,
                    url = "",
                    name = "Глава $number",
                )
            }
            vm.repo.addManga(manga, chapters)
            vm.repo.recordHistory(manga.id, chapters[29].id, 0)

            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            // Тайтл есть и в блоке «продолжить», и в сетке библиотеки.
            // Открываем именно карточку из сетки по тегу.
            onNodeWithTag("library-card-${manga.id}").performClick()
            waitUntil(timeoutMillis = 5000) { vm.chapters.value.size == 40 }
            waitForIdle()

            // Без автопрокрутки LazyColumn не создал бы узел далёкой главы.
            onNodeWithText("Глава 30").assertExists()
            onNodeWithText("Глава 1").assertDoesNotExist()
        } finally {
            vm.close()
        }
    }

    /** Карточка манги: личный статус и режим листания, как в Senkuro. */
    @Test
    fun mangaDetailShowsStatusesAndReadingModes() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            val manga = Manga(
                id = "local:demo-manga",
                sourceId = "local",
                url = "",
                title = "Демонстрационная манхва",
                kind = ContentKind.MANGA,
                genres = listOf("Манхва", "Экшен"),
            )
            vm.repo.addManga(
                manga,
                listOf(Chapter(id = "local:demo-manga:1", mangaId = manga.id, url = "", name = "Глава 1")),
            )

            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            onNodeWithTag("library-card-${manga.id}").assertExists().performClick()
            waitForIdle()

            onNodeWithText("Статус чтения").assertExists()
            onNodeWithText("Режим чтения").assertExists()
            onNodeWithText("Читаю").assertExists().performClick()
            waitForIdle()
            assertEquals(LibraryStatus.READING, vm.repo.manga(manga.id)?.libraryStatus)

            onNodeWithText("Телефонный · лента").assertExists().performClick()
            waitForIdle()
            assertEquals(ReadingMode.WEBTOON, vm.repo.manga(manga.id)?.readingMode)
            onNodeWithText("Читать").assertExists()

            val dir = Paths.get("build", "screenshots")
            Files.createDirectories(dir)
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", dir.resolve("detail.png").toFile())
        } finally {
            vm.close()
        }
    }
    /** Из поиска читалка должна возвращать в поиск, а не в библиотеку. */
    @Test
    fun closingReaderReturnsToSearchOrigin() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(vm.repo.settings.copy(musicEnabled = false, aiEnabled = false))
            val manga = Manga(
                id = "local:reader-return-search",
                sourceId = "local",
                url = "",
                title = "Тайтл из поиска",
                kind = ContentKind.BOOK,
            )
            val chapter = Chapter(
                id = "local:reader-return-search:1",
                mangaId = manga.id,
                url = "",
                name = "Глава 1",
            )
            vm.repo.addManga(manga, listOf(chapter))
            vm.repo.saveOfflinePayload(
                chapter.id,
                ChapterPayload(
                    kind = ContentKind.BOOK,
                    blocks = listOf(TextBlock(BlockType.PARAGRAPH, "Текст главы")),
                ),
            )

            setContent { App(vm) }
            vm.openGlobalSearch()
            waitForIdle()
            vm.openManga(manga)
            waitForIdle()
            vm.openChapter(manga, chapter)
            if (vm.pendingTitleReading.value != null) vm.confirmTitleReadingMode(TitleReadingMode.AI_SILENT)
            waitUntil(timeoutMillis = 5000) { vm.reader.value != null }
            waitForIdle()

            onNodeWithTag("reader-back").performClick()
            waitForIdle()
            assertTrue(vm.reader.value == null, "читалка не закрылась")
            assertEquals(Screen.GlobalSearch, vm.screen.value)
        } finally {
            vm.close()
        }
    }

    @Test
    fun readerCanSaveAndReopenBookmarkAtSavedPosition() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(vm.repo.settings.copy(musicEnabled = false, aiEnabled = false))
            val manga = Manga(
                id = "local:reader-bookmark",
                sourceId = "local",
                url = "",
                title = "Тайтл с закладкой",
                kind = ContentKind.BOOK,
            )
            val chapter = Chapter(
                id = "local:reader-bookmark:1",
                mangaId = manga.id,
                url = "",
                name = "Глава с закладкой",
            )
            vm.repo.addManga(manga, listOf(chapter))
            vm.repo.saveOfflinePayload(
                chapter.id,
                ChapterPayload(
                    kind = ContentKind.BOOK,
                    blocks = (1..12).map { TextBlock(BlockType.PARAGRAPH, "Абзац $it") },
                ),
            )

            setContent { App(vm) }
            vm.openChapter(manga, chapter)
            if (vm.pendingTitleReading.value != null) vm.confirmTitleReadingMode(TitleReadingMode.AI_SILENT)
            waitUntil(timeoutMillis = 5000) { vm.reader.value != null }
            waitForIdle()

            vm.onPosition(7)
            waitForIdle()
            onNodeWithText("☆ Закладка").performClick()
            waitForIdle()
            assertTrue(vm.repo.chapter(chapter.id)?.bookmark == true)
            assertEquals(7, vm.repo.chapter(chapter.id)?.bookmarkPage)

            onNodeWithTag("reader-back").performClick()
            waitForIdle()
            onNodeWithText("Закладки").performClick()
            waitForIdle()
            onAllNodesWithText("Тайтл с закладкой").onFirst().assertExists()
            onNodeWithText("Глава с закладкой · позиция 8").assertExists()

            onNodeWithText("Открыть →").performClick()
            waitUntil(timeoutMillis = 5000) { vm.reader.value?.chapter?.id == chapter.id }
            assertEquals(7, vm.readerPosition.value)
        } finally {
            vm.close()
        }
    }

}

