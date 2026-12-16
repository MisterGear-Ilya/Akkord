package dev.akkord.ui

import dev.akkord.audio.AudioController
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.OpenCodeAiClient
import dev.akkord.audio.OpenCodeCliClient
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.AkkordPresenterScoreComposer
import dev.akkord.audio.ScoreComposer
import dev.akkord.audio.ScoreEngine
import dev.akkord.audio.ScoreProvider
import dev.akkord.audio.ScoreServerClient
import dev.akkord.auth.Privilege
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.ReadingMode
import dev.akkord.data.Media
import dev.akkord.data.ReadingIntelligence
import dev.akkord.data.Repository
import dev.akkord.data.sourceEnabled
import dev.akkord.data.Settings
import dev.akkord.data.progressOf
import dev.akkord.data.resumeTarget
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.SourceUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Решает, нужно ли повторно запускать локальный анализ для открытой главы.
 * Неудачный Vision-анализ не является завершённым результатом: после установки
 * модели или изменения её настроек глава должна получить новую попытку.
 */
internal fun shouldAnalyzeChapterWithAi(
    aiEnabled: Boolean,
    contentKind: ContentKind,
    existing: ChapterScore?,
): Boolean {
    if (!aiEnabled) return false
    if (existing == null || existing.segments.isEmpty() || !existing.analyzed) return true
    if (existing.analysisEngine.startsWith("server:")) return false

    return when (contentKind) {
        ContentKind.BOOK -> !existing.analysisEngine.startsWith("ollama-v2:") &&
            !existing.analysisEngine.startsWith("ollama-v3:") &&
            !existing.analysisEngine.contains("ollama-unavailable")
        ContentKind.MANGA -> !existing.analysisEngine.startsWith("ollama-v4:") &&
            !existing.analysisEngine.startsWith("ollama-v5:")
    }
}

