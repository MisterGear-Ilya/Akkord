package dev.akkord.ui

import dev.akkord.audio.AudioEngine
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.MelodySynth
import dev.akkord.audio.Mood
import dev.akkord.audio.MusicLibrary
import dev.akkord.audio.MusicTrack
import dev.akkord.audio.ScoreEngine
import dev.akkord.core.Manga
import dev.akkord.data.Media
import dev.akkord.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.JFileChooser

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
    private var scanJob: Job? = null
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
                AudioEngine.play(pcm, repo.settings.volume, mood.title, repo.settings.musicCrossfadeMs)
            }
        }
    }

    fun stopPreview() {
        AudioEngine.stop()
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
                val tracks = withContext(Dispatchers.IO) { MusicLibrary.scan(root) }
                if (requestId != scanRequestId) return@launch
                clearLibraryAssignments(previousPaths)
                musicTracks.value = tracks
                musicLibraryStatus.value = when {
                    tracks.isEmpty() ->
                        "В папке не найдено аудиофайлов (mp3, wav, ogg, aiff, au)"
                    else ->
                        "Треков: ${tracks.size} · классифицировано: ${tracks.count { it.mood != null }} · с BPM: ${tracks.count { it.bpm != null }}"
                }
                if (!silent) notify(musicLibraryStatus.value)
                if (repo.settings.useLocalMusic) applyLibraryToCurrentScore()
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

    fun clearMusicLibrary() {
        scanRequestId++
        scanJob?.cancel()
        scanJob = null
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

    fun previewTrack(track: MusicTrack) {
        scope.launch(Dispatchers.Default) {
            runCatching { AudioEngine.load(File(track.path)) }
                .onSuccess { pcm -> AudioEngine.play(pcm, repo.settings.volume, track.title, repo.settings.musicCrossfadeMs) }
                .onFailure { notify("Не удалось проиграть «${track.title}»: ${it.message}") }
        }
    }

    fun withLocalMusic(score: ChapterScore): ChapterScore {
        if (!repo.settings.useLocalMusic) return score
        val tracks = musicTracks.value
        return if (tracks.isEmpty()) score else MusicLibrary.apply(score, tracks)
    }

    /** Убирает только файлы, назначенные библиотекой; ручной выбор остаётся нетронутым. */
    private fun clearLibraryAssignments(paths: Set<String>) {
        if (paths.isEmpty()) return
        val state = reader.value ?: return
        val cleaned = state.score.copy(
            segments = state.score.segments.map { segment ->
                if (segment.audioFile != null && segment.audioFile in paths) segment.copy(audioFile = null) else segment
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
        val enriched = MusicLibrary.apply(state.score, tracks)
        if (enriched == state.score) return
        repo.setScore(enriched)
        reader.value = state.copy(score = enriched)
        scoreEngine.configure(enriched, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
    }


}
