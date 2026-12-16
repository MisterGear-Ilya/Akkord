package dev.akkord.data

import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class StorageDiagnosticsTest {

    @Test
    fun sumsKnownDirectoriesAndDatabaseFiles() {
        val root = createTempDirectory("akkord-storage-")
        try {
            Files.createDirectories(root.resolve("offline/chapters"))
            Files.createDirectories(root.resolve("cache"))
            Files.createDirectories(root.resolve("books"))
            Files.createDirectories(root.resolve("exports"))
            Files.createDirectories(root.resolve("music/album"))
            Files.createDirectories(root.resolve("generated-music"))
            Files.write(root.resolve("db.json"), ByteArray(100))
            Files.write(root.resolve("db.json.bak"), ByteArray(50))
            Files.write(root.resolve("offline/chapters/a.bin"), ByteArray(200))
            Files.write(root.resolve("cache/a.img"), ByteArray(300))
            Files.write(root.resolve("books/a.epub"), ByteArray(400))
            Files.write(root.resolve("exports/a.txt"), ByteArray(500))
            Files.write(root.resolve("music/album/a.mp3"), ByteArray(600))
            Files.write(root.resolve("generated-music/a.wav"), ByteArray(700))
            Files.write(root.resolve("other.log"), ByteArray(10))

            val usage = StorageDiagnostics.compute(root)

            assertEquals(100, usage.databaseBytes)
            assertEquals(50, usage.backupBytes)
            assertEquals(200, usage.offlineBytes)
            assertEquals(300, usage.imageCacheBytes)
            assertEquals(400, usage.booksBytes)
            assertEquals(500, usage.exportsBytes)
            assertEquals(1300, usage.musicBytes)
            assertEquals(10, usage.otherBytes)
            assertEquals(2860, usage.totalBytes)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun missingDirectoryIsZeroAndFormattingIsHumanReadable() {
        val usage = StorageDiagnostics.compute(createTempDirectory("akkord-storage-empty-").also {
            it.toFile().deleteRecursively()
        })
        assertEquals(0, usage.totalBytes)
        assertEquals("0 Б", StorageDiagnostics.formatBytes(0))
        assertEquals("1.0 КБ", StorageDiagnostics.formatBytes(1024))
        assertEquals("1.5 МБ", StorageDiagnostics.formatBytes(1024L * 1024L * 3 / 2))
    }
}
