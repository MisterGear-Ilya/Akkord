package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class PcmLruCacheTest {
    @Test
    fun `evicts least recently used pcm by byte budget`() {
        val cache = PcmLruCache<String>(10)
        val first = Pcm(44100, 1, ByteArray(6))
        val second = Pcm(44100, 1, ByteArray(6))

        cache.put("first", first)
        cache.put("second", second)

        assertNull(cache.get("first"))
        assertSame(second, cache.get("second"))
        assertEquals(6L, cache.sizeBytes)
        assertEquals(1, cache.size)
    }

    @Test
    fun `reading entry refreshes its lru position`() {
        val cache = PcmLruCache<String>(10)
        val first = Pcm(44100, 1, ByteArray(5))
        val second = Pcm(44100, 1, ByteArray(5))
        val third = Pcm(44100, 1, ByteArray(5))

        cache.put("first", first)
        cache.put("second", second)
        assertSame(first, cache.get("first"))
        cache.put("third", third)

        assertSame(first, cache.get("first"))
        assertNull(cache.get("second"))
        assertSame(third, cache.get("third"))
        assertEquals(10L, cache.sizeBytes)
    }

    @Test
    fun `oversized pcm is not cached and existing entries remain`() {
        val cache = PcmLruCache<String>(10)
        val first = Pcm(44100, 1, ByteArray(7))
        cache.put("first", first)
        cache.put("large", Pcm(44100, 1, ByteArray(11)))

        assertSame(first, cache.get("first"))
        assertNull(cache.get("large"))
        assertEquals(7L, cache.sizeBytes)
    }

    @Test
    fun `oversized replacement removes stale cached value`() {
        val cache = PcmLruCache<String>(10)
        cache.put("track", Pcm(44100, 1, ByteArray(5)))
        cache.put("track", Pcm(44100, 1, ByteArray(11)))

        assertNull(cache.get("track"))
        assertEquals(0L, cache.sizeBytes)
    }
}
