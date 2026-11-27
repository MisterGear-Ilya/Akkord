package dev.akkord.ui

import dev.akkord.core.ContentKind
import dev.akkord.data.Repository
import dev.akkord.data.Store
import dev.akkord.data.sources.Sources
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Прогон сценария «открыть тайтл → читать → сохранить позицию» без окна.
 *
 * Музыка выключена: проверяем связку источников, партитуры и прогресса, не
 * трогая звуковую карту.
 */
class AppViewModelFlowTest {

    private val oldRoot = Sources.local.root
    private val temp: Path = createTempDirectory("akkord-vm-")
    private val dbDir: Path = createTempDirectory("akkord-db-")

    @AfterTest
    fun cleanup() {
        Sources.local.root = oldRoot
        temp.toFile().deleteRecursively()
        dbDir.toFile().deleteRecursively()
    }

    private fun await(timeoutMs: Long = 8000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            Thread.sleep(25)
        }
        fail("условие не выполнилось за $timeoutMs мс")
    }

    private fun prepareLibrary(): Pair<String, List<String>> {
        val book = temp.resolve("Проверочная книга").createDirectories()
        val titles = ArrayList<String>()
        book.resolve("книга.txt").writeText(
            buildString {
                for (n in 1..3) {
                    titles += "Глава $n. Проверка"
                    appendLine("Глава $n. Проверка")
                    appendLine()
                    for (p in 1..4) {
                        appendLine("Абзац $p главы $n. Текст достаточной длины, чтобы попасть в блоки.")
                        appendLine()
                    }
                }
            },
            Charsets.UTF_8,
        )
        Sources.local.root = temp
        return book.fileName.toString() to titles
    }

    @Test
    fun readsChapterSavesPositionAndReturnsToList() {
        val (title, chapterTitles) = prepareLibrary()
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            vm.repo.applySettings(vm.repo.settings.copy(musicEnabled = false))

            val manga = runBlockingScan().first { it.title == title }
            val chapters = runBlockingChapters(manga)
            assertEquals(3, chapters.size)
            assertEquals(chapterTitles, chapters.map { it.name })
            vm.repo.addManga(manga, chapters)

            vm.openManga(manga)
            await { vm.chapters.value.isNotEmpty() }
            vm.resume(manga)
            await { vm.reader.value != null && vm.screen.value is Screen.Reader }

            val reader = vm.reader.value!!
            assertEquals(ContentKind.BOOK, reader.payload.kind)
            assertTrue(reader.payload.blocks.isNotEmpty(), "глава пустая")
            assertTrue(reader.score.segments.isNotEmpty(), "музыкальная партитура не создалась")
            assertEquals(chapters.size, reader.chapters.size, "навигация по главам потерялась")
            assertTrue(vm.screen.value is Screen.Reader)
            assertNull(vm.musicLabel.value, "музыка выключена, но играет")

            // Сохранение происходит раз в 5 позиций и при закрытии.
            vm.onPosition(8)
            assertEquals(8, vm.repo.chapter(reader.chapter.id)?.lastPageRead)

            vm.closeReader()
            assertNull(vm.reader.value, "читалка не закрылась")
            assertTrue(vm.screen.value is Screen.MangaDetail)
            assertEquals(8, vm.repo.chapter(reader.chapter.id)?.lastPageRead)

            // Позиция переживает перезапуск: читаем базу заново.
            val reopened = Repository(Store(dbDir))
            assertEquals(8, reopened.chapter(reader.chapter.id)?.lastPageRead)
            assertTrue(reopened.mangas().any { it.title == title })
        } finally {
            vm.close()
        }
    }

    private fun runBlockingScan() = kotlinx.coroutines.runBlocking { Sources.local.popular(0) }

    private fun runBlockingChapters(manga: dev.akkord.core.Manga) =
        kotlinx.coroutines.runBlocking { Sources.local.chapters(manga) }

    @Test
    fun addToLibraryImportsChapters() {
        val (title, _) = prepareLibrary()
        val vm = AppViewModel(Repository(Store(dbDir)), autoImportLocal = false)
        try {
            val manga = runBlockingScan().first { it.title == title }
            assertTrue(vm.repo.chaptersOf(manga.id).isEmpty())

            vm.addToLibrary(manga)
            await { vm.repo.inLibrary(manga.id) }
            await { vm.repo.chaptersOf(manga.id).isNotEmpty() }
        } finally {
            vm.close()
        }
    }
}
