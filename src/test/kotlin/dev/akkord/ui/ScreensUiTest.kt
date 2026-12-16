package dev.akkord.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
            onNodeWithText("Библиотека пуста").assertExists()
            onNodeWithText("Локальная папка").assertExists()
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
            onNodeWithText("Обложек в строке").assertExists()
            onAllNodesWithText("Авто").onFirst().assertExists()
            onNodeWithText("Уменьшить анимации").assertExists()
            onNodeWithText("Сбросить оформление").assertExists()
            onNodeWithText("Хранилище").assertExists()
            onNodeWithText("Аудио:", substring = true).assertExists()
            shoot("settings.png")
        } finally {
            vm.close()
        }
    }
    @Test
    fun accountDemoLoginShowsPrivileges() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            setContent { App(vm) }
            waitForIdle()

            fun shoot(name: String) {
                val dir = Paths.get("build", "screenshots")
                Files.createDirectories(dir)
                val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
                ImageIO.write(
                    onAllNodes(isRoot())[roots.lastIndex].captureToImage().toAwtImage(),
                    "png",
                    dir.resolve(name).toFile(),
                )
            }

            onNodeWithTag("account-chip").performClick()
            waitForIdle()
            onNodeWithText("Вход в аккаунт").assertExists()
            onNodeWithTag("account-demo-plus").performClick()
            waitForIdle()
            onNodeWithTag("account-login-submit").performClick()
            waitUntil(timeoutMillis = 5_000) { vm.repo.current.account != null }
            waitForIdle()
            onNodeWithText("Профиль и привилегии").assertExists()
            onNodeWithText("Серверные партитуры").assertExists()
            shoot("account.png")
        } finally {
            vm.close()
        }
    }

    @Test
    fun adminAiLabOpensFromSidebar() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("AI-лаборатория").performClick()
            waitForIdle()
            onAllNodesWithText("AI-лаборатория").onFirst().assertExists()
            onNodeWithText("Запустить тест ИИ").assertExists()
            onNodeWithText("Журнал теста").assertExists()
            onNodeWithText("Результат").assertExists()
        } finally {
            vm.close()
        }
    }

    @Test
    fun settingsShowsAccountAndServerSection() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Настройки").performClick()
            waitForIdle()
            onAllNodesWithText("ИИ").onFirst().performClick()
            waitForIdle()
            onNodeWithText("Аккаунт и серверные партитуры").assertExists()
            onNodeWithText("Аккаунт и серверные партитуры").performScrollTo()
            val dir = Paths.get("build", "screenshots")
            Files.createDirectories(dir)
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", dir.resolve("settings-ai.png").toFile())
        } finally {
            vm.close()
        }
    }

    @Test
    fun linkImportDialogOpensFromLibrary() = runComposeUiTest {
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            setContent { App(vm) }
            waitForIdle()
            onNodeWithText("Моя библиотека").performClick()
            waitForIdle()
            onNodeWithText("Импорт по ссылке").performClick()
            waitForIdle()
            onNodeWithText("Дай ссылку — Akkord разберётся").assertExists()
            onNodeWithText("Разобрать ссылку").assertExists()
            val dir = Paths.get("build", "screenshots")
            Files.createDirectories(dir)
            val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
            ImageIO.write(
                onAllNodes(isRoot())[roots.lastIndex].captureToImage().toAwtImage(),
                "png",
                dir.resolve("link-import.png").toFile(),
            )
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
            onAllNodesWithText("Поиск по каталогам").onFirst().assertExists()
            onNodeWithText("Продолжить чтение").assertExists()
        } finally {
            vm.close()
        }
    }

}
