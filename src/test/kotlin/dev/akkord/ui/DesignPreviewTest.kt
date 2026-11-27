package dev.akkord.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Size
import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.data.Repository
import dev.akkord.data.Store
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * Визуальный прогон на синтетической библиотеке.
 *
 * Не проверяет пиксели (иначе тест был бы хрупким к шрифтам), но собирает
 * реальные экраны с обложками, прогрессом и карточками в `build/design-preview`.
 * Это удобный способ посмотреть дизайн целиком без сети и без личных данных.
 */
@OptIn(ExperimentalTestApi::class)
class DesignPreviewTest {

    private val dbDir: Path = createTempDirectory("akkord-design-db-")
    private val mediaDir: Path = createTempDirectory("akkord-design-media-")

    @AfterTest
    fun cleanup() {
        dbDir.toFile().deleteRecursively()
        mediaDir.toFile().deleteRecursively()
    }

    @Test
    fun rendersEditorialScreensWithLocalCovers() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(
                vm.repo.settings.copy(
                    appearancePreset = "SAKURA",
                    accentPreset = "SAKURA",
                    musicEnabled = false,
                    compactSidebar = false,
                ),
            )
            seed(vm)
            setContent { App(vm) }
            waitForIdle()

            val dir = Paths.get("build", "design-preview")
            Files.createDirectories(dir)
            fun shoot(name: String, topmost: Boolean = false) {
                val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
                val node = onAllNodes(isRoot())[if (topmost) roots.lastIndex else 0]
                ImageIO.write(node.captureToImage().toAwtImage(), "png", dir.resolve(name).toFile())
            }

            shoot("01-home.png")
            onNodeWithText("Ctrl K").performClick()
            waitForIdle()
            shoot("02-command-palette.png", topmost = true)
            onNodeWithText("Закрыть").performClick()
            waitForIdle()

            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            Thread.sleep(500)
            waitForIdle()
            shoot("03-library-grid.png")
            vm.setSettings(vm.repo.settings.copy(libraryColumns = 6))
            waitForIdle()
            Thread.sleep(250)
            waitForIdle()
            shoot("03b-library-6.png")
            vm.setSettings(vm.repo.settings.copy(libraryColumns = 10))
            waitForIdle()
            Thread.sleep(250)
            waitForIdle()
            shoot("03c-library-10.png")
            vm.setSettings(vm.repo.settings.copy(libraryColumns = 0, libraryContinueVisible = false))
            waitForIdle()
            Thread.sleep(250)
            waitForIdle()
            shoot("03d-library-no-continue.png")
            vm.setSettings(vm.repo.settings.copy(libraryColumns = 0, libraryContinueVisible = true))
            waitForIdle()
            onNodeWithTag("library-grid").performScrollToIndex(6)
            waitForIdle()
            Thread.sleep(200)
            waitForIdle()
            shoot("03e-library-scrolled.png")
            onNodeWithTag("library-grid").performScrollToIndex(0)
            waitForIdle()

