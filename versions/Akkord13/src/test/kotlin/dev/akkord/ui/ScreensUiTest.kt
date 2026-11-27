package dev.akkord.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runComposeUiTest
import dev.akkord.data.Repository
import dev.akkord.data.Store
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test

/** Проверяет, что остальные экраны собираются и переключаются без сети. */
@OptIn(ExperimentalTestApi::class)
class ScreensUiTest {

    private val dbDir: Path = createTempDirectory("akkord-screens-db-")

    @AfterTest
    fun cleanup() {
        dbDir.toFile().deleteRecursively()
    }

    @Test
    fun navigationBetweenScreensWorks() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            fun shoot(name: String) {
                val dir = Paths.get("build", "screenshots")
                Files.createDirectories(dir)
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", dir.resolve(name).toFile())
            }

            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Твоя история начинается здесь").assertExists()
            onNodeWithText("Твой саундтрек ждёт").assertExists()
            shoot("home-cinema.png")

            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            onNodeWithText("Пока пусто").assertExists()
            shoot("library-empty.png")

            onNodeWithText("Источники").performClick()
            waitForIdle()
            onNode(hasScrollToNodeAction()).performScrollToNode(hasText("MangaDex"))
            onNodeWithText("MangaDex").assertExists()
            onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Project Gutenberg"))
            onNodeWithText("Project Gutenberg").assertExists()
            onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Локальная библиотека"))
            onNodeWithText("Локальная библиотека").assertExists()
            shoot("sources.png")

            onNodeWithText("История чтения").performClick()
            waitForIdle()
            onNodeWithText("Пока ничего не читали").assertExists()

            onNodeWithText("Настройки").performClick()
            waitForIdle()
            onNodeWithText("Локальная библиотека").assertExists()
            onNodeWithText("Громкость").assertExists()
            onNodeWithText("Категории").assertExists()
            onNodeWithText("Оформление").assertExists()
            onNodeWithText("AMOLED").assertExists()
            onNodeWithText("Уменьшить анимации").assertExists()
            onNodeWithText("Сбросить оформление").assertExists()
            shoot("settings.png")
        } finally {
            vm.close()
        }
    }
    @Test
    fun commandPaletteOpensFromTopBar() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            setContent { App(vm) }
            waitForIdle()

            onNodeWithText("Ctrl K").performClick()
            waitForIdle()

            onNodeWithText("Командная палитра").assertExists()
            onNodeWithText("Поиск по каталогам").assertExists()
            onNodeWithText("Продолжить чтение").assertExists()
        } finally {
            vm.close()
        }
    }

}
