package dev.akkord.data

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Размеры пользовательских данных Akkord в папке `.akkord`. */
data class StorageUsage(
    val databaseBytes: Long = 0L,
    val backupBytes: Long = 0L,
    val offlineBytes: Long = 0L,
    val imageCacheBytes: Long = 0L,
    val booksBytes: Long = 0L,
    val exportsBytes: Long = 0L,
    val musicBytes: Long = 0L,
    val otherBytes: Long = 0L,
) {
    val totalBytes: Long
        get() = databaseBytes + backupBytes + offlineBytes + imageCacheBytes +
            booksBytes + exportsBytes + musicBytes + otherBytes
}

object StorageDiagnostics {
    private val musicDirs = setOf("music", "generated-music")

    /**
     * Считает размеры по одному обходу папки данных. Ошибки отдельных файлов
     * (например, файл удалили во время сканирования) не должны ломать экран.
     */
    fun compute(root: Path = Media.root): StorageUsage {
        var database = 0L
        var backup = 0L
        var offline = 0L
        var cache = 0L
        var books = 0L
        var exports = 0L
        var music = 0L
        var other = 0L

        if (Files.isDirectory(root)) {
            runCatching {
                Files.walk(root).use { paths ->
                    paths.filter { Files.isRegularFile(it) }.forEach { file ->
                        val size = runCatching { Files.size(file) }.getOrDefault(0L)
                        val relative = runCatching { root.relativize(file) }.getOrNull()
                        val top = relative?.firstOrNull()?.toString()?.lowercase(Locale.ROOT).orEmpty()
                        when {
                            top == "offline" -> offline += size
                            top == "cache" -> cache += size
                            top == "books" -> books += size
                            top == "exports" -> exports += size
                            top in musicDirs -> music += size
                            relative != null && relative.nameCount == 1 -> {
                                when (relative.fileName.toString().lowercase(Locale.ROOT)) {
                                    "db.json" -> database += size
                                    "db.json.bak" -> backup += size
                                    else -> other += size
                                }
                            }
                        }
                    }
                }
            }
        }
        return StorageUsage(
            databaseBytes = database,
            backupBytes = backup,
            offlineBytes = offline,
            imageCacheBytes = cache,
            booksBytes = books,
            exportsBytes = exports,
            musicBytes = music,
            otherBytes = other,
        )
    }

    fun formatBytes(bytes: Long): String {
        val value = bytes.coerceAtLeast(0L)
        return when {
            value >= 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.2f ГБ", value / (1024.0 * 1024.0 * 1024.0))
            value >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f МБ", value / (1024.0 * 1024.0))
            value >= 1024L -> String.format(Locale.ROOT, "%.1f КБ", value / 1024.0)
            else -> "$value Б"
        }
    }
}
