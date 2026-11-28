package dev.akkord.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ImagePipelineTest {
    @Test
    fun `stats separates ready loading and failed pages`() {
        val entries = listOf(
            ImageLoadEntry("a", ImageLoadState.READY, millis = 120, width = 800, height = 1200, bytes = 3_840_000),
            ImageLoadEntry("b", ImageLoadState.READY, millis = 980, width = 800, height = 1200, bytes = 3_840_000, cacheHit = true),
            ImageLoadEntry("c", ImageLoadState.LOADING),
            ImageLoadEntry("d", ImageLoadState.FAILED, millis = 40),
        )
        val stats = ImagePipelineMonitor.stats(entries)
        assertEquals(2, stats.ready)
        assertEquals(1, stats.loading)
        assertEquals(1, stats.failed)
        assertEquals(1, stats.cacheHits)
        assertEquals(550, stats.averageMs)
        assertEquals(980, stats.maxMs)
        assertNotNull(stats.slowest)
        assertEquals("b", stats.slowest?.ref)
    }

    @Test
    fun `empty pipeline is calm`() {
        val stats = ImagePipelineMonitor.stats(emptyList())
        assertEquals(0, stats.ready)
        assertEquals(0L, stats.averageMs)
        assertEquals(0L, stats.maxMs)
    }
}
