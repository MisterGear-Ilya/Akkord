package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MelodySynthTest {

    @Test
    fun everyMoodProducesAudibleLoop() {
        for (mood in Mood.entries) {
            val pcm = MelodySynth.render(mood, seed = 7)
            assertTrue(pcm.data.isNotEmpty(), "$mood: пустой звук")

            var peak = 0
            var nonZero = 0
            var i = 0
            while (i < pcm.data.size - 1) {
                val sample = ((pcm.data[i + 1].toInt() shl 8) or (pcm.data[i].toInt() and 0xFF)).toShort().toInt()
                val magnitude = kotlin.math.abs(sample)
                if (magnitude > peak) peak = magnitude
                if (magnitude > 100) nonZero += 1
                i += 2
            }
            assertTrue(peak in 2000..32767, "$mood: тихая или перегруженная мелодия, peak=$peak")
            val total = pcm.data.size / 2
            assertTrue(nonZero > total / 4, "$mood: слишком много тишины ($nonZero из $total)")

            // Петля: конец затухает, чтобы не щёлкало при повторе.
            val tail = (pcm.data.size - 400).coerceAtLeast(0)
            var tailPeak = 0
            i = tail - (tail % 2)
            while (i < pcm.data.size - 1) {
                val sample = ((pcm.data[i + 1].toInt() shl 8) or (pcm.data[i].toInt() and 0xFF)).toShort().toInt()
                tailPeak = maxOf(tailPeak, kotlin.math.abs(sample))
                i += 2
            }
            assertTrue(tailPeak < peak / 3, "$mood: хвост не затухает (tail=$tailPeak, peak=$peak)")
        }
    }

    @Test
    fun wavHasValidHeader() {
        val wav = MelodySynth.render(Mood.CALM, 1).wav
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        val declared = (wav[40].toInt() and 0xFF) or
            ((wav[41].toInt() and 0xFF) shl 8) or
            ((wav[42].toInt() and 0xFF) shl 16) or
            ((wav[43].toInt() and 0xFF) shl 24)
        assertEquals(wav.size - 44, declared, "размер data-чанка не совпадает")
        assertTrue(wav.size > 100_000, "мелодия подозрительно короткая: ${wav.size} байт")
    }

    @Test
    fun melodyIsDeterministicPerSeed() {
        val a = MelodySynth.render(Mood.MYSTERY, 42).data
        val b = MelodySynth.render(Mood.MYSTERY, 42).data
        val c = MelodySynth.render(Mood.MYSTERY, 43).data
        assertTrue(a.contentEquals(b), "одинаковый seed дал разный звук")
        assertTrue(!a.contentEquals(c), "разные главы звучат одинаково")
    }
}
