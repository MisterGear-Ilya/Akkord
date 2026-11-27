package dev.akkord.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Готовый звук: 16-битный PCM, little-endian. */
class Pcm(val sampleRate: Int, val channels: Int, val data: ByteArray) {

    val wav: ByteArray by lazy { toWav() }

    private fun toWav(): ByteArray {
        val byteRate = sampleRate * channels * 2
        val out = ByteArray(44 + data.size)
        fun putInt(offset: Int, value: Int) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value shr 8) and 0xFF).toByte()
            out[offset + 2] = ((value shr 16) and 0xFF).toByte()
            out[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }

        fun putShort(offset: Int, value: Int) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }

        putInt(0, 0x46464952) // "RIFF"
        putInt(4, 36 + data.size)
        putInt(8, 0x45564157) // "WAVE"
        putInt(12, 0x20746D66) // "fmt "
        putInt(16, 16)
        putShort(20, 1)
        putShort(22, channels)
        putInt(24, sampleRate)
        putInt(28, byteRate)
        putShort(32, channels * 2)
        putShort(34, 16)
        putInt(36, 0x61746164) // "data"
        putInt(40, data.size)
        System.arraycopy(data, 0, out, 44, data.size)
        return out
    }
}

/**
 * Генератор мелодий: без внешних файлов и лицензий.
 *
 * Каждое настроение — свой лад, темп, плотность и «характер» волны. Мелодия
 * строится детерминированно по seed (глава + настроение), поэтому одна и та
 * же глава всегда звучит одинаково, а разные главы — по-разному.
 */
object MelodySynth {

    const val RATE = 22050

    private const val TWO_PI = 2.0 * PI

    fun render(mood: Mood, seed: Int): Pcm {
        val rnd = Random(seed)
        val beat = 60.0 / mood.tempo
        val bar = beat * 4
        val bars = 8
        val seconds = bar * bars
        val total = (seconds * RATE).toInt()
        val mix = FloatArray(total)

        val scale = if (mood.minor) intArrayOf(0, 2, 3, 5, 7, 8, 10)
        else intArrayOf(0, 2, 4, 5, 7, 9, 11)

        // --- подложка: аккорд на такт
        if (mood.pad) {
            for (b in 0 until bars) {
                val degree = when (b % 4) {
                    0 -> 0
                    1 -> 5
                    2 -> 3
                    else -> 4
                }
                val start = b * bar
                for (k in intArrayOf(0, 2, 4)) {
                    val semi = scale[(degree + k) % scale.size] + 12 * ((degree + k) / scale.size)
                    val freq = mood.baseHz * Math.pow(2.0, semi / 12.0)
                    addNote(mix, start, bar * 0.98, freq, 0.055, attack = 0.35, release = 0.5)
                }
                // низкая опора
                val bass = mood.baseHz / 2.0 * Math.pow(2.0, scale[degree % scale.size] / 12.0)
                addNote(mix, start, bar * 0.55, bass, 0.09, attack = 0.02, release = 0.4)
            }
        }

        // --- мелодия
        val step = beat / 2
        val steps = (seconds / step).toInt()
        var degree = rnd.nextInt(scale.size)
        var i = 0
        while (i < steps) {
            if (rnd.nextDouble() < mood.density) {
                degree = (degree + rnd.nextInt(-2, 3)).coerceIn(-3, scale.size * 2)
                val octave = if (rnd.nextDouble() < 0.25) 12 else 0
                val semi = scale[((degree % scale.size) + scale.size) % scale.size] +
                    12 * (degree / scale.size) + octave
                val freq = mood.baseHz * Math.pow(2.0, semi / 12.0)
                val length = if (rnd.nextDouble() < 0.25) step * 2 else step * 0.92
                val amp = 0.13 + rnd.nextDouble() * 0.07
                addNote(mix, i * step, length, freq, amp, attack = 0.012, release = 0.45)
                i += if (length > step) 2 else 1
            } else {
                i += 1
            }
        }

        // --- эхо: дешёвая «комната»
        echo(mix, (0.23 * RATE).toInt(), 0.26f)
        echo(mix, (0.46 * RATE).toInt(), 0.11f)

        normalise(mix, 0.82f)
        loopSmooth(mix, (0.55 * RATE).toInt())
        return Pcm(RATE, 1, toBytes(mix))
    }

    // ------------------------------------------------------------------ примитивы

    private fun addNote(
        mix: FloatArray,
        startSec: Double,
        durSec: Double,
        freq: Double,
        amp: Double,
        attack: Double,
        release: Double,
    ) {
        val start = (startSec * RATE).toInt()
        val len = (durSec * RATE).toInt().coerceAtLeast(2)
        val attackLen = (attack * RATE).toInt().coerceAtLeast(1)
        val releaseLen = (release * len).toInt().coerceIn(1, len - 1)
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / RATE
            val env = when {
                i < attackLen -> i.toDouble() / attackLen
                i > len - releaseLen -> (len - i).toDouble() / releaseLen
                else -> 1.0
            }
            val w = sin(TWO_PI * freq * t) * 0.72 +
                sin(TWO_PI * freq * 2.0 * t) * 0.18 +
                sin(TWO_PI * freq * 3.0 * t) * 0.05
            mix[idx] += (w * env * amp).toFloat()
        }
    }

    private fun echo(mix: FloatArray, delay: Int, gain: Float) {
        if (delay <= 0 || delay >= mix.size) return
        for (i in delay until mix.size) {
            mix[i] += mix[i - delay] * gain
        }
    }

    private fun normalise(mix: FloatArray, target: Float) {
        var peak = 0f
        for (v in mix) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        if (peak <= 0.0001f) return
        val k = target / peak
        for (i in mix.indices) mix[i] *= k
    }

    /** Сшивает хвост с началом, чтобы петля не щёлкала. */
    private fun loopSmooth(mix: FloatArray, fade: Int) {
        if (fade <= 0 || fade * 2 >= mix.size) return
        val n = mix.size
        for (i in 0 until fade) {
            val k = i.toFloat() / fade
            mix[i] = mix[i] * k + mix[n - fade + i] * (1f - k)
        }
        for (i in 0 until fade) mix[n - fade + i] = 0f
    }

    private fun toBytes(mix: FloatArray): ByteArray {
        val out = ByteArray(mix.size * 2)
        for (i in mix.indices) {
            val v = (mix[i].coerceIn(-1f, 1f) * 32767f).toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }
}
