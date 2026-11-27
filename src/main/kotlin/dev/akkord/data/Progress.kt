package dev.akkord.data

import dev.akkord.core.Chapter
import kotlin.math.roundToInt

/**
 * Где пользователь остановился. Одна структура для библиотеки, карточки тайтла,
 * истории и верхней панели читалки — чтобы везде были одни и те же цифры.
 */
data class ReadingProgress(
    val mangaId: String,
    val chapterId: String?,
    val chapterName: String?,
    val chapterNumber: Double,
    val chapterIndex: Int,
    val chapterCount: Int,
    val page: Int,
    val pages: Int,
    val chapterPercent: Int,
    val overallPercent: Int,
    val readChapters: Int,
    val started: Boolean,
) {
    val hasProgress: Boolean
        get() = started

    val chapterLabel: String
        get() = chapterName?.takeIf { it.isNotBlank() } ?: "Глава ${chapterIndex + 1}"

    val positionLabel: String
        get() = when {
            pages > 0 -> "стр. ${(page + 1).coerceIn(1, pages)} из $pages"
            page > 0 -> "позиция ${page + 1}"
            else -> "начало"
        }

    val percentLabel: String
        get() = when {
            pages > 0 -> "$chapterPercent%"
            chapterCount > 0 -> "$overallPercent%"
            else -> ""
        }

    /** «остановился на: Глава 3 · стр. 12 из 40 · 30%» */
    val summary: String
        get() = buildString {
            append("остановился на: ").append(chapterLabel)
            append(" · ").append(positionLabel)
            if (percentLabel.isNotEmpty()) append(" · ").append(percentLabel)
        }

    /** Короткая подпись для карточки: «гл. 3 · 30%». */
    val short: String
        get() = buildString {
            if (chapterNumber >= 0) append("гл. ").append(trimNumber(chapterNumber))
            else append("гл. ").append(chapterIndex + 1)
            if (percentLabel.isNotEmpty()) append(" · ").append(percentLabel)
        }
}

fun progressOf(state: AppState, mangaId: String): ReadingProgress {
    val chapters = state.chapters
        .filter { it.mangaId == mangaId }
        .sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    if (chapters.isEmpty()) {
        return ReadingProgress(mangaId, null, null, -1.0, 0, 0, 0, 0, 0, 0, 0, false)
    }
    val historyChapterId = state.history.firstOrNull { it.mangaId == mangaId }?.chapterId
    // Если сохранённая глава уже дочитана, показываем следующую непрочитанную:
    // именно её откроет «Продолжить», и подпись не должна обещать перечитывание.
    val historyChapter = historyChapterId?.let { id -> chapters.firstOrNull { it.id == id } }
    val lastStopped = chapters.lastOrNull { it.lastPageRead > 0 || it.read }
    val last = resumeTarget(chapters, historyChapter ?: lastStopped) ?: chapters.first()
    val index = chapters.indexOf(last).coerceAtLeast(0)
    val pages = last.pageCount.coerceAtLeast(0)
    val page = last.lastPageRead.coerceIn(0, (pages - 1).coerceAtLeast(0))
    val chapterPercent = if (pages > 0) {
        (((page + 1).toDouble() / pages) * 100).roundToInt().coerceIn(0, 100)
    } else {
        0
    }
    val overall = if (pages > 0) {
        ((index + (page + 1).toDouble() / pages) / chapters.size * 100)
            .roundToInt().coerceIn(0, 100)
    } else {
        (index.toDouble() / chapters.size * 100).roundToInt().coerceIn(0, 100)
    }
    return ReadingProgress(
        mangaId = mangaId,
        chapterId = last.id,
        chapterName = last.name,
        chapterNumber = last.number,
        chapterIndex = index,
        chapterCount = chapters.size,
        page = page,
        pages = pages,
        chapterPercent = chapterPercent,
        overallPercent = overall,
        readChapters = chapters.count { it.read },
        started = historyChapterId != null || chapters.any { it.lastPageRead > 0 || it.read },
    )
}

/** Текущая глава для «продолжить»: недочитанная, иначе первая непрочитанная. */
fun resumeChapter(chapters: List<Chapter>): Chapter? {
    if (chapters.isEmpty()) return null
    val sorted = chapters.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    return sorted.firstOrNull { !it.read }
        ?: sorted.lastOrNull { it.lastPageRead > 0 }
        ?: sorted.first()
}

/**
 * Что открыть по «Продолжить», если история указывает на конкретную главу.
 *
 * Если сохранённая глава уже дочитана, нельзя открывать её снова с последней
 * страницы: пользователь ждёт следующую. Поэтому берём ближайшую непрочитанную
 * после сохранённой, затем любую непрочитанную, и только потом — сохранённую.
 */
fun resumeTarget(chapters: List<Chapter>, saved: Chapter?): Chapter? {
    if (chapters.isEmpty()) return null
    val sorted = chapters.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    val savedIndex = saved?.let { current -> sorted.indexOfFirst { it.id == current.id } } ?: -1
    if (saved != null && savedIndex >= 0 && !saved.read) return saved
    val afterSaved = if (savedIndex >= 0) sorted.drop(savedIndex + 1) else emptyList()
    return afterSaved.firstOrNull { !it.read }
        ?: sorted.firstOrNull { !it.read }
        ?: saved
        ?: sorted.lastOrNull { it.lastPageRead > 0 }
        ?: sorted.first()
}

private fun trimNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
