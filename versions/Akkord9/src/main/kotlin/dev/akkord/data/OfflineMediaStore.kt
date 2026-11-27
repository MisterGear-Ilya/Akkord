package dev.akkord.data

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Постоянное хранилище изображений офлайн-глав, не связанное с очищаемым кэшем. */
class OfflineMediaStore(root: Path) {

    private val base = root.toAbsolutePath().normalize()

    fun savePage(chapterId: String, pageIndex: Int, bytes: ByteArray): Path {
        require(chapterId.isNotBlank()) { "Не указан идентификатор главы" }
        require(pageIndex >= 0) { "Номер страницы не может быть отрицательным" }
        require(bytes.isNotEmpty()) { "Нельзя сохранить пустую страницу" }
        require(bytes.size <= MAX_PAGE_BYTES) { "Страница превышает лимит $MAX_PAGE_BYTES байт" }
        require(Http.looksLikeImage(bytes)) { "Данные не являются изображением" }

        val chapterDir = base.resolve(Media.sha1(chapterId))
        Files.createDirectories(chapterDir)
        val target = chapterDir.resolve("page-${pageIndex.toString().padStart(6, '0')}.img")
        val temp = Files.createTempFile(chapterDir, ".page-", ".tmp")
        try {
            writeDurably(temp, bytes)
            moveReplacing(temp, target)
            return target
        } catch (error: Exception) {
            throw IOException("Не удалось сохранить офлайн-страницу ${pageIndex + 1}: ${error.message}", error)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    fun removeChapter(chapterId: String) {
        if (chapterId.isBlank()) return
        val chapterDir = base.resolve(Media.sha1(chapterId)).normalize()
        if (!chapterDir.startsWith(base) || !Files.exists(chapterDir)) return
        Files.walk(chapterDir).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) }
        }
    }

    fun chapterSize(chapterId: String): Long {
        if (chapterId.isBlank()) return 0L
        val chapterDir = base.resolve(Media.sha1(chapterId)).normalize()
        if (!chapterDir.startsWith(base) || !Files.exists(chapterDir)) return 0L
        return Files.walk(chapterDir).use { paths ->
            paths.filter { Files.isRegularFile(it) }.mapToLong { Files.size(it) }.sum()
        }
    }

    private fun writeDurably(path: Path, bytes: ByteArray) {
        FileChannel.open(
            path,
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING,
        ).use { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
    }

    private fun moveReplacing(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val MAX_PAGE_BYTES = 64 * 1024 * 1024
    }
}
