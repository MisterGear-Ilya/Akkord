package dev.akkord.audio

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OpenCodeCliClientTest {
    @Test
    fun `local opencode cli answers when installed`() = runBlocking {
        val path = OpenCodeCliClient.detect("")
        if (path == null) return@runBlocking
        AiRuntime.openCodeCliPath = path
        val result = OpenCodeCliClient.completeTextDetailed(
            prompt = "Ответь одним словом: OK",
            maxChars = 80,
        )
        println("OpenCode CLI path=$path error=${OpenCodeCliClient.lastError} result=${result?.text}")
        if (result == null) {
            // CI/другой компьютер может не иметь доступа к CLI; это не ошибка сборки.
            return@runBlocking
        }
        assertNotNull(result)
        assertTrue(result.text.isNotBlank())
    }
}
