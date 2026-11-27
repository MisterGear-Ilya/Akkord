package dev.akkord.ui

import dev.akkord.data.Repository
import dev.akkord.data.Store
import dev.akkord.data.sources.CustomApiConfig
import dev.akkord.data.sources.SuwayomiSourceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceManagementCoordinatorTest {

    @Test
    fun customApiConfigurationIsTrimmedAndPersisted() {
        val directory: Path = createTempDirectory("akkord-source-management-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = Repository(Store(directory))
        val coordinator = SourceManagementCoordinator(repo, scope) {}

        try {
            coordinator.saveCustomSource(
                CustomApiConfig(
                    id = " ",
                    name = "  My API  ",
                    endpointTemplate = "  https://example.org/search?q={query}  ",
                ),
            )

            val saved = repo.settings.customSources.single()
            assertTrue(saved.id.isNotBlank())
            assertEquals("My API", saved.name)
            assertEquals("https://example.org/search?q={query}", saved.endpointTemplate)

            coordinator.setCustomSourceEnabled(saved.id, false)
            assertFalse(repo.settings.customSources.single().enabled)

            coordinator.deleteCustomSource(saved.id)
            assertTrue(repo.settings.customSources.isEmpty())
        } finally {
            scope.cancel()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun refreshKeepsPreviouslyDisabledSuwayomiSourcesDisabled() {
        val directory: Path = createTempDirectory("akkord-suwayomi-sources-")
        val repo = Repository(Store(directory))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val coordinator = SourceManagementCoordinator(repo, scope) {}

        try {
            repo.applySettings(
                repo.settings.copy(
                    suwayomiSources = listOf(
                        SuwayomiSourceInfo("source-id", "Source", "en", enabled = false),
                    ),
                ),
            )

            val merged = coordinator.mergeSuwayomiSources(
                listOf(SuwayomiSourceInfo("source-id", "Source", "en", enabled = true)),
            )

            assertEquals(1, merged.size)
            assertFalse(merged.single().enabled)
        } finally {
            scope.cancel()
            directory.toFile().deleteRecursively()
        }
    }
}
