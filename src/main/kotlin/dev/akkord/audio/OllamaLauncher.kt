package dev.akkord.audio

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Мягкий запуск локальной Ollama. Приложение не устанавливает её и не
 * скачивает модели само: если Ollama уже установлена, но `ollama serve`
 * не запущен, этот класс поднимает сервер и ждёт открытия порта.
 */
object OllamaLauncher {
    @Volatile
    private var lastAttemptAt = 0L

    fun isLocalEndpoint(endpoint: String): Boolean = runCatching {
        val host = URI(endpoint.trim()).host?.lowercase() ?: return@runCatching false
        host == "127.0.0.1" || host == "localhost" || host == "::1"
    }.getOrDefault(false)

    fun ensureStarted(endpoint: String = "http://127.0.0.1:11434"): Boolean {
        if (!isLocalEndpoint(endpoint)) return false
        val port = runCatching { URI(endpoint.trim()).port.takeIf { it > 0 } ?: 11434 }
            .getOrDefault(11434)
        if (portOpen(port)) return true
        synchronized(this) {
            if (portOpen(port)) return true
            val now = System.currentTimeMillis()
            if (now - lastAttemptAt < 8_000L) return portOpen(port)
            lastAttemptAt = now
            val executable = findExecutable() ?: return false
            val log = File(System.getProperty("java.io.tmpdir"), "akkord-ollama-serve.log")
            runCatching {
                ProcessBuilder(executable, "serve")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
                    .start()
            }.getOrElse { return false }
            val deadline = System.currentTimeMillis() + 12_000L
            while (System.currentTimeMillis() < deadline) {
                if (portOpen(port)) return true
                Thread.sleep(350L)
            }
            return portOpen(port)
        }
    }

    fun findExecutable(): String? {
        System.getenv("OLLAMA_EXE")?.takeIf { File(it).isFile }?.let { return it }
        val names = if (System.getProperty("os.name").startsWith("Windows", true)) {
            listOf("ollama.exe", "ollama")
        } else {
            listOf("ollama")
        }
        val pathDirs = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        val localAppData = System.getenv("LOCALAPPDATA")
        val programFiles = System.getenv("ProgramFiles")
        val candidates = buildList {
            pathDirs.forEach { dir -> names.forEach { add(File(dir, it)) } }
            if (localAppData != null) {
                add(File(localAppData, "Programs/Ollama/ollama.exe"))
                add(File(localAppData, "Ollama/ollama.exe"))
            }
            if (programFiles != null) add(File(programFiles, "Ollama/ollama.exe"))
        }
        return candidates.firstOrNull { it.isFile }?.absolutePath
    }

    private fun portOpen(port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 450)
            true
        }
    }.getOrDefault(false)

    fun waitForPort(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (portOpen(port)) return true
            TimeUnit.MILLISECONDS.sleep(250L)
        }
        return portOpen(port)
    }
}
