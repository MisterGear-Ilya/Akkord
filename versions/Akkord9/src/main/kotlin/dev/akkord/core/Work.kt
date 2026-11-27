package dev.akkord.core

/**
 * Произведение в библиотеке Akkord — агрегат нескольких записей источников.
 *
 * Work не сериализуется намеренно: source-specific Manga/Chapter остаются
 * отдельными persisted-записями, поэтому старые db.json и офлайн-копии
 * совместимы. Work строится как read-model поверх существующих данных.
 */
data class Work(
    /** Стабильный id агрегата: запись, добавленная в библиотеку раньше остальных. */
    val id: String,
    /** Запись, которую приложение выбирает для открытия карточки/продолжения. */
    val primary: Manga,
    /** Все source-specific записи этого произведения, включая primary. */
    val sources: List<Manga>,
) {
    val title: String get() = primary.title
    val kind: ContentKind get() = primary.kind
    val sourceCount: Int get() = sources.size
    val sourceIds: Set<String> get() = sources.mapTo(LinkedHashSet()) { it.sourceId }
    val hasMultipleSources: Boolean get() = sourceCount > 1

    fun source(mangaId: String): Manga? = sources.firstOrNull { it.id == mangaId }
}
