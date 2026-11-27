package dev.akkord.audio

import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/** Локальная программная озвучка через установленный Windows SAPI voice. */
object CodeNarrator {
    private val activeProcess = AtomicReference<Process?>(null)

    fun isSupported(): Boolean = System.getProperty("os.name").contains("Windows", ignoreCase = true)

    fun stop() {
        activeProcess.getAndSet(null)?.let { process ->
            runCatching { process.destroyForcibly() }
        }
    }

    /** Блокирующий вызов: запускать только на Dispatchers.IO. */
    fun speak(text: String) {
        val clean = text.trim().take(12_000)
        if (clean.isBlank()) return
        if (!isSupported()) throw UnsupportedOperationException("Программная озвучка сейчас поддерживается в Windows")

        stop()
        val script = """
            §ErrorActionPreference = 'Stop'
            [Console]::InputEncoding = New-Object System.Text.UTF8Encoding(§false)
            Add-Type -AssemblyName System.Speech
            §text = [Console]::In.ReadToEnd()
            if ([string]::IsNullOrWhiteSpace(§text)) { exit 0 }
            §synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
            try {
                §ru = §synth.GetInstalledVoices() | Where-Object { §_.VoiceInfo.Culture.Name -like 'ru*' } | Select-Object -First 1
                if (§text -match '[А-Яа-яЁё]' -and -not §ru) {
                    [Console]::Error.WriteLine('Не установлен системный голос русского языка')
                    exit 3
                }
                if (§ru) { §synth.SelectVoice(§ru.VoiceInfo.Name) }
                §synth.Rate = 0
                §synth.Volume = 100
                §synth.Speak(§text)
            } finally { §synth.Dispose() }
        """.trimIndent().replace('§', '$')

        val process = ProcessBuilder(
            "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
            "-ExecutionPolicy", "Bypass", "-Command", script,
        ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        activeProcess.set(process)
        try {
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(clean)
                writer.flush()
            }
            val exit = process.waitFor()
            if (exit != 0) throw IOException(
                if (exit == 3) "Установи русский голос Windows: Параметры → Время и язык → Речь"
                else "Системная озвучка завершилась с кодом $exit",
            )
        } finally {
            activeProcess.compareAndSet(process, null)
        }
    }
}
