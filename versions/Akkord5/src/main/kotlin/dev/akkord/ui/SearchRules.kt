package dev.akkord.ui

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.Source

internal fun kindForFormat(format: MangaFormat?): ContentKind? = when (format) {
    MangaFormat.BOOK, MangaFormat.NOVEL, MangaFormat.LIGHT_NOVEL -> ContentKind.BOOK
    null -> null
    else -> ContentKind.MANGA
}

internal fun effectiveSearchKind(kindFilter: ContentKind?, formatFilter: MangaFormat?): ContentKind? =
    kindFilter ?: kindForFormat(formatFilter)

internal fun Source.supportsSearchScope(kindFilter: ContentKind?, formatFilter: MangaFormat?): Boolean {
    val kind = effectiveSearchKind(kindFilter, formatFilter)
    return kind == null || kind in kinds
}

internal fun Manga.matchesSearchScope(kindFilter: ContentKind?, formatFilter: MangaFormat?): Boolean {
    val effectiveKind = effectiveSearchKind(kindFilter, formatFilter)
    return (effectiveKind == null || kind == effectiveKind) &&
        (formatFilter == null || format == formatFilter)
}
