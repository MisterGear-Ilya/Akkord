package dev.akkord.ui

import dev.akkord.data.Repository
import dev.akkord.data.sourceEnabled
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.SourceUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Состояние проверки источника для карточек каталога. */
data class SourceHealth(
    val status: SourceHealthStatus = SourceHealthStatus.UNKNOWN,
    val message: String = "Не проверен",
    val sample: String? = null,
    val checkedAt: Long = 0L,
) {
    val busy: Boolean get() = status == SourceHealthStatus.CHECKING
    val ok: Boolean get() = status == SourceHealthStatus.OK
}

enum class SourceHealthStatus {
    UNKNOWN,
    CHECKING,
    OK,
    DEGRADED,
    EMPTY,
    ERROR,
}

/**
 * Проверяет доступность источников тем же способом, которым их использует
 * каталог: один запрос первой страницы. Результат показывается в UI, а не
 * теряется в логе. Проверки ограничены по параллельности и времени.
 */
internal class SourceHealthCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
) {
    private val _health = MutableStateFlow<Map<String, SourceHealth>>(emptyMap())
    val health: StateFlow<Map<String, SourceHealth>> = _health

    private val jobs = mutableMapOf<String, Job>()
    private val semaphore = Semaphore(4)

    fun state(id: String): SourceHealth = _health.value[id] ?: SourceHealth()

    fun check(source: Source, deep: Boolean = false) {
        if (!repo.settings.sourceEnabled(source.id) && source.online) {
            update(source.id, SourceHealth(
                status = SourceHealthStatus.ERROR,
                message = "Источник выключен в настройках",
                checkedAt = System.currentTimeMillis(),
            ))
            return
        }
        jobs[source.id]?.cancel()
        update(source.id, SourceHealth(
            status = SourceHealthStatus.CHECKING,
            message = when {
                deep -> "Проверяю каталог, главы и страницы…"
                source.online -> "Проверяю каталог…"
                else -> "Проверяю локальную папку…"
            },
        ))
        jobs[source.id] = scope.launch(Dispatchers.IO) {
            semaphore.withPermit {
                val catalogResult = withTimeoutOrNull(if (source.online) 9_000L else 4_000L) {
                    runCatching { source.popular(0) }
                }
                val next = when {
                    catalogResult == null -> SourceHealth(
                        status = SourceHealthStatus.ERROR,
                        message = "Источник не ответил за 9 секунд",
                        checkedAt = System.currentTimeMillis(),
                    )
                    catalogResult.isFailure -> {
                        val error = catalogResult.exceptionOrNull()
                        if (error is CancellationException) throw error
                        SourceHealth(
                            status = SourceHealthStatus.ERROR,
                            message = friendly(error),
                            checkedAt = System.currentTimeMillis(),
                        )
                    }
                    else -> {
                        val items = catalogResult.getOrDefault(emptyList())
                        if (items.isEmpty()) {
                            SourceHealth(
                                status = SourceHealthStatus.EMPTY,
                                message = "Источник отвечает, но каталог пуст",
                                checkedAt = System.currentTimeMillis(),
                            )
                        } else if (!deep) {
                            SourceHealth(
                                status = SourceHealthStatus.OK,
                                message = "Каталог работает · ${items.size} на первой странице",
                                sample = items.firstOrNull()?.title,
                                checkedAt = System.currentTimeMillis(),
                            )
                        } else {
                            deepCheck(source, items.first())
                        }
                    }
                }
                update(source.id, next)
            }
        }
    }

    private suspend fun deepCheck(source: Source, first: dev.akkord.core.Manga): SourceHealth {
        val chaptersResult = withTimeoutOrNull(10_000L) {
            runCatching { source.chapters(first) }
        } ?: return SourceHealth(
            status = SourceHealthStatus.DEGRADED,
            message = "Каталог работает, но главы не ответили за 10 секунд",
            sample = first.title,
            checkedAt = System.currentTimeMillis(),
        )
        if (chaptersResult.isFailure) {
            return SourceHealth(
                status = SourceHealthStatus.DEGRADED,
                message = "Каталог работает, главы: ${friendly(chaptersResult.exceptionOrNull())}",
                sample = first.title,
                checkedAt = System.currentTimeMillis(),
            )
        }
        val chapters = chaptersResult.getOrDefault(emptyList())
        if (chapters.isEmpty()) {
            return SourceHealth(
                status = SourceHealthStatus.DEGRADED,
                message = "Каталог работает, но у первого тайтла нет глав",
                sample = first.title,
                checkedAt = System.currentTimeMillis(),
            )
        }
        val chapter = chapters.first()
        val contentResult = withTimeoutOrNull(14_000L) {
            runCatching { source.load(chapter) }
        } ?: return SourceHealth(
            status = SourceHealthStatus.DEGRADED,
            message = "Каталог и главы работают, страницы не ответили за 14 секунд",
            sample = chapter.name,
            checkedAt = System.currentTimeMillis(),
        )
        if (contentResult.isFailure) {
            return SourceHealth(
                status = SourceHealthStatus.DEGRADED,
                message = "Каталог и главы работают, страницы: ${friendly(contentResult.exceptionOrNull())}",
                sample = chapter.name,
                checkedAt = System.currentTimeMillis(),
            )
        }
        val content = contentResult.getOrNull()
        val empty = content == null || (content.images.isEmpty() && content.blocks.isEmpty())
        return if (empty) {
            SourceHealth(
                status = SourceHealthStatus.DEGRADED,
                message = "Каталог и главы работают, но глава пустая или платная",
                sample = chapter.name,
                checkedAt = System.currentTimeMillis(),
            )
        } else {
            SourceHealth(
                status = SourceHealthStatus.OK,
                message = "Каталог, главы и страницы работают",
                sample = chapter.name,
                checkedAt = System.currentTimeMillis(),
            )
        }
    }

    fun checkAll(sources: List<Source>) {
        sources.filter { it.online || it.id == "local" }.forEach(::check)
    }

    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _health.value = emptyMap()
    }

    private fun update(id: String, value: SourceHealth) {
        _health.value = _health.value + (id to value)
    }

    private fun friendly(error: Throwable?): String {
        if (error == null) return "Неизвестная ошибка"
        if (error is SourceUnavailable) return error.message ?: "Источник недоступен"
        return error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName ?: "Ошибка источника"
    }
}