/** Управляет жизненным циклом чтения, не завися от Compose-экранов. */
internal class ReaderCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val screen: MutableStateFlow<Screen>,
    private val detail: MutableStateFlow<Manga?>,
    private val chapters: MutableStateFlow<List<Chapter>>,
    private val chaptersError: MutableStateFlow<String?>,
    private val legacyBusy: MutableStateFlow<Boolean>,
    val reader: MutableStateFlow<ReaderState?>,
    val readerPosition: MutableStateFlow<Int>,
    private val musicLabel: MutableStateFlow<String?>,
    private val scoreEngine: ScoreEngine,
    private val sourceById: (String) -> Source?,
    private val fetchChaptersWithFallback: suspend (Manga, Source?) -> Pair<List<Chapter>, String?>,
    private val aiStatus: MutableStateFlow<String>,
    private val withLocalMusic: (ChapterScore) -> ChapterScore,
    private val assistantReset: () -> Unit,
    private val notify: (String) -> Unit,
    private val friendly: (Throwable) -> String,
    private val lastSavedPage: () -> Int,
    private val updateLastSavedPage: (Int) -> Unit,
) {
    val busy = MutableStateFlow(false)
    private var activeBusyOperations = 0
    private var returnScreen: Screen? = null
    private var chapterSwitchJob: Job? = null
    private var chapterPrefetchJob: Job? = null
    private var prefetchedChapterId: String? = null
    private var prefetchedPayload: ChapterPayload? = null
    private var aiJob: Job? = null
    private val activeOfflineDownloads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Synchronized
    private fun beginBusy() {
        activeBusyOperations += 1
        busy.value = activeBusyOperations > 0
    }

    @Synchronized
    private fun endBusy() {
        activeBusyOperations = (activeBusyOperations - 1).coerceAtLeast(0)
        busy.value = activeBusyOperations > 0
    }

    fun rememberOrigin() {
        val current = screen.value
        if (current != Screen.Reader && current !is Screen.MangaDetail) returnScreen = current
    }

    fun leave() {
        chapterSwitchJob?.cancel()
        chapterSwitchJob = null
        val state = reader.value
        if (state != null) {
            repo.saveReadingPosition(
                state.manga.id,
                state.chapter.id,
                readerPosition.value.coerceAtLeast(0),
                state.payload.pageCount,
            )
        }
        aiJob?.cancel()
        aiJob = null
        assistantReset()
        chapterPrefetchJob?.cancel()
        chapterPrefetchJob = null
        prefetchedChapterId = null
        prefetchedPayload = null
        scoreEngine.stop()
        AudioController.hardStop()
        musicLabel.value = null
        reader.value = null
    }

    fun close() {
        chapterSwitchJob?.cancel()
        reader.value?.let { state ->
            repo.saveReadingPosition(
                state.manga.id,
                state.chapter.id,
                readerPosition.value.coerceAtLeast(0),
                state.payload.pageCount,
            )
        }
        aiJob?.cancel()
        chapterSwitchJob?.cancel()
        chapterPrefetchJob?.cancel()
        aiJob = null
        chapterSwitchJob = null
        chapterPrefetchJob = null
        prefetchedChapterId = null
        prefetchedPayload = null
        scoreEngine.stop()
        AudioController.hardStop()
        musicLabel.value = null
        reader.value = null
    }

    fun startReading(manga: Manga) {
        rememberOrigin()
        if (chapterSwitchJob?.isActive == true) {
            notify("Подожди, пока открывается предыдущая глава")
            return
        }
        chapterSwitchJob = scope.launch {
            if (legacyBusy.value) withTimeoutOrNull(6000) { legacyBusy.first { !it } }
            if (legacyBusy.value) {
                notify("Подожди, пока завершится текущая загрузка")
                return@launch
            }
            beginBusy()
            try {
                val source = sourceById(manga.sourceId)
                val primary = source?.takeIf { !it.online || repo.settings.sourceEnabled(it.id) }
                var selectedManga = repo.manga(manga.id) ?: manga
                var available = repo.chaptersOf(manga.id).ifEmpty {
                    chapters.value.filter { it.mangaId == manga.id }
                }
                if (available.isEmpty()) {
                    selectedManga = withContext(Dispatchers.IO) {
                        runCatching { primary?.details(manga) }.getOrNull() ?: manga
                    }.copy(id = manga.id, sourceId = manga.sourceId)
                    val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(selectedManga, primary) }
                    available = result.first
                    chaptersError.value = result.second
                }
                if (available.isEmpty()) {
                    throw SourceUnavailable(chaptersError.value ?: "Источники не нашли доступные главы для этого произведения.")
                }
                available = available.map { chapter ->
                    chapter.copy(mangaId = selectedManga.id, sourceId = chapter.sourceId ?: primary?.id)
                }
                repo.addManga(selectedManga, available)
                selectedManga = repo.manga(selectedManga.id) ?: selectedManga
                val stored = repo.chaptersOf(selectedManga.id).ifEmpty { available }
                chapters.value = stored
                detail.value = selectedManga
                val saved = progressOf(repo.current, selectedManga.id).chapterId
                    ?.let { id -> stored.firstOrNull { it.id == id } }
                val target = resumeTarget(stored, saved)
                    ?: throw SourceUnavailable("Не удалось выбрать главу для чтения")
                openChapterNow(selectedManga, target)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                notify("Не удалось открыть произведение: ${friendly(t)}")
            } finally {
                endBusy()
            }
        }
    }

    fun downloadChapterOffline(manga: Manga, chapter: Chapter) {
        if (manga.sourceId == "local" || repo.isOffline(chapter.id)) {
            notify("Глава уже доступна офлайн")
            return
        }
        val chapterSourceId = chapter.sourceId ?: manga.sourceId
        val configuredSource = sourceById(chapterSourceId)
        if (configuredSource?.online == true && !repo.settings.sourceEnabled(configuredSource.id)) {
            notify("Источник выключен. Включи его в настройках для скачивания главы.")
            return
        }
        if (!activeOfflineDownloads.add(chapter.id)) {
            notify("Эта глава уже загружается")
            return
        }
        scope.launch {
            beginBusy()
            try {
                val source = sourceById(chapter.sourceId ?: manga.sourceId)
                    ?: throw SourceUnavailable("Источник главы не подключён")
                val downloaded = withContext(Dispatchers.IO) { source.load(chapter) }
                val localPayload = if (downloaded.kind == ContentKind.MANGA) {
                    val localImages = withContext(Dispatchers.IO) {
                        require(downloaded.images.isNotEmpty()) { "В главе нет страниц для сохранения" }
                        require(downloaded.images.size <= 10_000) { "В главе слишком много страниц для офлайн-загрузки" }
                        val context = currentCoroutineContext()
                        downloaded.images.mapIndexed { index, ref ->
                            context.ensureActive()
                            Media.persistOfflinePage(chapter.id, index, ref).toUri().toString()
                        }
                    }
                    downloaded.copy(images = localImages)
                } else downloaded
                repo.saveOfflinePayload(chapter.id, localPayload)
                check(repo.isOffline(chapter.id)) { "Не удалось сохранить сведения об офлайн-главе" }
                if (!repo.inLibrary(manga.id)) {
                    val known = chapters.value.filter { it.mangaId == manga.id }.ifEmpty { listOf(chapter) }
                    repo.addManga(manga, known)
                }
                notify("Глава «${chapter.name}» сохранена офлайн")
            } catch (t: Throwable) {
                Media.removeOfflineChapter(chapter.id)
                if (t is CancellationException) throw t
                notify("Не удалось сохранить главу: ${friendly(t)}")
            } finally {
                activeOfflineDownloads.remove(chapter.id)
                endBusy()
            }
        }
    }

    fun openChapter(manga: Manga, chapter: Chapter, startPage: Int? = null) {
        rememberOrigin()
        chapterPrefetchJob?.cancel()
        if (chapterSwitchJob?.isActive == true) {
            notify("Подожди, пока открывается предыдущая глава")
            return
        }
        chapterSwitchJob = scope.launch {
            beginBusy()
            try {
                openChapterNow(manga, chapter, startPage)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                notify("Глава не открылась: ${friendly(t)}")
            } finally {
                endBusy()
            }
        }
    }

    private suspend fun openChapterNow(manga: Manga, chapter: Chapter, requestedStartPage: Int? = null) {
        val readyPayload = if (prefetchedChapterId == chapter.id) prefetchedPayload else null
        if (readyPayload != null) {
            prefetchedChapterId = null
            prefetchedPayload = null
        }
        val storedOffline = if (readyPayload == null) repo.offlinePayload(chapter.id) else null
        val migratedOffline = storedOffline?.let { saved ->
            withContext(Dispatchers.IO) { Media.migrateLegacyOfflinePayload(chapter.id, saved) }
        }
        if (storedOffline != null && migratedOffline == null) {
            repo.removeOfflinePayload(chapter.id)
            notify("Старая офлайн-копия главы повреждена или удалена. Попробую загрузить её из источника.")
        } else if (storedOffline != null && migratedOffline != storedOffline) {
            repo.saveOfflinePayload(chapter.id, migratedOffline!!)
        }
        val payload = readyPayload ?: migratedOffline ?: run {
            val source = sourceById(chapter.sourceId ?: manga.sourceId)
                ?: throw SourceUnavailable("Источник главы «${chapter.sourceId ?: manga.sourceId}» не подключён и глава не скачана")
            if (source.online && !repo.settings.sourceEnabled(source.id)) {
                throw SourceUnavailable("Глава не сохранена офлайн. Включи источник и скачай её при подключении к интернету.")
            }
            withContext(Dispatchers.IO) { source.load(chapter) }
        }
        if (payload.isEmpty) throw SourceUnavailable("Источник вернул пустую главу: нет страниц или текста")
        if (!repo.inLibrary(manga.id)) {
            val known = chapters.value.filter { it.mangaId == manga.id }.ifEmpty { listOf(chapter) }
            repo.addManga(manga, known)
        }
        repo.manga(manga.id)?.let { stored ->
            if (stored.libraryStatus == LibraryStatus.NONE) repo.setLibraryStatus(manga.id, LibraryStatus.READING)
        }
        val existing = repo.scoreFor(chapter.id)
        val titleMode = TitleReadingMode.fromKey(repo.settings.titleNarrationModes[manga.id])
            ?: TitleReadingMode.PLAIN
        val provider = repo.settings.scoreProvider
        val remoteWanted = provider in setOf(ScoreProvider.AUTO, ScoreProvider.SERVER, ScoreProvider.PRESENTER_AUTO) &&
            repo.settings.scoreServerEnabled &&
            repo.current.account?.has(Privilege.REMOTE_SCORE) == true
        val hasServerScore = existing?.analysisEngine?.startsWith("server:") == true
        val localAiWanted = provider in setOf(ScoreProvider.AUTO, ScoreProvider.OLLAMA, ScoreProvider.PRESENTER_AUTO) &&
            shouldAnalyzeChapterWithAi(
                aiEnabled = repo.settings.aiEnabled,
                contentKind = payload.kind,
                existing = existing,
            )
        val openCodeWanted = provider == ScoreProvider.OPENCODE_AI &&
            titleMode.usesAi &&
            existing?.analysisEngine?.startsWith("opencode-ai:") != true
        val wantsAi = titleMode.usesAi && (
            (remoteWanted && !hasServerScore) || localAiWanted || openCodeWanted
            )
        val initialScore = when {
            !titleMode.usesAi -> rulesScore(chapter, payload, scoreHint(manga))
            provider in setOf(ScoreProvider.PRESENTER, ScoreProvider.OPENCODE_AI, ScoreProvider.PRESENTER_AUTO) ->
                AkkordPresenterScoreComposer.presentationScore(chapter.id, payload, chapter.name, scoreHint(manga))
            provider == ScoreProvider.LOCAL -> rulesScore(chapter, payload, scoreHint(manga))
            else -> existing?.takeIf { it.segments.isNotEmpty() }
                ?: rulesScore(chapter, payload, scoreHint(manga))
        }
        val score = withLocalMusic(initialScore)
        repo.setScore(score)
        val startPosition = (requestedStartPage ?: chapter.lastPageRead)
            .coerceIn(0, (payload.pageCount - 1).coerceAtLeast(0))
        repo.saveReadingPosition(manga.id, chapter.id, startPosition, payload.pageCount, addHistoryEntry = true)
        val list = repo.chaptersOf(manga.id).ifEmpty { chapters.value.filter { it.mangaId == manga.id } }
        val actualChapter = repo.chapter(chapter.id) ?: chapter
        updateLastSavedPage(startPosition)
        readerPosition.value = startPosition
        reader.value = ReaderState(manga, actualChapter, payload, score, list.ifEmpty { listOf(actualChapter) })
        if (!titleMode.usesAi) {
            aiStatus.value = "Режим «Озвучка без ИИ»: используется системная озвучка и локальный алгоритм правил"
        } else if (provider == ScoreProvider.PRESENTER) {
            aiStatus.value = "Akkord: мгновенная партитура для показа"
        } else if (provider == ScoreProvider.PRESENTER_AUTO) {
            aiStatus.value = if (wantsAi) {
                "Akkord Auto: партитура уже есть, уточняю лучшим доступным способом…"
            } else {
                "Akkord Auto: презентационная партитура"
            }
        } else if (provider == ScoreProvider.OPENCODE_AI) {
            aiStatus.value = "OPENCODE AI: партитура для показа готова, уточняю…"
        } else if (provider == ScoreProvider.LOCAL) {
            aiStatus.value = "RULES: выбран локальный алгоритм без нейросети"
        } else if (remoteWanted) {
            aiStatus.value = if (hasServerScore) {
                "SERVER: глава уже размечена серверной партитурой"
            } else {
                "SERVER: запрашиваю партитуру у сервера…"
            }
        } else if (!repo.settings.aiEnabled) {
            aiStatus.value = "RULES: ИИ выключен в настройках; глава будет читаться без нейросетевого анализа"
        } else if (!wantsAi && existing?.analysisEngine?.startsWith("ollama-") == true) {
            aiStatus.value = "AI: глава уже проанализирована ранее · ${existing.analysisEngine.substringBefore(':')}"
        } else if (!wantsAi) {
            aiStatus.value = "RULES: сохранена резервная оценка; доступен повторный анализ AI"
        }
        screen.value = Screen.Reader
        scoreEngine.configure(score, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(startPosition)
        prefetchNextChapter(manga, chapter, list.ifEmpty { listOf(chapter) })

        aiJob?.cancel()
        if (wantsAi) {
            aiJob = scope.launch {
                val analyzed = try {
                    analyzeScore(chapter, manga, payload)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    aiStatus.value = "AI-анализ не завершён: ${friendly(t)}"
                    return@launch
                }
                val enriched = withLocalMusic(analyzed)
                repo.setScore(enriched)
                val current = reader.value
                if (current != null && current.chapter.id == chapter.id) {
                    reader.value = current.copy(score = enriched)
                    if (repo.settings.musicEnabled) {
                        scoreEngine.configure(enriched, true, repo.settings.volume)
                        scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
                    }
                }
            }
        }
    }

    private fun scoreHint(manga: Manga): String = buildString {
        append(manga.title)
        if (manga.description?.isNotBlank() == true) append(". ").append(manga.description)
        if (manga.genres.isNotEmpty()) append(". Жанры: ").append(manga.genres.joinToString(", "))
    }

    private suspend fun analyzeScore(chapter: Chapter, manga: Manga, payload: ChapterPayload): ChapterScore {
        val hint = scoreHint(manga)
        val titleMode = TitleReadingMode.fromKey(repo.settings.titleNarrationModes[manga.id])
            ?: TitleReadingMode.PLAIN
        if (!titleMode.usesAi) {
            aiStatus.value = "Режим «Озвучка без ИИ»: Ollama не запускается"
            return rulesScore(chapter, payload, hint)
        }
        return when (repo.settings.scoreProvider) {
            ScoreProvider.PRESENTER -> {
                aiStatus.value = "Akkord: мгновенная партитура для показа"
                AkkordPresenterScoreComposer.presentationScore(chapter.id, payload, chapter.name, hint)
            }
            ScoreProvider.PRESENTER_AUTO -> {
                requestRemoteScore(chapter, manga, payload)
                    ?: if (repo.settings.aiEnabled) {
                        localAiScore(chapter, manga, payload, hint)
                    } else {
                        aiStatus.value = "Akkord Auto: презентационная партитура"
                        AkkordPresenterScoreComposer.presentationScore(chapter.id, payload, chapter.name, hint)
                    }
            }
            ScoreProvider.LOCAL -> {
                aiStatus.value = "RULES: локальный алгоритм без нейросети"
                rulesScore(chapter, payload, hint)
            }
            ScoreProvider.SERVER -> requestRemoteScore(chapter, manga, payload)
                ?: rulesScore(chapter, payload, hint)
            ScoreProvider.OPENCODE_AI -> {
                aiStatus.value = "OPENCODE AI: запрашиваю партитуру…"
                val settings = repo.settings
                val cliScore = OpenCodeCliClient.analyzeScore(
                    chapterId = chapter.id,
                    payload = payload,
                    chapterName = chapter.name,
                    hint = hint,
                )
                val score = cliScore ?: OpenCodeAiClient.analyzeScore(
                    chapterId = chapter.id,
                    payload = payload,
                    chapterName = chapter.name,
                    hint = hint,
                    endpoint = settings.opencodeEndpoint,
                    model = settings.opencodeModel,
                    apiKey = settings.opencodeApiKey,
                )
                if (score != null) {
                    aiStatus.value = "OPENCODE AI: партитура получена · ${OpenCodeCliClient.lastUsedModel ?: OpenCodeAiClient.lastUsedModel ?: settings.opencodeModel}"
                    score
                } else {
                    aiStatus.value = "OPENCODE AI: ${OpenCodeCliClient.lastError ?: OpenCodeAiClient.lastError ?: "нет ответа"} · презентационная партитура"
                    AkkordPresenterScoreComposer.presentationScore(chapter.id, payload, chapter.name, hint)
                }
            }
            ScoreProvider.OLLAMA -> localAiScore(chapter, manga, payload, hint)
            ScoreProvider.AUTO -> requestRemoteScore(chapter, manga, payload)
                ?: localAiScore(chapter, manga, payload, hint)
        }
    }

    private fun rulesScore(chapter: Chapter, payload: ChapterPayload, hint: String): ChapterScore =
        ScoreComposer.analyzeChapter(chapter.id, payload, chapter.name, hint)

    private suspend fun localAiScore(
        chapter: Chapter,
        manga: Manga,
        payload: ChapterPayload,
        hint: String,
    ): ChapterScore {
        if (!repo.settings.aiEnabled) {
            aiStatus.value = "ИИ выключен в настройках — используется локальный алгоритм без нейросети"
            return rulesScore(chapter, payload, hint)
        }
        aiStatus.value = if (payload.kind == ContentKind.MANGA) {
            "Локальная нейросеть анализирует изображения страниц…"
        } else {
            "Локальная нейросеть анализирует текст главы…"
        }
        val score = ScoreComposer.analyzeChapterWithLocalAi(
            chapter.id,
            payload,
            chapter.name,
            hint,
            repo.settings.aiEndpoint,
            repo.settings.aiModel,
        )
        if (!score.analysisEngine.startsWith("ollama-")) {
            // Ollama может быть не установлена или не запущена. Если рядом есть
            // OpenCode, получаем партитуру через него, а не оставляем главу
            // только на алгоритме правил.
            val fallback = requestOpenCodeScore(chapter, payload, hint)
            if (fallback != null) {
                aiStatus.value = "Ollama недоступна — партитура получена через OpenCode · " +
                    (OpenCodeCliClient.lastUsedModel ?: OpenCodeAiClient.lastUsedModel ?: repo.settings.opencodeModel)
                return fallback
            }
        }
        aiStatus.value = when {
            score.analysisEngine.startsWith("ollama-v2:") || score.analysisEngine.startsWith("ollama-v5:") ->
                "Глава проанализирована: ${LocalAiMoodAnalyzer.lastUsedModel ?: repo.settings.aiModel.ifBlank { "локальная модель" }}"
            payload.kind == ContentKind.MANGA ->
                "Манга: алгоритм правил без нейросети. Оценка только по названию и описанию, изображения не анализировались." +
                    (LocalAiMoodAnalyzer.lastError?.let { " Причина: $it" } ?: "")
            else -> "Нейросеть недоступна — использован алгоритм правил" +
                (LocalAiMoodAnalyzer.lastError?.let { ". Причина: $it" } ?: "")
        }
        return score
    }

    private suspend fun requestOpenCodeScore(
        chapter: Chapter,
        payload: ChapterPayload,
        hint: String,
    ): ChapterScore? {
        val settings = repo.settings
        val cliScore = OpenCodeCliClient.analyzeScore(
            chapterId = chapter.id,
            payload = payload,
            chapterName = chapter.name,
            hint = hint,
        )
        if (cliScore != null) return cliScore
        if (!OpenCodeAiClient.isReachable(settings.opencodeEndpoint, settings.opencodeApiKey)) return null
        return OpenCodeAiClient.analyzeScore(
            chapterId = chapter.id,
            payload = payload,
            chapterName = chapter.name,
            hint = hint,
            endpoint = settings.opencodeEndpoint,
            model = settings.opencodeModel,
            apiKey = settings.opencodeApiKey,
        )
    }

    /**
     * Серверная партитура: сервер присылает структуру, Akkord сам синтезирует
     * и проигрывает её. При любой ошибке возвращает null, чтобы вызывающий код
     * откатился на локальный анализ.
     */
    private suspend fun requestRemoteScore(
        chapter: Chapter,
        manga: Manga,
        payload: ChapterPayload,
    ): ChapterScore? {
        val settings = repo.settings
        if (!settings.scoreServerEnabled) return null
        val account = repo.current.account
        if (account?.has(Privilege.REMOTE_SCORE) != true) {
            aiStatus.value = "Серверные партитуры доступны на тарифах Plus и Pro"
            return null
        }
        if (settings.scoreServerUrl.isBlank()) {
            aiStatus.value = "Укажи адрес сервера партитур в настройках"
            return null
        }
        aiStatus.value = "Серверная партитура: отправляю главу…"
        return runCatching {
            ScoreServerClient.request(
                serverUrl = settings.scoreServerUrl,
                token = account.token,
                chapter = chapter,
                manga = manga,
                payload = payload,
            )
        }.onSuccess { score ->
            aiStatus.value = "Серверная партитура получена: ${score.segments.size} фрагментов · " +
                score.analysisEngine.substringAfter("server:", "server")
        }.onFailure { error ->
            aiStatus.value = "Сервер партитур недоступен: ${friendly(error)}. Продолжаю локальный анализ."
        }.getOrNull()
    }

    /** Мгновенно применяет презентационную партитуру к открытой главе. */
    fun applyPresentationScore() {
        val state = reader.value ?: return
        val score = withLocalMusic(
            AkkordPresenterScoreComposer.presentationScore(
                chapterId = state.chapter.id,
                payload = state.payload,
                chapterName = state.chapter.name,
                hint = scoreHint(state.manga),
            ),
        )
        repo.setScore(score)
        reader.value = state.copy(score = score)
        aiStatus.value = "Akkord: партитура для показа применена"
        if (repo.settings.musicEnabled) {
            scoreEngine.configure(score, true, repo.settings.volume)
            scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
        }
        notify("Akkord: партитура собрана мгновенно")
    }

    fun reanalyzeScore() {        val state = reader.value ?: return
        aiJob?.cancel()
        aiJob = scope.launch {
            try {
                val score = withLocalMusic(analyzeScore(state.chapter, state.manga, state.payload))
                repo.setScore(score)
                val current = reader.value
                if (current != null && current.chapter.id == state.chapter.id) {
                    reader.value = current.copy(score = score)
                    if (repo.settings.musicEnabled) {
                        scoreEngine.configure(score, true, repo.settings.volume)
                        scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
                    }
                }
                notify(
                    when {
                        score.analysisEngine.startsWith("server:") -> "Партитура обновлена сервером"
                        score.analysisEngine.startsWith("ollama-v2:") ||
                            score.analysisEngine.startsWith("ollama-v5:") -> "Партитура обновлена локальной нейросетью"
                        else -> "Партитура обновлена алгоритмом правил (без нейросети)"
                    },
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                notify("Не удалось проанализировать главу: ${friendly(t)}")
            }
        }
    }

    private fun prefetchNextChapter(manga: Manga, current: Chapter, chapterList: List<Chapter>) {
        chapterPrefetchJob?.cancel()
        prefetchedChapterId = null
        prefetchedPayload = null
        val index = chapterList.indexOfFirst { it.id == current.id }
        val next = chapterList.getOrNull(index + 1) ?: return
        if (repo.offlinePayload(next.id) != null) return
        val source = sourceById(next.sourceId ?: manga.sourceId) ?: return
        if (source.online && !repo.settings.sourceEnabled(source.id)) return
        chapterPrefetchJob = scope.launch {
            delay(350)
            val loaded = runCatching { withContext(Dispatchers.IO) { source.load(next) } }.getOrNull() ?: return@launch
            if (loaded.isEmpty) return@launch
            if (reader.value?.chapter?.id == current.id) {
                prefetchedChapterId = next.id
                prefetchedPayload = loaded
            }
        }
    }

    fun openBookmark(manga: Manga, chapter: Chapter) =
        openChapter(manga, chapter, chapter.bookmarkPage ?: chapter.lastPageRead)

    fun toggleCurrentBookmark() {
        val state = reader.value ?: return
        val bookmarked = !state.chapter.bookmark
        val bookmarkPage = readerPosition.value.coerceAtLeast(0)
        val note = if (bookmarked) ReadingIntelligence.bookmarkNote(state.chapter, bookmarkPage, state.payload) else null
        repo.setBookmark(state.chapter.id, bookmarked, bookmarkPage, note)
        val updatedChapter = state.chapter.copy(
            bookmark = bookmarked,
            bookmarkPage = if (bookmarked) bookmarkPage else null,
            bookmarkNote = if (bookmarked) note else null,
        )
        val updatedChapters = state.chapters.map { if (it.id == updatedChapter.id) updatedChapter else it }
        reader.value = state.copy(chapter = updatedChapter, chapters = updatedChapters)
        chapters.value = repo.chaptersOf(state.manga.id).ifEmpty { updatedChapters }
        notify(if (bookmarked) "Глава добавлена в закладки" else "Закладка удалена")
    }

    fun toggleCurrentRead() {
        val state = reader.value ?: return
        setChapterRead(state.chapter, !state.chapter.read)
    }

    fun toggleChapterRead(chapter: Chapter) = setChapterRead(chapter, !chapter.read)

    private fun setChapterRead(chapter: Chapter, read: Boolean) {
        repo.markRead(chapter.id, read)
        val updatedChapter = chapter.copy(read = read)
        val updatedChapters = repo.chaptersOf(chapter.mangaId)
            .ifEmpty { chapters.value.map { if (it.id == updatedChapter.id) updatedChapter else it } }
        chapters.value = updatedChapters
        reader.value = reader.value?.let { state ->
            if (state.chapter.id != updatedChapter.id) state
            else state.copy(
                chapter = updatedChapter,
                chapters = state.chapters.map { if (it.id == updatedChapter.id) updatedChapter else it },
            )
        }
        notify(if (read) "Глава отмечена прочитанной" else "Отметка «прочитано» снята")
    }

    fun setReadingMode(mode: ReadingMode, manga: Manga? = null) {
        val state = reader.value
        if (state != null) {
            val updated = state.manga.copy(readingMode = mode)
            reader.value = state.copy(manga = updated)
            detail.value = updated
            if (repo.inLibrary(updated.id)) repo.setReadingMode(updated.id, mode)
            else repo.applySettings(repo.settings.copy(readingMode = mode))
            return
        }
        val target = manga ?: detail.value
        if (target == null) {
            repo.applySettings(repo.settings.copy(readingMode = mode))
            return
        }
        val updated = target.copy(readingMode = mode)
        detail.value = updated
        if (repo.inLibrary(target.id)) repo.setReadingMode(target.id, mode)
    }

    fun adjustFontSize(delta: Float) {
        val size = (repo.settings.readerFontSize + delta).coerceIn(12f, 34f)
        repo.applySettings(repo.settings.copy(readerFontSize = size))
    }

    fun onPosition(index: Int) {
        val state = reader.value ?: return
        val safeIndex = index.coerceIn(0, (state.payload.pageCount - 1).coerceAtLeast(0))
        readerPosition.value = safeIndex
        scoreEngine.onPosition(safeIndex)
        val previous = lastSavedPage()
        if (safeIndex - previous >= 5 || safeIndex < previous) {
            updateLastSavedPage(safeIndex)
            repo.saveReadingPosition(state.manga.id, state.chapter.id, safeIndex, state.payload.pageCount)
        }
    }

    fun closeReader() {
        val state = reader.value
        leave()
        if (state == null) return
        detail.value = repo.manga(state.manga.id) ?: state.manga
        chapters.value = repo.chaptersOf(state.manga.id).ifEmpty { state.chapters }
        val target = returnScreen
        screen.value = if (target != null && target != Screen.Reader && target !is Screen.MangaDetail) {
            target
        } else Screen.MangaDetail(state.manga.id)
    }

    fun stepChapter(delta: Int) {
        val state = reader.value ?: return
        if (delta == 0) return
        val active = chapterSwitchJob
        if (active?.isActive == true) {
            scope.launch {
                active.join()
                stepChapter(delta)
            }
            return
        }
        val list = repo.chaptersOf(state.manga.id).ifEmpty { state.chapters }
        val index = list.indexOfFirst { it.id == state.chapter.id }
        if (index < 0) {
            notify("Не удалось определить текущую главу в списке")
            return
        }
        val next = list.getOrNull(index + delta) ?: run {
            notify(if (delta > 0) "Это последняя глава" else "Это первая глава")
            return
        }
        repo.saveReadingPosition(state.manga.id, state.chapter.id, readerPosition.value, state.payload.pageCount)
        if (delta > 0 && !state.chapter.read) {
            repo.markRead(state.chapter.id, true)
            val marked = state.chapter.copy(read = true)
            reader.value = state.copy(
                chapter = marked,
                chapters = state.chapters.map { if (it.id == marked.id) marked else it },
            )
        }
        openChapter(state.manga, next)
    }
}


