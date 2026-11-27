package dev.akkord.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Классификация жанра по реальному аудиосигналу.
 * Сначала локально извлекаются акустические признаки, затем локальная Ollama
 * классифицирует их. Сам аудиофайл в Ollama не отправляется.
 */
object MusicGenreAnalyzer {
    data class Result(
        val genre: String,
        val subgenre: String,
        val confidence: Float,
        val model: String,
    )

    private data class Features(
        val seconds: Double,
        val rms: Double,
        val zeroCrossing: Double,
        val centroidHz: Double,
        val rolloffHz: Double,
        val flatness: Double,
        val bassShare: Double,
        val midShare: Double,
        val trebleShare: Double,
        val tempoBpm: Int?,
        val rhythmRegularity: Double,
        val chroma: List<Double>,
    ) {
        fun promptText(): String = buildString {
            appendLine("Длительность проанализированного отрывка: ${seconds.roundToInt()} с")
            appendLine("Средняя энергия RMS: ${rms.fmt()}")
            appendLine("Zero-crossing rate: ${zeroCrossing.fmt()}")
            appendLine("Спектральный центр: ${centroidHz.roundToInt()} Hz")
            appendLine("Спектральный rolloff 85%: ${rolloffHz.roundToInt()} Hz")
            appendLine("Спектральная плоскостность: ${flatness.fmt()}")
            appendLine("Доля энергии: низкие частоты=${bassShare.fmt()}, средние=${midShare.fmt()}, высокие=${trebleShare.fmt()}")
            appendLine("Оценка темпа: ${tempoBpm?.let { "$it BPM" } ?: "не определён"}")
            appendLine("Регулярность ритмических пиков: ${rhythmRegularity.fmt()}")
            appendLine("Распределение высот по 12 классам: ${chroma.joinToString(", ") { it.fmt() }}")
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Быстрый локальный жанр без Ollama: по тегам, названию и BPM.
     * Нужен, чтобы новый трек сразу получил осмысленный жанр.
     */
    fun fallback(track: MusicTrack): Result? {
        val text = listOfNotNull(track.title, track.album, track.artist, track.genre, track.path)
            .joinToString(" ").lowercase()
        val keywordGenre = when {
            listOf("lofi", "lo-fi", "chill", "study", "relax").any { it in text } -> "Lo-Fi"
            listOf("classical", "piano", "orchestra", "violin", "симфон", "классик").any { it in text } -> "Classical"
            listOf("rock", "metal", "guitar", "рок", "метал").any { it in text } -> "Rock"
            listOf("rap", "hip-hop", "хип-хоп", "рэп").any { it in text } -> "Hip-Hop"
            listOf("jazz", "джаз", "blues").any { it in text } -> "Jazz"
            listOf("ambient", "drone", "atmos", "эмбиент").any { it in text } -> "Ambient"
            listOf("electronic", "edm", "synth", "techno", "house", "электрон").any { it in text } -> "Electronic"
            listOf("folk", "фолк", "acoustic", "акуст").any { it in text } -> "Folk"
            listOf("pop", "поп").any { it in text } -> "Pop"
            else -> null
        }
        if (keywordGenre != null) return Result(keywordGenre, "", 0.3f, "rules-local")
        val bpm = track.bpm ?: return null
        val genre = when {
            bpm >= 150 -> "Drum & Bass"
            bpm >= 120 -> "Electronic"
            bpm >= 95 -> "Pop"
            bpm >= 75 -> "Rock"
            bpm >= 50 -> "Chill"
            else -> return null
        }
        return Result(genre, "", 0.22f, "rules-local")
    }

    @Volatile
    var lastError: String? = null
        private set

    suspend fun analyze(
        file: File,
        endpoint: String,
        model: String,
    ): Result? = withContext(Dispatchers.IO) {
        lastError = null
        if (!file.isFile || !file.canRead()) {
            lastError = "Аудиофайл не найден или недоступен для чтения"
            return@withContext null
        }
        val features = runCatching { extractFeatures(file) }.getOrElse {
            lastError = when {
                it.message.orEmpty().contains("1,5 секунды", ignoreCase = true) ->
                    "Для анализа нужно не менее 1,5 секунды звучания"
                else -> "Не удалось декодировать аудио: ${it.message ?: it::class.simpleName}. " +
                    "Проверь формат файла (MP3, WAV, OGG, AIFF, AU)."
            }
            return@withContext null
        }
        val metadata = AudioMetadataReader.read(file)
        val prompt = buildString {
            appendLine("Определи музыкальный жанр по акустическим признакам, извлечённым из реальной звуковой волны.")
            appendLine("Название и теги могут быть ошибочными: считай их только вспомогательным контекстом.")
            appendLine("Не угадывай жанр по имени файла. Главный источник — акустические признаки.")
            appendLine("Верни один основной жанр из списка: Ambient, Classical, Cinematic, Electronic, Jazz, Rock, Metal, Pop, Hip-Hop, Folk, Lo-fi, World, Other.")
            appendLine("Если композиция смешанная, выбери доминирующий стиль. Если признаков недостаточно, выбери Other и низкую confidence.")
            appendLine("Ответь только JSON: {\"genre\":\"Ambient\",\"subgenre\":\"Dark ambient\",\"confidence\":0.82}")
            appendLine()
            appendLine("Метаданные файла (не считай их доказательством жанра):")
            appendLine("Название: ${metadata.title ?: file.nameWithoutExtension}")
            appendLine("Исполнитель: ${metadata.artist ?: "не указан"}")
            appendLine("Альбом: ${metadata.album ?: "не указан"}")
            appendLine("Существующий ID3-жанр: ${metadata.genre ?: "нет"}")
            appendLine()
            appendLine("Акустические признаки, рассчитанные по аудиосигналу:")
            append(features.promptText())
        }
        val response = LocalAiMoodAnalyzer.completeTextDetailed(
            prompt = prompt,
            endpoint = endpoint,
            model = model,
            system = "Ты эксперт по музыкальной аудио-классификации. Анализируй признаки звуковой волны, не делай вывод только из тегов. Не выдумывай данные. Верни только JSON-объект.",
            maxChars = 700,
        ) ?: run {
            lastError = LocalAiMoodAnalyzer.lastError ?: "Ollama не вернула результат классификации"
            return@withContext null
        }

        val parsed = parseObject(response.text) ?: run {
            lastError = "Модель вернула ответ, который не удалось прочитать как JSON"
            return@withContext null
        }
        val rawGenre = parsed["genre"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val genre = normaliseGenre(rawGenre) ?: run {
            lastError = "Модель не выбрала жанр из поддерживаемого списка"
            return@withContext null
        }
        val confidence = parsed["confidence"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
            ?.coerceIn(0f, 1f) ?: 0.55f
        val subgenre = parsed["subgenre"]?.jsonPrimitive?.contentOrNull.orEmpty().take(64)
        Result(genre, subgenre, confidence, response.model)
    }

    private fun parseObject(raw: String): JsonObject? {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val direct = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (direct != null) return direct
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { json.parseToJsonElement(text.substring(start, end + 1)).jsonObject }.getOrNull()
    }

    internal fun normaliseGenre(value: String): String? {
        val v = value.lowercase().replace('_', ' ').trim()
        return when {
            v.contains("ambient") || v.contains("drone") || v.contains("эмбиент") -> "Ambient"
            v.contains("classical") || v.contains("orchestral") || v.contains("классичес") -> "Classical"
            v.contains("cinematic") || v.contains("soundtrack") || v.contains("film score") || v.contains("саундтрек") -> "Cinematic"
            v.contains("electronic") || v.contains("techno") || v.contains("house") ||
                v.contains("trance") || v.contains("synthwave") || v.contains("drum and bass") || v.contains("электрон") -> "Electronic"
            v.contains("jazz") || v.contains("blues") || v.contains("джаз") || v.contains("блюз") -> "Jazz"
            v.contains("metal") || v.contains("метал") -> "Metal"
            v.contains("rock") || v.contains("punk") || v.contains("рок") || v.contains("панк") -> "Rock"
            v.contains("hip hop") || v.contains("hip-hop") || v.contains("рэп") || v == "rap" -> "Hip-Hop"
            v.contains("lo-fi") || v.contains("lofi") || v.contains("chillhop") || v.contains("лоу-фай") || v.contains("лофи") -> "Lo-fi"
            v.contains("folk") || v.contains("acoustic") || v.contains("country") || v.contains("фолк") || v.contains("народн") -> "Folk"
            v.contains("pop") || v.contains("dance pop") || v.contains("поп") -> "Pop"
            v.contains("world") || v.contains("traditional") || v.contains("этничес") -> "World"
            v == "other" || v == "unknown" || v == "другое" -> "Other"
            else -> null
        }
    }

    private fun extractFeatures(file: File): Features {
        val sampleRate = 22_050
        val secondsLimit = 45
        val target = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        val decoded: AudioInputStream = AudioSystem.getAudioInputStream(file).let { original ->
            val f = original.format
            if (f.encoding == AudioFormat.Encoding.PCM_SIGNED && f.sampleRate == target.sampleRate &&
                f.sampleSizeInBits == 16 && f.channels == 1 && !f.isBigEndian
            ) original else {
                try {
                    AudioSystem.getAudioInputStream(target, original)
                } catch (t: Throwable) {
                    runCatching { original.close() }
                    throw t
                }
            }
        }
        val maxBytes = sampleRate * 2 * secondsLimit
        val bytes = ByteArrayOutputStream(min(maxBytes, 512 * 1024))
        decoded.use { input ->
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buffer, 0, min(buffer.size, maxBytes - total))
                if (read <= 0) break
                bytes.write(buffer, 0, read)
                total += read
            }
        }
        val pcm = bytes.toByteArray()
        val samplesCount = pcm.size / 2
        require(samplesCount >= sampleRate * 3 / 2) { "Для анализа нужно минимум 1,5 секунды звучания" }
        val samples = DoubleArray(samplesCount) { index ->
            val low = pcm[index * 2].toInt() and 0xFF
            val high = pcm[index * 2 + 1].toInt()
            val value = (high shl 8) or low
            value.toShort().toDouble() / 32768.0
        }

        val fftSize = 2048
        val hop = 1024
        val frames = 1 + (samples.size - fftSize) / hop
        val real = DoubleArray(fftSize)
        val imag = DoubleArray(fftSize)
        val window = DoubleArray(fftSize) { i -> 0.5 - 0.5 * cos(2.0 * PI * i / (fftSize - 1)) }
        val rmsValues = ArrayList<Double>(frames)
        var rmsSum = 0.0
        var zcrSum = 0.0
        var centroidSum = 0.0
        var rolloffSum = 0.0
        var flatnessSum = 0.0
        var lowSum = 0.0
        var midSum = 0.0
        var highSum = 0.0
        val chroma = DoubleArray(12)

        repeat(frames) { frameIndex ->
            val start = frameIndex * hop
            var frameEnergy = 0.0
            var crossings = 0
            var previous = samples[start]
            for (i in 0 until fftSize) {
                val sample = samples[start + i]
                frameEnergy += sample * sample
                if ((sample >= 0.0) != (previous >= 0.0)) crossings++
                previous = sample
                real[i] = sample * window[i]
                imag[i] = 0.0
            }
            val rms = sqrt(frameEnergy / fftSize)
            rmsValues += rms
            rmsSum += rms
            zcrSum += crossings.toDouble() / fftSize
            fft(real, imag)

            var magnitudeSum = 0.0
            var weightedFrequency = 0.0
            var powerSum = 0.0
            var logPowerSum = 0.0
            val powers = DoubleArray(fftSize / 2)
            for (bin in 1 until fftSize / 2) {
                val power = real[bin] * real[bin] + imag[bin] * imag[bin]
                val magnitude = sqrt(power)
                val hz = bin.toDouble() * sampleRate / fftSize
                powers[bin] = power
                powerSum += power
                magnitudeSum += magnitude
                weightedFrequency += hz * magnitude
                logPowerSum += ln(max(power, 1e-15))
                when {
                    hz < 250.0 -> lowSum += power
                    hz < 4_000.0 -> midSum += power
                    else -> highSum += power
                }
                if (hz >= 40.0) {
                    val midi = (69.0 + 12.0 * log2(hz / 440.0)).roundToInt()
                    val pitchClass = ((midi % 12) + 12) % 12
                    chroma[pitchClass] += power
                }
            }
            centroidSum += if (magnitudeSum > 0.0) weightedFrequency / magnitudeSum else 0.0
            val threshold = powerSum * 0.85
            var cumulative = 0.0
            var rolloff = 0.0
            for (bin in 1 until fftSize / 2) {
                cumulative += powers[bin]
                if (cumulative >= threshold) {
                    rolloff = bin.toDouble() * sampleRate / fftSize
                    break
                }
            }
            rolloffSum += rolloff
            val count = (fftSize / 2 - 1).toDouble()
            val geometric = exp(logPowerSum / count)
            val arithmetic = powerSum / count
            flatnessSum += if (arithmetic > 0.0) geometric / arithmetic else 0.0
        }

        val totalBand = (lowSum + midSum + highSum).coerceAtLeast(1e-12)
        val tempo = estimateTempo(rmsValues, sampleRate.toDouble() / hop)
        val maxChroma = chroma.maxOrNull()?.coerceAtLeast(1e-12) ?: 1.0
        return Features(
            seconds = samples.size.toDouble() / sampleRate,
            rms = rmsSum / frames,
            zeroCrossing = zcrSum / frames,
            centroidHz = centroidSum / frames,
            rolloffHz = rolloffSum / frames,
            flatness = flatnessSum / frames,
            bassShare = lowSum / totalBand,
            midShare = midSum / totalBand,
            trebleShare = highSum / totalBand,
            tempoBpm = tempo.first,
            rhythmRegularity = tempo.second,
            chroma = chroma.map { it / maxChroma },
        )
    }

    private fun estimateTempo(envelope: List<Double>, frameRate: Double): Pair<Int?, Double> {
        if (envelope.size < 40) return null to 0.0
        val onset = DoubleArray(envelope.size) { i ->
            if (i == 0) 0.0 else max(0.0, envelope[i] - envelope[i - 1])
        }
        val mean = onset.average()
        for (i in onset.indices) onset[i] -= mean
        var bestLag = -1
        var best = Double.NEGATIVE_INFINITY
        var second = Double.NEGATIVE_INFINITY
        val minLag = (frameRate * 60.0 / 180.0).roundToInt().coerceAtLeast(2)
        val maxLag = (frameRate * 60.0 / 55.0).roundToInt().coerceAtMost(onset.size / 2)
        for (lag in minLag..maxLag) {
            var value = 0.0
            var normA = 0.0
            var normB = 0.0
            for (i in 0 until onset.size - lag) {
                value += onset[i] * onset[i + lag]
                normA += onset[i] * onset[i]
                normB += onset[i + lag] * onset[i + lag]
            }
            val score = if (normA * normB > 1e-18) value / sqrt(normA * normB) else 0.0
            if (score > best) {
                second = best
                best = score
                bestLag = lag
            } else if (score > second) second = score
        }
        if (bestLag < 0 || best <= 0.02) return null to 0.0
        val bpm = (60.0 * frameRate / bestLag).roundToInt().coerceIn(55, 180)
        return bpm to (best - max(0.0, second)).coerceIn(0.0, 1.0)
    }

    private fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imag[i]; imag[i] = imag[j]; imag[j] = im
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var start = 0
            while (start < n) {
                var wr = 1.0
                var wi = 0.0
                for (k in 0 until length / 2) {
                    val even = start + k
                    val odd = even + length / 2
                    val tr = wr * real[odd] - wi * imag[odd]
                    val ti = wr * imag[odd] + wi * real[odd]
                    real[odd] = real[even] - tr
                    imag[odd] = imag[even] - ti
                    real[even] += tr
                    imag[even] += ti
                    val nextWr = wr * wLenR - wi * wLenI
                    wi = wr * wLenI + wi * wLenR
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }

    private fun Double.fmt(): String = String.format(java.util.Locale.US, "%.3f", this)
}
