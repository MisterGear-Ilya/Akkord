package dev.akkord.ui

import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.OllamaLauncher
import dev.akkord.core.Manga
import dev.akkord.data.Repository
import dev.akkord.data.sources.ComXSource
import dev.akkord.data.sources.RemangaSource
import dev.akkord.data.sources.SuwayomiClient
import dev.akkord.data.sources.SuwayomiSource
import dev.akkord.data.sources.SuwayomiSourceInfo
import dev.akkord.data.sources.SuwayomiExtensionInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

internal class ServiceDiagnosticsCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    val suwayomiStatus: MutableStateFlow<String>,
    val suwayomiExtensions: MutableStateFlow<List<SuwayomiExtensionInfo>>,
    private val mergeSources: (List<SuwayomiSourceInfo>) -> List<SuwayomiSourceInfo>,
) {
    val network = MutableStateFlow<NetworkState?>(null)
    val aiStatus = MutableStateFlow("ИИ не проверен")
    val aiModels = MutableStateFlow<List<String>>(emptyList())
    val comXStatus = MutableStateFlow("Com-X: адаптер готов")
    val remangaStatus = MutableStateFlow("Remanga: API v2 готов")
    private var suwayomiJob: Job? = null
    private var comXJob: Job? = null
    private var remangaJob: Job? = null
    private var networkJob: Job? = null
    private var aiJob: Job? = null

    fun close() {
        suwayomiJob?.cancel()
        comXJob?.cancel()
        remangaJob?.cancel()
        networkJob?.cancel()
        aiJob?.cancel()
    }

    private fun friendly(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t::class.simpleName ?: "Неизвестная ошибка"

    fun checkSuwayomi(retryOnFailure: Boolean = false) {
        suwayomiJob?.cancel()
        suwayomiJob = scope.launch {
            suwayomiStatus.value = "Подключаюсь к Suwayomi…"
            var connectedSources: List<dev.akkord.data.sources.SuwayomiSourceInfo>? = null
            var connectedExtensions: List<SuwayomiExtensionInfo> = emptyList()
            var lastError: Throwable? = null
            val attempts = if (retryOnFailure) 3 else 1

            for (attempt in 0 until attempts) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val client = SuwayomiClient(repo.settings.suwayomiUrl)
                        client.testConnection()

                        // Автопроверка только читает состояние сервера. Установка
                        // репозиториев и обновление расширений остаются ручными действиями.
                        val sourcesResult = runCatching { client.sources() }
                        val extensionsResult = runCatching { client.extensions() }
                        val sources = sourcesResult.getOrDefault(repo.settings.suwayomiSources)
                        val extensions = extensionsResult.getOrDefault(emptyList())
                        val catalogError = sourcesResult.exceptionOrNull() ?: extensionsResult.exceptionOrNull()
                        Triple(mergeSources(sources), extensions, catalogError)
                    }
                }

                result.onSuccess { (sources, extensions, catalogError) ->
                    connectedSources = sources
                    connectedExtensions = extensions
                    lastError = catalogError
                }.onFailure {
                    lastError = it
                }

                if (connectedSources != null) break
                if (attempt + 1 < attempts) delay(900L * (attempt + 1))
            }

            val sources = connectedSources
            if (sources == null) {
                suwayomiStatus.value = "Нет подключения: ${friendly(lastError ?: IllegalStateException("сервер не отвечает"))}"
                return@launch
            }

            repo.applySettings(repo.settings.copy(suwayomiSources = sources))
            suwayomiExtensions.value = connectedExtensions
            val comX = sources.firstOrNull(ComXSource::matches)
            suwayomiStatus.value = buildString {
                append("Подключено. Источников: ${sources.size}; расширений: ${connectedExtensions.size}")
                if (comX != null) append(" · Com-X пойдёт через встроенный адаптер")
                if (lastError != null) append(" · часть каталога не загрузилась: ${friendly(lastError!!)}")
            }
        }
    }

    /** Проверяет Com-X тем же способом, которым он будет загружаться в поиске. */
    fun checkComX(retryOnFailure: Boolean = false) {
        comXJob?.cancel()
        comXJob = scope.launch {
            comXStatus.value = "Проверяю com-x.life…"
            var items: List<Manga>? = null
            var lastError: Throwable? = null
            val configuredExtension = withContext(Dispatchers.IO) {
                repo.settings.suwayomiSources.firstOrNull(ComXSource::matches)
                    ?: if (repo.settings.suwayomiEnabled) {
                        runCatching {
                            val client = SuwayomiClient(repo.settings.suwayomiUrl)
                            client.testConnection()
                            client.sources().firstOrNull(ComXSource::matches)
                        }.getOrNull()
                    } else null
            }
            val attempts = if (retryOnFailure) 2 else 1
            for (attempt in 0 until attempts) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (configuredExtension != null) {
                            SuwayomiSource(configuredExtension, repo.settings.suwayomiUrl).popular(0)
                        } else {
                            ComXSource().popular(0)
                        }
                    }
                }
                result.onSuccess { items = it }.onFailure { lastError = it }
                if (items != null) break
                if (attempt + 1 < attempts) delay(1200L)
            }
            val found = items
            val route = if (configuredExtension != null) "встроенный адаптер" else "прямое подключение"
            comXStatus.value = when {
                found == null -> "Com-X ($route) недоступен: ${friendly(lastError ?: IllegalStateException("нет ответа"))}"
                found.isEmpty() -> "Com-X ($route) отвечает, но каталог пуст. Проверь расширение и его доступ к сайту."
                else -> "Com-X ($route) работает: ${found.size} тайтлов в каталоге"
            }
        }
    }

    fun checkAllServices() {
        checkAi(retryOnFailure = true)
        val settings = repo.settings
        if (!settings.onlineEnabled) {
            suwayomiJob?.cancel()
            comXJob?.cancel()
            remangaJob?.cancel()
            suwayomiStatus.value = "Интернет-источники отключены"
            comXStatus.value = "Com-X отключён настройками"
            remangaStatus.value = "Remanga отключена настройками"
            return
        }
        if (settings.suwayomiEnabled) checkSuwayomi(retryOnFailure = true)
        else {
            suwayomiJob?.cancel()
            suwayomiStatus.value = "Suwayomi отключён настройками"
        }
        if (settings.useComX) checkComX(retryOnFailure = true)
        else {
            comXJob?.cancel()
            comXStatus.value = "Com-X отключён настройками"
        }
        if (settings.useRemanga) checkRemanga()
        else {
            remangaJob?.cancel()
            remangaStatus.value = "Remanga отключена настройками"
        }
    }

    /** Проверяет актуальный API Remanga v2: каталог и карточку первого тайтла. */
    fun checkRemanga() {
        remangaJob?.cancel()
        remangaJob = scope.launch {
            remangaStatus.value = "Проверяю API Remanga…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val source = RemangaSource()
                    val catalog = source.popular(0)
                    val details = catalog.firstOrNull()?.let { first ->
                        runCatching { source.details(first) }.getOrNull()
                    }
                    catalog to details
                }
            }
            remangaStatus.value = result.fold(
                onSuccess = { (catalog, details) ->
                    when {
                        catalog.isEmpty() ->
                            "Remanga отвечает, но каталог пуст. Возможно, сайт изменил API."
                        details == null ->
                            "Remanga: каталог работает (${catalog.size} тайтлов), карточка не открылась."
                        else ->
                            "Remanga работает: ${catalog.size} тайтлов, карточка «${details.title.take(40)}»."
                    }
                },
                onFailure = { error ->
                    "Remanga недоступна: ${friendly(error)}"
                },
            )
        }
    }

    /** Быстрая проверка: есть ли вообще TCP-доступ к API источников. */
    fun checkNetwork() {
        networkJob?.cancel()
        networkJob = scope.launch {
            network.value = NetworkState.CHECKING
            val online = withContext(Dispatchers.IO) {
                val builtIn = listOf(
                    "api.remanga.org" to 443,
                    "mangapill.com" to 443,
                    "mangafire.cc" to 443,
                    "api.mangadex.org" to 443,
                    "senkuro.com" to 443,
                    "gutendex.com" to 443,
                    "standardebooks.org" to 443,
                    "ru.wikisource.org" to 443,
                    "en.wikisource.org" to 443,
                    "archive.org" to 443,
                )
                val suwayomi = runCatching {
                    val endpoint = URI(repo.settings.suwayomiUrl)
                    val port = endpoint.port.takeIf { it > 0 } ?: if (endpoint.scheme == "http") 80 else 443
                    endpoint.host?.let { listOf(it to port) }.orEmpty()
                }.getOrDefault(emptyList())
                val custom = repo.settings.customSources.mapNotNull { config ->
                    runCatching {
                        val endpoint = URI(config.endpointTemplate.substringBefore('?').substringBefore('{'))
                        val port = endpoint.port.takeIf { it > 0 } ?: if (endpoint.scheme == "http") 80 else 443
                        endpoint.host?.let { it to port }
                    }.getOrNull()
                }
                (builtIn + custom + suwayomi).distinct().any { (host, port) ->
                    runCatching {
                        Socket().use { socket -> socket.connect(InetSocketAddress(host, port), 3500) }
                    }.isSuccess
                }
            }
            network.value = if (online) NetworkState.ONLINE else NetworkState.OFFLINE
        }
    }



    fun checkAi(retryOnFailure: Boolean = false) {
        aiJob?.cancel()
        aiJob = scope.launch {
            val settings = repo.settings
            aiStatus.value = "Проверяю Ollama…"
            var models: List<String>? = null
            val attempts = if (retryOnFailure) 3 else 1

            for (attempt in 0 until attempts) {
                if (attempt == 0 && OllamaLauncher.isLocalEndpoint(settings.aiEndpoint)) {
                    aiStatus.value = "Проверяю Ollama… при необходимости запускаю"
                    withContext(Dispatchers.IO) {
                        OllamaLauncher.ensureStarted(settings.aiEndpoint)
                    }
                }
                models = withContext(Dispatchers.IO) {
                    LocalAiMoodAnalyzer.installedModels(settings.aiEndpoint)
                }
                if (models != null) break
                if (attempt + 1 < attempts) delay(900L * (attempt + 1))
            }

            aiModels.value = models.orEmpty()
            val textModel = models?.let {
                withContext(Dispatchers.IO) {
                    LocalAiMoodAnalyzer.resolveModel(settings.aiEndpoint, settings.aiModel, needVision = false)
                }
            }
            val visionModel = models?.let {
                withContext(Dispatchers.IO) {
                    LocalAiMoodAnalyzer.resolveModel(settings.aiEndpoint, settings.aiModel, needVision = true)
                }
            }
            val configuredForVision = LocalAiMoodAnalyzer.supportsVision(settings.aiModel)
            val chosen = if (configuredForVision) visionModel ?: textModel else textModel
            if (chosen != null) {
                val current = repo.settings
                val known = models.orEmpty().any { it.equals(current.aiModel, ignoreCase = true) }
                if (current.aiModel.isBlank() || !known) {
                    repo.applySettings(current.copy(aiModel = chosen))
                }
            }
            val autoNote = if (chosen != null && !chosen.equals(settings.aiModel, ignoreCase = true)) {
                " · выбрана автоматически"
            } else {
                ""
            }
            var textProbe: Boolean? = null
            var visionProbe: Boolean? = null
            var textFailure: String? = null
            var visionFailure: String? = null
            // Автоматическая фоновая проверка ограничивается /api/tags, чтобы не
            // запускать тяжёлый инференс при каждом старте приложения. Кнопка
            // «Сохранить и проверить» вызывает checkAi() без retryOnFailure и
            // проверяет реальную генерацию текста и Vision.
            if (!retryOnFailure && textModel != null) {
                aiStatus.value = "Модель найдена. Проверяю реальную генерацию текста…"
                textProbe = withContext(Dispatchers.IO) {
                    LocalAiMoodAnalyzer.testTextConnection(settings.aiEndpoint, textModel)
                }
                if (textProbe == false) textFailure = LocalAiMoodAnalyzer.lastError
            }
            if (!retryOnFailure && visionModel != null && textProbe != false) {
                aiStatus.value = "Текстовая генерация работает. Проверяю передачу изображения в Vision…"
                visionProbe = withContext(Dispatchers.IO) {
                    LocalAiMoodAnalyzer.testVisionConnection(settings.aiEndpoint, visionModel)
                }
                if (visionProbe == false) visionFailure = LocalAiMoodAnalyzer.lastError
            }
            aiStatus.value = when {
                models == null ->
                    "Ollama не отвечает по адресу ${settings.aiEndpoint}. Запусти ollama serve"
                models.isEmpty() ->
                    "Ollama работает, но моделей нет. Выполни: ollama pull qwen2.5:3b"
                chosen == null ->
                    "Модель «${settings.aiModel.ifBlank { "авто" }}» не найдена. " +
                        "Установлены: ${models.joinToString(", ").take(180)}"
                retryOnFailure ->
                    "Ollama отвечает, модели найдены. Для проверки реальной генерации нажми «Сохранить и проверить» в настройках ИИ."
                textProbe == false ->
                    "Модель найдена, но реальный запрос /api/chat не завершился. " +
                        (textFailure ?: "Проверь журнал Ollama и настройки сервера.")
                visionModel != null && visionProbe == false ->
                    "Текстовый ИИ работает ($textModel), но тест Vision не пройден ($visionModel). " +
                        (visionFailure ?: "Проверь обработку изображений в Ollama.")
                visionModel != null && visionProbe == true ->
                    "Тест пройден: текстовый запрос и тестовая картинка обработаны · $textModel / $visionModel$autoNote. Реальные страницы проверяются отдельно при чтении."
                textProbe == true ->
                    "Тест текста пройден · $textModel$autoNote. Для манги дополнительно нужна Vision-модель."
                else ->
                    "Ollama доступна, но тест генерации не завершён. Проверь журнал сервера."
            }
        }
    }

    fun installVisionModel() {
        aiJob?.cancel()
        aiJob = scope.launch {
            val settings = repo.settings
            val modelName = "qwen2.5vl:3b"
            aiStatus.value = "Загружаю $modelName через Ollama. Загрузка может занять несколько минут…"
            val installed = withContext(Dispatchers.IO) {
                LocalAiMoodAnalyzer.pullModel(settings.aiEndpoint, modelName)
            }
            if (installed == null) {
                aiStatus.value = "Не удалось установить vision-модель: ${LocalAiMoodAnalyzer.lastError ?: "ошибка Ollama"}"
                return@launch
            }
            aiModels.value = LocalAiMoodAnalyzer.installedModels(settings.aiEndpoint).orEmpty()
            val current = repo.settings
            repo.applySettings(current.copy(aiModel = installed))
            aiStatus.value = "Готово: $installed · анализ страниц манги доступен"
        }
    }

}