            onNodeWithText("Главная").performClick()
            waitForIdle()
            Thread.sleep(500)
            waitForIdle()
            shoot("04-home-with-library.png")
            onNodeWithText("Продолжить").performClick()
            waitForIdle()
            onNodeWithText("Выбор чтения").assertExists()
            onNodeWithText("Обычное чтение").assertExists()
            onNodeWithText("С ИИ").assertExists()
            shoot("15-reading-choice.png", topmost = true)
            onNodeWithText("Отмена").performClick()
            waitForIdle()
            onNodeWithText("История чтения").performClick()
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()
            shoot("10-history.png")
            onNodeWithText("Закладки").performClick()
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()
            shoot("11-bookmarks.png")
            onNodeWithText("Новинки").performClick()
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()
            shoot("12-new-chapters.png")
            vm.go(Screen.Library)
            waitForIdle()
            onNodeWithTag("library-card-preview:0").performClick()
            waitUntil(timeoutMillis = 5000) { vm.chapters.value.isNotEmpty() }
            waitForIdle()
            onNodeWithTag("manga-detail-list").performScrollToIndex(0)
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()
            shoot("13-detail.png")
            onNodeWithTag("manga-detail-list").performScrollToIndex(8)
            waitForIdle()
            Thread.sleep(200)
            waitForIdle()
            shoot("14-chapters.png")
        } finally {
            vm.close()
        }
    }

    @Test
    fun rendersSearchFiltersWithMultiSelect() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(
                vm.repo.settings.copy(
                    appearancePreset = "SAKURA",
                    accentPreset = "SAKURA",
                    musicEnabled = false,
                    compactSidebar = false,
                ),
            )
            seed(vm)
            setContent { App(vm) }
            waitForIdle()
            vm.openGlobalSearch()
            waitForIdle()
            onNodeWithText("Фильтры +").performClick()
            waitForIdle()
            onNodeWithText("Манга и комиксы").performClick()
            onNodeWithText("Книги").performClick()
            waitForIdle()
            val dir = Paths.get("build", "design-preview")
            Files.createDirectories(dir)
            val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
            ImageIO.write(
                onAllNodes(isRoot())[roots.lastIndex].captureToImage().toAwtImage(),
                "png",
                dir.resolve("16-search-multi-filter.png").toFile(),
            )
            onNodeWithText("Манга и комиксы").assertExists()
            onNodeWithText("Книги").assertExists()
        } finally {
            vm.close()
        }
    }

    @Test
    fun rendersGraphiteSkyHome() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(
                vm.repo.settings.copy(
                    appearancePreset = "GRAPHITE",
                    accentPreset = "SKY",
                    musicEnabled = false,
                    compactSidebar = false,
                ),
            )
            seed(vm)
            setContent { App(vm) }
            waitForIdle()
            val dir = Paths.get("build", "design-preview")
            Files.createDirectories(dir)
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", dir.resolve("17-graphite-home.png").toFile())
        } finally {
            vm.close()
        }
    }

    @Test
    fun rendersMobileShellAtPhoneWidth() = runSkikoComposeUiTest(size = Size(430f, 900f)) {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(
                vm.repo.settings.copy(
                    appearancePreset = "SAKURA",
                    accentPreset = "SAKURA",
                    musicEnabled = false,
                    compactSidebar = false,
                ),
            )
            seed(vm)
            setContent { App(vm) }
            waitForIdle()
            Thread.sleep(400)
            waitForIdle()

            val dir = Paths.get("build", "design-preview")
            Files.createDirectories(dir)
            fun shoot(name: String) {
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", dir.resolve(name).toFile())
            }

            shoot("05-mobile-home.png")
            onNodeWithText("Библиотека").performClick()
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()
            shoot("06-mobile-library.png")
            onNodeWithText("Настройки").performClick()
            waitForIdle()
            shoot("07-mobile-settings.png")
            onAllNodesWithText("Источники").onLast().performClick()
            waitForIdle()
            shoot("08-mobile-sources.png")
            vm.go(Screen.History)
            waitForIdle()
            shoot("10-mobile-history.png")
            vm.go(Screen.Bookmarks)
            waitForIdle()
            shoot("11-mobile-bookmarks.png")
            vm.go(Screen.NewChapters)
            waitForIdle()
            shoot("12-mobile-new-chapters.png")
            onNodeWithText("Библиотека").performClick()
            waitForIdle()
            onNodeWithTag("library-card-preview:0").performClick()
            waitUntil(timeoutMillis = 5000) { vm.chapters.value.isNotEmpty() }
            waitForIdle()
            onNodeWithTag("manga-detail-list").performScrollToIndex(0)
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()
            shoot("13-mobile-detail.png")
            onNodeWithTag("manga-detail-list").performScrollToIndex(8)
            waitForIdle()
            shoot("14-mobile-chapters.png")
            vm.openGlobalSearch()
            waitForIdle()
            shoot("09-mobile-search.png")
        } finally {
            vm.close()
        }
    }

    private fun seed(vm: AppViewModel) {
        val palette = listOf(
            Triple("Лунный сад", "Тихие истории", Color(0x3E4E6B) to Color(0xB79BD8)),
            Triple("Пепел и янтарь", "Фэнтези", Color(0x5E3B2E) to Color(0xE0B57A)),
            Triple("Северный трамвай", "Современная проза", Color(0x244A52) to Color(0x8CC7B8)),
            Triple("Дом на краю карты", "Приключения", Color(0x3A2F55) to Color(0xC0A9E9)),
            Triple("Письма без адреса", "Романтика", Color(0x5C3346) to Color(0xD8A2B5)),
            Triple("Хроники медленного света", "Манхва", Color(0x2C3C58) to Color(0x96B9DA)),
        )
        val covers = palette.mapIndexed { index, (title, genre, colors) ->
            val file = mediaDir.resolve("cover-$index.png")
            drawCover(file, title, genre, colors.first, colors.second)
            file
        }
        repeat(6) { index ->
            val (title, genre, _) = palette[index]
            val manga = Manga(
                id = "preview:$index",
                sourceId = "local",
                url = "preview/$index",
                title = title,
                author = listOf("И. Ветров", "А. Мори", "К. Соль", "Н. Рейн", "М. Ларс", "С. Ким")[index],
                description = "Синтетическое произведение для проверки дизайна. ${genre}.",
                genres = listOf(genre, "Драма"),
                status = MangaStatus.ONGOING,
                kind = if (index == 2 || index == 4) ContentKind.BOOK else ContentKind.MANGA,
                format = when (index) {
                    2 -> MangaFormat.NOVEL
                    4 -> MangaFormat.BOOK
                    5 -> MangaFormat.MANHWA
                    else -> MangaFormat.MANGA
                },
                coverFile = covers[index].toString(),
                libraryStatus = when (index) {
                    0 -> LibraryStatus.READING
                    1 -> LibraryStatus.PLANNED
                    2 -> LibraryStatus.COMPLETED
                    else -> LibraryStatus.NONE
                },
                tracked = index == 0,
                newChapterIds = if (index == 0) listOf("preview:0:ch7") else emptyList(),
                addedAt = System.currentTimeMillis() - index * 86_400_000L,
            )
            val chapters = (1..12).map { number ->
                Chapter(
                    id = "${manga.id}:ch$number",
                    mangaId = manga.id,
                    url = "chapter/$number",
                    name = "Глава $number. ${listOf("Тишина", "Ветер", "Письмо", "Сад", "Свет", "Дверь", "Река", "Сон")[number % 8]}",
                    number = number.toDouble(),
                    read = number <= 5,
                    lastPageRead = if (number == 6) 14 else if (number <= 5) 40 else 0,
                    pageCount = 40,
                )
            }
            vm.repo.addManga(manga, chapters)
            if (index < 4) {
                vm.repo.recordHistory(manga.id, chapters[5].id, 14)
            }
            if (index < 2) {
                vm.repo.setBookmark(
                    chapters[5].id,
                    true,
                    14,
                    if (index == 0) "Вернуться к сцене в лунном саду" else "Здесь меняется тон повествования",
                )
            }
        }
    }

    private fun drawCover(path: Path, title: String, genre: String, from: Color, to: Color) {
        val width = 420
        val height = 610
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, from, width.toFloat(), height.toFloat(), to)
        g.fillRect(0, 0, width, height)
        g.color = Color(0, 0, 0, 60)
        g.fillOval(-120, height / 2, width + 240, width + 240)
        g.color = Color(255, 255, 255, 42)
        g.fillOval(width / 3, -120, width, width)
        g.color = Color.WHITE
        g.font = Font("Georgia", Font.BOLD, 44)
        var y = 130
        title.split(' ').chunked(2).forEach { words ->
            g.drawString(words.joinToString(" "), 44, y)
            y += 56
        }
        g.font = Font("SansSerif", Font.PLAIN, 20)
        g.color = Color(255, 255, 255, 190)
        g.drawString(genre.uppercase(), 44, height - 64)
        g.color = Color(255, 255, 255, 120)
        g.drawLine(44, height - 92, width - 44, height - 92)
        g.dispose()
        ImageIO.write(image, "png", path.toFile())
    }
}


