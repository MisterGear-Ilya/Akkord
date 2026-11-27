package dev.akkord.data

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class StoreTest {

    @TempDir
    lateinit var directory: Path

    @Test
    fun `repository startup does not write an unchanged database`() {
        val store = Store(directory)
        store.save(AppState(version = 4))
        val modifiedBefore = Files.getLastModifiedTime(store.path())

        Repository(store)

        assertEquals(modifiedBefore, Files.getLastModifiedTime(store.path()))
    }

    @Test
    fun `repository with a new directory does not create an empty database`() {
        val repository = Repository(Store(directory))

        assertFalse(Files.exists(repository.store.path()))
    }

    @Test
    fun `save keeps previous valid database as backup`() {
        val store = Store(directory)
        store.save(AppState(version = 2))
        store.save(AppState(version = 3))

        val backup = Store(directory).backupPath()
        val restored = Store(directory).let { it.load() }

        assertTrue(Files.exists(backup))
        assertEquals(3, restored.version)
        assertEquals(2, Store(directory).let { backupStore ->
            val backupText = Files.readString(backupStore.backupPath())
            kotlinx.serialization.json.Json.decodeFromString(AppState.serializer(), backupText).version
        })
    }

    @Test
    fun `corrupted database is recovered from backup and preserved`() {
        val store = Store(directory)
        store.save(AppState(version = 2))
        store.save(AppState(version = 3))
        store.save(AppState(version = 4))
        Files.writeString(store.path(), "{ definitely not valid json")

        val recoveredStore = Store(directory)
        val recovered = recoveredStore.load()

        assertEquals(2, recovered.version)
        assertNotNull(recoveredStore.loadWarning)
        assertTrue(recoveredStore.loadWarning!!.contains("восстановлена", ignoreCase = true))
        assertTrue(Files.exists(recoveredStore.path()))
        assertTrue(Files.list(directory).use { paths ->
            paths.anyMatch { it.fileName.toString().contains("corrupt-") }
        })
    }

    @Test
    fun `corruption without backup is reported instead of silently ignored`() {
        val store = Store(directory)
        Files.createDirectories(directory)
        Files.writeString(store.path(), "broken")

        val recovered = store.load()

        assertEquals(1, recovered.version)
        assertNotNull(store.loadWarning)
        assertTrue(store.loadWarning!!.contains("поврежд", ignoreCase = true))
        assertTrue(Files.list(directory).use { paths ->
            paths.anyMatch { it.fileName.toString().contains("corrupt-") }
        })
    }

    @Test
    fun `repository reports failed persistence and does not pretend state was saved`() {
        val fileInsteadOfDirectory = directory.resolve("blocked")
        Files.writeString(fileInsteadOfDirectory, "file")
        val repository = Repository(Store(fileInsteadOfDirectory))
        val previousSize = repository.settings.readerFontSize

        repository.applySettings(repository.settings.copy(readerFontSize = previousSize + 2f))

        assertEquals(previousSize, repository.settings.readerFontSize)
        assertNotNull(repository.storageWarning.value)
    }

    @Test
    fun `save reports filesystem errors`() {
        val fileInsteadOfDirectory = directory.resolve("not-a-directory")
        Files.writeString(fileInsteadOfDirectory, "file")
        val store = Store(fileInsteadOfDirectory)

        assertFails { store.save(AppState()) }
    }
}
