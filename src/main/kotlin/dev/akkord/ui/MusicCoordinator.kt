package dev.akkord.ui

import dev.akkord.audio.AudioController
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.MelodySynth
import dev.akkord.audio.Mood
import dev.akkord.audio.MusicLibrary
import dev.akkord.audio.MusicGenreAnalyzer
import dev.akkord.audio.MusicGenClient
import dev.akkord.audio.MusicTrack
import dev.akkord.audio.ScoreEngine
import dev.akkord.core.Manga
import dev.akkord.data.Media
import dev.akkord.data.Repository
import dev.akkord.data.MusicGenreRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.util.concurrent.TimeUnit
import java.nio.file.WatchKey
import java.nio.file.WatchService
import javax.swing.JFileChooser

private const val MAX_AI_GENRES_PER_SCAN = 40

internal class MusicCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val scoreEngine: ScoreEngine,
    private val reader: MutableStateFlow<ReaderState?>,
    private val readerPosition: MutableStateFlow<Int>,
    private val lastSavedPage: () -> Int,
    private val notify: (String) -> Unit,
) {
    val musicTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
    val musicLibraryStatus = MutableStateFlow("Локальная музыка не подключена")
    val audioPlaybackState = AudioController.state
    private var scanJob: Job? = null
    private var watchJob: Job? = null
    private var watchedRoot: String = ""
    private var scanRequestId = 0L


    fun setMusicEnabled(enabled: Boolean) {
        repo.applySettings(repo.settings.copy(musicEnabled = enabled))
        scoreEngine.setEnabled(enabled)
        if (enabled) scoreEngine.onPosition(lastSavedPage().coerceAtLeast(0))
    }

    fun setVolume(volume: Float) {
        repo.applySettings(repo.settings.copy(volume = volume))
        scoreEngine.setVolume(volume)
    }

    /** Мгновенная громкость во время перетаскивания ползунка — без записи в базу. */
    fun previewVolume(volume: Float) {
        scoreEngine.setVolume(volume)
    }

    fun setMusicCrossfadeMs(value: Int) {
        val clean = value.coerceIn(0, 8_000)
        repo.applySettings(repo.settings.copy(musicCrossfadeMs = clean))
        scoreEngine.setCrossfadeMs(clean)
        notify(if (clean == 0) "Плавный переход отключён" else "Плавный переход: ${clean / 1000f} с")
    }

    fun saveScore(score: ChapterScore) {
        repo.setScore(score)
        val state = reader.value ?: return
        reader.value = state.copy(score = score)
        if (repo.settings.musicEnabled) {
            scoreEngine.configure(score, true, repo.settings.volume)
            scoreEngine.onPosition(lastSavedPage().coerceAtLeast(0))
        }
    }

    fun previewMood(mood: Mood) {
        scope.launch(Dispatchers.Default) {
            runCatching {
                val pcm = MelodySynth.render(mood, 4242)
                AudioController.play(pcm, repo.settings.volume, mood.title, repo.settings.musicCrossfadeMs)
            }.onFailure { error ->
                AudioController.reportError("Аудиовыход недоступен: ${error.message ?: "нет устройства"}")
            }
        }
    }

    fun stopPreview() {
        AudioController.stop()
    }

    fun toggleAudioPause() {
        AudioController.togglePause()
    }

    // ------------------------------------------------------ локальная музыка

    /**
     * Папка с личными треками. Akkord не копирует файлы и не отправляет их
     * в сеть: он только запоминает путь и проигрывает их локально.
     */
    fun pickMusicLibraryFolder() {
        val chooser = JFileChooser(File(repo.settings.musicLibraryRoot.ifBlank { Media.root.toString() }))
        chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        chooser.dialogTitle = "Папка с музыкой для чтения"
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            val dir = chooser.selectedFile.absolutePath
            repo.applySettings(repo.settings.copy(musicLibraryRoot = dir))
            notify("Музыкальная библиотека: $dir")
            rescanMusicLibrary()
        }
    }

    fun rescanMusicLibrary(silent: Boolean = false) {
        scanJob?.cancel()
        scanJob = null
        val requestId = ++scanRequestId
        val root = repo.settings.musicLibraryRoot.trim()
        if (root.isNotBlank()) startMusicWatcher(root)
        if (root.isBlank()) {
            musicTracks.value = emptyList()
            musicLibraryStatus.value = "Папка с музыкой не выбрана"
            if (!silent) notify("Сначала выбери папку с музыкой")
            return
        }
        scanJob = scope.launch {
            musicLibraryStatus.value = "Сканирую музыку…"
            try {
                val previousPaths = musicTracks.value.mapTo(hashSetOf()) { it.path }
                val scanned = withContext(Dispatchers.IO) { MusicLibrary.scan(root) }
                if (requestId != scanRequestId) return@launch
                clearLibraryAssignments(previousPaths)
                val tracks = scanned.map { track ->
                    repo.musicGenre(track.path, track.fingerprint)?.let { cached ->
                        track.copy(
                            genre = cached.genre,
                            genreSource = "ИИ · ${cached.model.ifBlank { "Ollama" }}",
                            genreConfidence = cached.confidence,
                            genreSubgenre = cached.subgenre,
                        )
                    } ?: run {
                        val quick = MusicGenreAnalyzer.fallback(track)
                        if (quick != null && track.genre.isNullOrBlank()) {
                            track.copy(
                                genre = quick.genre,
                                genreSource = "Правила",
                                genreConfidence = quick.confidence,
                                genreSubgenre = quick.subgenre,
                            )
                        } else {
                            track
                        }
                    }
                }
                musicTracks.value = tracks
                val waitingForAi = tracks.count { repo.musicGenre(it.path, it.fingerprint) == null }
                musicLibraryStatus.value = when {
                    tracks.isEmpty() ->
                        "В папке не найдено аудиофайлов (mp3, wav, ogg, aiff, au)"
                    else ->
                        "Треков: ${tracks.size} · ИИ: ${tracks.count { it.genreSource.startsWith("ИИ") }} · ID3: ${tracks.count { it.genreSource == "ID3" }} · ждут анализа: $waitingForAi"
                }
                if (repo.settings.useLocalMusic) applyLibraryToCurrentScore()
                if (repo.settings.aiEnabled && waitingForAi > 0) {
                    analyzeMissingGenres(requestId, tracks)
                } else if (!repo.settings.aiEnabled && waitingForAi > 0) {
                    musicLibraryStatus.value += " · включи Ollama для автоматической классификации"
                }
                if (!silent) notify(musicLibraryStatus.value)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (requestId == scanRequestId) {
                    musicLibraryStatus.value = "Не удалось просканировать музыку: ${t.message ?: t::class.simpleName}"
                    if (!silent) notify(musicLibraryStatus.value)
                }
            } finally {
                if (requestId == scanRequestId) scanJob = null
            }
        }
    }

    /** Следит за выбранной папкой: новый скачанный трек автоматически попадает в сканирование. */
    private fun startMusicWatcher(root: String) {
        if (watchedRoot == root && watchJob?.isActive == true) return
        watchJob?.cancel()
        watchedRoot = root
        watchJob = scope.launch(Dispatchers.IO) {
            val base = runCatching { Paths.get(root).toAbsolutePath().normalize() }.getOrNull() ?: return@launch
            if (!Files.isDirectory(base)) return@launch
            val watcher = runCatching { FileSystems.getDefault().newWatchService() }.getOrNull() ?: return@launch
            val keys = linkedMapOf<WatchKey, Path>()

            fun registerDirectory(directory: Path) {
                runCatching {
                    val key = directory.register(watcher, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY)
                    keys[key] = directory
                }
            }

            fun registerTree(directory: Path) {
                runCatching {
                    Files.walk(directory).use { stream ->
                        stream.filter { Files.isDirectory(it) }.forEach(::registerDirectory)
                    }
                }
            }

            try {
                registerTree(base)
                while (isActive) {
                    val key = watcher.poll(1, TimeUnit.SECONDS) ?: continue
                    val directory = keys[key]
                    var changed = false
                    for (event in key.pollEvents()) {
                        if (event.kind() == OVERFLOW) {
                            changed = true
                            continue
                        }
                        val relative = event.context() as? Path ?: continue
                        val affected = directory?.resolve(relative) ?: continue
                        if (event.kind() == ENTRY_CREATE && Files.isDirectory(affected)) {
                            registerTree(affected)
                            changed = true
                        } else if (affected.fileName.toString().substringAfterLast('.', "").lowercase() in MusicLibrary.audioExtensions) {
                            changed = true
                        }
                    }
                    if (!key.reset()) keys.remove(key)
                    if (changed) {
                        // Даём загрузчику дописать файл и объединяем серию событий в один перескан.
                        delay(1_200)
                        while (true) {
                            val queued = watcher.poll() ?: break
                            queued.pollEvents()
                            if (!queued.reset()) keys.remove(queued)
                        }
                        if (isActive && repo.settings.musicLibraryRoot.trim() == root) {
                            rescanMusicLibrary(silent = true)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            } finally {
                runCatching { watcher.close() }
                if (watchedRoot == root) watchedRoot = ""
            }
        }
    }

    private suspend fun analyzeMissingGenres(requestId: Long, sourceTracks: List<MusicTrack>) {
        val pending = sourceTracks.filter { repo.musicGenre(it.path, it.fingerprint) == null }
            .sortedByDescending { it.fingerprint.substringAfter(':').toLongOrNull() ?: 0L }
            .take(MAX_AI_GENRES_PER_SCAN)
        if (pending.isEmpty()) return
        var completed = 0
        var failed = 0
        for ((index, track) in pending.withIndex()) {
            if (requestId != scanRequestId) return
            if (!repo.settings.aiEnabled) {
                musicLibraryStatus.value = "ИИ-анализ остановлен; доступные ID3-жанры сохранены"
                return
            }
            musicLibraryStatus.value = "ИИ анализирует музыку: ${index + 1}/${pending.size} · ${track.title}"
            val settings = repo.settings
            val result = withContext(Dispatchers.IO) {
                MusicGenreAnalyzer.analyze(File(track.path), settings.aiEndpoint, settings.aiModel)
            }
            if (requestId != scanRequestId) return
            if (result == null) {
                failed++
                if (MusicGenreAnalyzer.lastError?.contains("Ollama", ignoreCase = true) == true) break
                continue
            }
            repo.saveMusicGenre(
                track.path,
                MusicGenreRecord(
                    fingerprint = track.fingerprint,
                    genre = result.genre,
                    subgenre = result.subgenre,
                    confidence = result.confidence,
                    model = result.model,
                ),
            )
            musicTracks.value = musicTracks.value.map { current ->
                if (current.path == track.path) current.copy(
                    genre = result.genre,
                    genreSource = "ИИ · ${result.model}",
                    genreConfidence = result.confidence,
                    genreSubgenre = result.subgenre,
                ) else current
            }
            completed++
        }
        if (requestId != scanRequestId) return
        val genres = musicTracks.value.count { !it.genre.isNullOrBlank() }
        val remaining = musicTracks.value.count { repo.musicGenre(it.path, it.fingerprint) == null }
        val summary = "ИИ определил жанр: $completed · с жанром: $genres/${musicTracks.value.size}"
        musicLibraryStatus.value = when {
            failed > 0 -> "$summary · ошибок: $failed" +
                (MusicGenreAnalyzer.lastError?.let { " · ${it.take(130)}" } ?: "")
            remaining > 0 -> "$summary · в очереди: $remaining; нажми «Пересканировать» для следующей партии"
            else -> summary
        }
        if (repo.settings.useLocalMusic) applyLibraryToCurrentScore()
    }

    fun clearMusicLibrary() {
        scanRequestId++
        scanJob?.cancel()
        scanJob = null
        watchJob?.cancel()
        watchJob = null
        watchedRoot = ""
        val previousPaths = musicTracks.value.mapTo(hashSetOf()) { it.path }
        repo.applySettings(repo.settings.copy(musicLibraryRoot = ""))
        musicTracks.value = emptyList()
        clearLibraryAssignments(previousPaths)
        musicLibraryStatus.value = "Папка с музыкой не выбрана"
        notify("Локальная музыкальная библиотека очищена")
    }

    fun setUseLocalMusic(enabled: Boolean) {
        val previousPaths = musicTracks.value.mapTo(hashSetOf()) { it.path }
        repo.applySettings(repo.settings.copy(useLocalMusic = enabled))
        if (!enabled) {
            clearLibraryAssignments(previousPaths)
            return
        }
        if (repo.settings.musicLibraryRoot.isNotBlank() && musicTracks.value.isEmpty()) {
            rescanMusicLibrary(silent = true)
        } else {
            applyLibraryToCurrentScore()
        }
    }

    /** Генерирует короткую оригинальную петлю для текущей сцены через локальный MusicGen bridge. */
    fun generateMusicForCurrentScene() {
        val state = reader.value
        val segment = state?.score?.segmentAt(readerPosition.value.coerceAtLeast(0))
        if (state == null || segment == null) {
            notify("Сначала открой главу и выбери фрагмент партитуры")
            return
        }
        val root = repo.settings.musicLibraryRoot.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(Media.root.toFile(), "generated-music")
        val output = File(root, "Akkord Generated")
        val energy = (segment.gain / 1.15f).coerceIn(0.08f, 1f)
        val profile = dev.akkord.audio.MusicProfiles.forScene(segment.mood, energy)
        val prompt = "Instrumental background music for a reading scene. " +
            "Mood: ${segment.mood.title}. ${segment.mood.hint}. " +
            "Target tempo ${profile.targetBpm} BPM. Energy ${(energy * 100).toInt()} percent. " +
            "Cinematic, emotionally coherent, no vocals, no speech, seamless loop, " +
            "clean arrangement suitable under narration."
        scope.launch {
            musicLibraryStatus.value = "MusicGen создаёт композицию для сцены…"
            runCatching {
                MusicGenClient.generate("http://127.0.0.1:7861", prompt, output, 12)
            }.onSuccess { file ->
                val current = reader.value ?: return@onSuccess
                val position = readerPosition.value.coerceAtLeast(0)
                val updated = current.score.copy(segments = current.score.segments.map { item ->
                    if (item.fromBlock == segment.fromBlock && item.toBlock == segment.toBlock)
                        item.copy(audioFile = file.absolutePath, libraryAssigned = false)
                    else item
                })
                repo.setScore(updated)
                reader.value = current.copy(score = updated)
                scoreEngine.configure(updated, repo.settings.musicEnabled, repo.settings.volume)
                scoreEngine.onPosition(position)
                musicLibraryStatus.value = "MusicGen готов: ${file.name}"
                notify("Оригинальная музыка создана и назначена текущей сцене")
            }.onFailure { error ->
                musicLibraryStatus.value = "MusicGen недоступен: ${error.message ?: error::class.simpleName}"
                notify(musicLibraryStatus.value)
            }
        }
    }

    /** Ручной жанр: пользовательский выбор важнее ID3 и локальной эвристики. */
    fun setTrackGenre(track: MusicTrack, genre: String, subgenre: String) {
        val cleanGenre = genre.trim().take(64)
        if (cleanGenre.isBlank()) {
            notify("Жанр не может быть пустым")
            return
        }
        val cleanSubgenre = subgenre.trim().take(64)
        repo.saveMusicGenre(
            track.path,
            MusicGenreRecord(
                fingerprint = track.fingerprint,
                genre = cleanGenre,
                subgenre = cleanSubgenre,
                confidence = 1f,
                model = "manual",
            ),
        )
        musicTracks.value = musicTracks.value.map { current ->
            if (current.path == track.path) {
                current.copy(
                    genre = cleanGenre,
                    genreSource = "Вручную",
                    genreConfidence = 1f,
                    genreSubgenre = cleanSubgenre,
                )
            } else {
                current
            }
        }
        if (repo.settings.useLocalMusic) applyLibraryToCurrentScore()
        notify("Жанр сохранён: $cleanGenre")
    }

    fun previewTrack(track: MusicTrack) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                AudioController.playFile(
                    File(track.path),
                    repo.settings.volume,
                    track.title,
                    repo.settings.musicCrossfadeMs,
                    loop = true,
                )
            }.onFailure {
                val message = "Не удалось проиграть «${track.title}»: ${it.message}"
                AudioController.reportError(message)
                notify(message)
            }
        }
    }

    fun withLocalMusic(score: ChapterScore): ChapterScore {
        if (!repo.settings.useLocalMusic) return score
        val tracks = musicTracks.value
        return if (tracks.isEmpty()) score else MusicLibrary.apply(markLegacyAssignments(score), tracks)
    }

    /** Старые версии не помечали автоматические файлы; распознаём их по корню библиотеки. */
    private fun markLegacyAssignments(score: ChapterScore): ChapterScore {
        val root = runCatching {
            Paths.get(repo.settings.musicLibraryRoot).toAbsolutePath().normalize()
        }.getOrNull() ?: return score
        var changed = false
        val segments = score.segments.map { segment ->
            val path = segment.audioFile?.let { runCatching { Paths.get(it).toAbsolutePath().normalize() }.getOrNull() }
            if (!segment.libraryAssigned && path != null && path.startsWith(root)) {
                changed = true
                segment.copy(libraryAssigned = true)
            } else {
                segment
            }
        }
        return if (changed) score.copy(segments = segments) else score
    }

    /** Убирает только файлы, назначенные библиотекой; ручной выбор остаётся нетронутым. */
    private fun clearLibraryAssignments(paths: Set<String>) {
        if (paths.isEmpty()) return
        val state = reader.value ?: return
        val cleaned = state.score.copy(
            segments = state.score.segments.map { segment ->
                if (segment.libraryAssigned && segment.audioFile != null && segment.audioFile in paths) {
                    segment.copy(audioFile = null, libraryAssigned = false)
                } else {
                    segment
                }
            },
        )
        if (cleaned == state.score) return
        repo.setScore(cleaned)
        reader.value = state.copy(score = cleaned)
        scoreEngine.configure(cleaned, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
    }

    /** Треки могли догрузиться после открытия главы — обновляем текущую партитуру. */
    private fun applyLibraryToCurrentScore() {
        val state = reader.value ?: return
        val tracks = musicTracks.value
        if (!repo.settings.useLocalMusic || tracks.isEmpty()) return
        val enriched = MusicLibrary.apply(markLegacyAssignments(state.score), tracks)
        if (enriched == state.score) return
        repo.setScore(enriched)
        reader.value = state.copy(score = enriched)
        scoreEngine.configure(enriched, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
    }


}
