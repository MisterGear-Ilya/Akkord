package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioDiagnosticsTest {

    @Test
    fun playbackStateExposesSourceDetailAndError() {
        AudioEngine.hardStop()
        try {
            AudioEngine.reportError("Аудиовыход недоступен: нет устройства")
            val failed = AudioEngine.playbackState.value
            assertEquals("Аудиовыход недоступен: нет устройства", failed.error)
            assertEquals(false, failed.isPlaying)

            AudioEngine.hardStop()
            assertNull(AudioEngine.playbackState.value.error)
            assertNull(AudioEngine.playbackState.value.currentTitle)
            assertNull(AudioEngine.playbackState.value.source)
        } finally {
            AudioEngine.hardStop()
        }
    }
}
