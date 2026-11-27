package dev.akkord.ui

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.FormatAwareSource
import dev.akkord.data.sources.FormatMetadataSource

internal fun kindForFormat(format: MangaFormat?): ContentKind? = when (format) {
    MangaFormat.BOOK, MangaFormat.NOVEL, MangaFormat.LIGHT_NOVEL -> ContentKind.BOOK
    null -> null
    else -> ContentKind.MANGA
}

internal fun effectiveSearchKind(kindFilter: ContentKind?, formatFilter: MangaFormat?): ContentKind? =
    kindFilter ?: kindForFormat(formatFilter)

internal fun Source.supportsSearchScope(kindFilter: ContentKind?, formatFilter: MangaFormat?): Boolean {
    val kind = effectiveSearchKind(kindFilter, formatFilter)
    if (formatFilter != null && formatFilter in unsupportedFormats) return false
    val mangaFormat = formatFilter in setOf(
        MangaFormat.MANGA, MangaFormat.MANHWA, MangaFormat.MANHUA, MangaFormat.WEBTOON, MangaFormat.COMIC,
    )
    if (mangaFormat && this !is FormatAwareSource && this !is FormatMetadataSource) return false
    return kind == null || kind in kinds
}

internal fun Manga.matchesSearchScope(kindFilter: ContentKind?, formatFilter: MangaFormat?): Boolean {
    val effectiveKind = effectiveSearchKind(kindFilter, formatFilter)
    return (effectiveKind == null || kind == effectiveKind) &&
        (formatFilter == null || format == formatFilter)
}


/** Повторно разрешает автоподгрузку только после реального движения пользователя вверх. */
internal fun shouldRearmAutoLoad(
    previousFirstVisibleIndex: Int,
    currentFirstVisibleIndex: Int,
    isUserScrolling: Boolean,
): Boolean = isUserScrolling && previousFirstVisibleIndex >= 0 &&
    currentFirstVisibleIndex <= previousFirstVisibleIndex - 3

/** Не запускает следующий пакет повторно только из-за того, что список вырос. */
internal fun shouldAutoLoadMore(
    lastVisibleIndex: Int,
    lastItemIndex: Int,
    previousTriggerIndex: Int,
    isUserScrolling: Boolean,
    isBusy: Boolean,
    hasMore: Boolean,
    alreadyTriggeredDuringScroll: Boolean = false,
): Boolean = isUserScrolling && !alreadyTriggeredDuringScroll && !isBusy && hasMore &&
    lastVisibleIndex >= (lastItemIndex - 4).coerceAtLeast(0) &&
    lastVisibleIndex > previousTriggerIndex


internal fun allocateSearchBatchTargets(sourceIds: List<String>, total: Int = 100): Map<String, Int> {
    if (sourceIds.isEmpty() || total <= 0) return emptyMap()
    val base = total / sourceIds.size
    val remainder = total % sourceIds.size
    return sourceIds.mapIndexed { index, id ->
        id to (base + if (index < remainder) 1 else 0)
    }.toMap()
}


/**
 * Делит общий лимит между источниками. Для выбранного формата источники,
 * умеющие фильтровать его на сервере, получают больший вес.
 */
internal fun allocateFormatAwareSearchTargets(
    sources: List<Source>,
    total: Int = 100,
    formatFilter: MangaFormat?,
): Map<String, Int> {
    val unique = sources.distinctBy { it.id }
    if (unique.isEmpty() || total <= 0) return emptyMap()
    val weights = unique.map { source ->
        source.id to when {
            formatFilter == null -> 1
            source is FormatAwareSource -> 4
            source is FormatMetadataSource -> 2
            else -> 1
        }
    }
    val sum = weights.sumOf { it.second }
    val shares = weights.map { (id, weight) ->
        val exact = total.toDouble() * weight / sum
        Triple(id, kotlin.math.floor(exact).toInt(), exact - kotlin.math.floor(exact))
    }
    val result = shares.associate { it.first to it.second }.toMutableMap()
    var remaining = total - result.values.sum()
    shares.sortedWith(compareByDescending<Triple<String, Int, Double>> { it.third }
        .thenByDescending { weights.first { weight -> weight.first == it.first }.second })
        .forEach { share ->
            if (remaining > 0) {
                result[share.first] = (result[share.first] ?: 0) + 1
                remaining--
            }
        }
    return result
}
