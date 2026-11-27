package dev.akkord.audio

/** LRU-кэш PCM с ограничением по реальному объёму декодированных данных. */
internal class PcmLruCache<K>(private val maxBytes: Long) {
    private val entries = LinkedHashMap<K, Pcm>(8, 0.75f, true)
    private var bytes = 0L

    val sizeBytes: Long
        @Synchronized get() = bytes

    val size: Int
        @Synchronized get() = entries.size

    @Synchronized
    fun get(key: K): Pcm? = entries[key]

    @Synchronized
    fun put(key: K, pcm: Pcm) {
        entries.remove(key)?.let { bytes -= it.data.size.toLong() }
        val itemBytes = pcm.data.size.toLong()
        if (maxBytes <= 0L || itemBytes <= 0L || itemBytes > maxBytes) return

        entries[key] = pcm
        bytes += itemBytes

        val iterator = entries.entries.iterator()
        while (bytes > maxBytes && iterator.hasNext()) {
            val entry = iterator.next()
            bytes -= entry.value.data.size.toLong()
            iterator.remove()
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        bytes = 0L
    }
}
