package dev.akkord.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/** Клиент локального MusicGen bridge. Аудио остаётся на компьютере пользователя. */
object MusicGenClient {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun generate(
        endpoint: String,
        prompt: String,
        outputDirectory: File,
        durationSeconds: Int = 12,
    ): File = withContext(Dispatchers.IO) {
        require(prompt.isNotBlank()) { "Пустое описание музыкальной сцены" }
        require(durationSeconds in 5..30) { "Длительность должна быть от 5 до 30 секунд" }
        val body = buildJsonObject {
            put("prompt", prompt.take(900))
            put("duration", durationSeconds)
        }.toString()
        val request = HttpRequest.newBuilder(URI.create(endpoint.trimEnd('/') + "/generate"))
            .timeout(Duration.ofMinutes(8))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() in 200..299) { "MusicGen HTTP ${response.statusCode()}: ${response.body().take(400)}" }
        val payload = json.parseToJsonElement(response.body()).jsonObject
        val encoded = payload["audioBase64"]?.jsonPrimitive?.contentOrNull
            ?: error("MusicGen вернул ответ без audioBase64")
        val bytes = Base64.getDecoder().decode(encoded)
        check(bytes.size > 44) { "MusicGen вернул пустой аудиофайл" }
        outputDirectory.mkdirs()
        val output = File(outputDirectory, "akkord_${System.currentTimeMillis()}.wav")
        output.writeBytes(bytes)
        check(output.isFile && output.length() > 44) { "Не удалось сохранить сгенерированную музыку" }
        output
    }
}
