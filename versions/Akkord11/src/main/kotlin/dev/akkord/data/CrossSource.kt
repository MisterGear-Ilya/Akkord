package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.HistoryItem
import dev.akkord.core.Manga
import dev.akkord.core.Work

/**
 * Единая библиотека: один тайтл с MangaDex, MangaLib, MangaFire и других
 * источников выглядит как одна карточка.
 *
 * Группировка не удаляет исходные записи: у каждой остаются свои главы,
 * прогресс и офлайн-копии. Наружу показывается «главная» запись (primary), а
 * остальные считаются её источниками.
 *
 * Основания для объединения:
 *  * явные ссылки [Manga.links], которые пользователь создал сам;
 *  * совпадение нормализованного названия/альтернативных названий у тайтлов
 *    одного типа (манга/книга).
 *
 * Похожие, но разные произведения не склеиваются: сравнение названий
 * консервативное и учитывает только сильное совпадение.
 */
data class CrossSourceGroup(
    val members: List<Manga>,
) {
    val primary: Manga get() = members.first()
    val primaryId: String get() = primary.id
    val ids: Set<String> get() = members.mapTo(LinkedHashSet()) { it.id }
    val moreThanOne: Boolean get() = members.size > 1

    /** Ссылки на источники, кроме того, с которого открыта карточка. */
    fun otherSources(): List<Manga> = members.drop(1)

    companion object {
        fun single(manga: Manga) = CrossSourceGroup(listOf(manga))
    }
}

/** Быстрый доступ к группам: по id записи находит её группу и главную запись. */
class CrossSourceIndex(groups: List<CrossSourceGroup>) {
    val groups: List<CrossSourceGroup> = groups
    private val byId: Map<String, CrossSourceGroup> =
        groups.flatMap { group -> group.members.map { it.id to group } }.toMap()
    private val primaryById: Map<String, String> =
        byId.mapValues { it.value.primaryId }

    fun groupFor(mangaId: String): CrossSourceGroup? = byId[mangaId]
    fun primaryFor(mangaId: String): Manga? = byId[mangaId]?.primary
    fun primaryIdFor(mangaId: String): String = primaryById[mangaId] ?: mangaId
    fun isPrimary(mangaId: String): Boolean = byId[mangaId]?.primaryId == mangaId
    fun sourcesFor(mangaId: String): List<Manga> =
        byId[mangaId]?.members?.filter { it.id != byId[mangaId]?.primaryId }.orEmpty()

    /** Доменная модель произведения, агрегирующая исходные записи источников. */
    val works: List<Work> = groups.map { group ->
        val stableId = group.members.minWithOrNull(compareBy<Manga> { it.addedAt }.thenBy { it.id })?.id
            ?: group.primaryId
        Work(stableId, group.primary, group.members)
    }
    private val workBySourceId: Map<String, Work> = works
        .flatMap { work -> work.sources.map { it.id to work } }
        .toMap()

    fun workFor(mangaId: String): Work? = workBySourceId[mangaId]
}

/** Нормализованное название без регистра, пунктуации и лишних пробелов. */
fun normalizeTitleKey(value: String): String = value.lowercase()
    .replace(Regex("[^\\p{L}\\p{N}]+"), "")
    .trim()

/** Достаточно ли названия похожи, чтобы считать их одним произведением. */
fun titlesEquivalent(first: String, second: String): Boolean {
    val a = normalizeTitleKey(first)
    val b = normalizeTitleKey(second)
    if (a.isBlank() || b.isBlank()) return false
    if (a == b) return true
    // Только перестановка слов: «Solo Leveling» и «Leveling Solo». Добавление
    // слов («Solo Leveling: Ragnarok») уже другое произведение, поэтому
    // нечеткое сравнение здесь намеренно не используется.
    val firstTokens = tokens(first)
    val secondTokens = tokens(second)
    return firstTokens.isNotEmpty() && firstTokens == secondTokens
}

fun mangasEquivalent(first: Manga, second: Manga): Boolean {
    if (first.kind != second.kind) return false
    if (second.id in first.separateFrom || first.id in second.separateFrom) return false
    val firstNames = (listOf(first.title) + first.alternateTitles).filter { it.isNotBlank() }
    val secondNames = (listOf(second.title) + second.alternateTitles).filter { it.isNotBlank() }
    return firstNames.any { left -> secondNames.any { right -> titlesEquivalent(left, right) } }
}

/**
 * Возвращает результаты поиска с пользовательскими связями из библиотеки.
 * Это нужно каталогу: API источника не знает о ручном объединении/разделении,
 * поэтому без этого шага поиск мог бы снова склеить намеренно разделённые записи.
 */
fun attachStoredCrossSourceMetadata(
    candidates: List<Manga>,
    savedRecords: List<Manga>,
): List<Manga> {
    val savedById = savedRecords.associateBy { it.id }
    return candidates.map { candidate ->
        val saved = savedById[candidate.id] ?: return@map candidate
        candidate.copy(
            links = (candidate.links + saved.links).distinctBy { it.mangaId },
            separateFrom = (candidate.separateFrom + saved.separateFrom).distinct(),
        )
    }
}

private fun tokens(value: String): Set<String> = value.lowercase()
    .split(Regex("[^\\p{L}\\p{N}]+"))
    .filter { it.length > 1 }
    .toSet()

private class UnionFind(size: Int) {
    private val parent = IntArray(size) { it }
    private val members = Array(size) { linkedSetOf(it) }

    fun find(x: Int): Int {
        var current = x
        while (parent[current] != current) {
            parent[current] = parent[parent[current]]
            current = parent[current]
        }
        return current
    }

    fun union(
        a: Int,
        b: Int,
        canMerge: (Set<Int>, Set<Int>) -> Boolean = { _, _ -> true },
    ): Boolean {
        val rootA = find(a)
        val rootB = find(b)
        if (rootA == rootB) return true
        if (!canMerge(members[rootA], members[rootB])) return false
        parent[rootB] = rootA
        members[rootA].addAll(members[rootB])
        members[rootB].clear()
        return true
    }
}


/**
 * Автоматически объединяем совпадения только между разными источниками.
 * Две одинаково названные записи одного сайта могут быть разными изданиями
 * или дублями каталога; без явной ссылки пользователя их не склеиваем.
 */
private fun unionAcrossSources(indices: List<Int>, mangas: List<Manga>, uf: UnionFind) {
    if (indices.size < 2) return
    for (leftOffset in indices.indices) {
        val leftIndex = indices[leftOffset]
        for (rightOffset in leftOffset + 1 until indices.size) {
            val rightIndex = indices[rightOffset]
            uf.union(leftIndex, rightIndex) { leftGroup, rightGroup ->
                val leftSources = leftGroup.mapTo(HashSet()) { mangas[it].sourceId }
                val rightSources = rightGroup.mapTo(HashSet()) { mangas[it].sourceId }
                val hasDifferentSources = leftSources.any { it !in rightSources } ||
                    rightSources.any { it !in leftSources }
                val hasNoDuplicateSource = leftSources.intersect(rightSources).isEmpty()
                hasDifferentSources && hasNoDuplicateSource && leftGroup.none { leftMember ->
                    rightGroup.any { rightMember ->
                        val first = mangas[leftMember]
                        val second = mangas[rightMember]
                        second.id in first.separateFrom || first.id in second.separateFrom
                    }
                }
            }
        }
    }
}

/**
 * Строит группы тайтлов. Если [enabled] выключено, каждая запись остаётся
 * отдельной — это режим «показывать все источники как есть».
 */
fun groupLibrary(
    mangas: List<Manga>,
    chapters: List<Chapter> = emptyList(),
    history: List<HistoryItem> = emptyList(),
    enabled: Boolean = true,
): CrossSourceIndex {
    if (mangas.isEmpty()) return CrossSourceIndex(emptyList())
    if (!enabled || mangas.size == 1) return CrossSourceIndex(mangas.map { CrossSourceGroup.single(it) })

    val position = mangas.withIndex().associate { it.value.id to it.index }
    val uf = UnionFind(mangas.size)

    // 1. Явные ссылки пользователя — самый надёжный признак. Но ручное
    // разделение всегда сильнее: оно не должно обходиться через цепочку A-C-B.
    mangas.forEachIndexed { index, manga ->
        manga.links.forEach { link ->
            position[link.mangaId]?.takeIf { mangas[it].kind == manga.kind }?.let { linkedIndex ->
                uf.union(index, linkedIndex) { leftGroup, rightGroup ->
                    leftGroup.none { leftMember ->
                        rightGroup.any { rightMember ->
                            val first = mangas[leftMember]
                            val second = mangas[rightMember]
                            second.id in first.separateFrom || first.id in second.separateFrom
                        }
                    }
                }
            }
        }
    }

    // 2. Совпадение названия. Сначала точное по нормализованному ключу,
    // затем консервативное сравнение уже между получившимися группами.
    val byExactKey = LinkedHashMap<String, MutableList<Int>>()
    mangas.forEachIndexed { index, manga ->
        mangaNameKeys(manga).forEach { key ->
            byExactKey.getOrPut("${manga.kind}:$key") { mutableListOf() }.add(index)
        }
    }
    byExactKey.values.forEach { indices ->
        unionAcrossSources(indices, mangas, uf)
    }

    val representatives = mangas.indices.groupBy { uf.find(it) }.values.toList()

    // 3. Равенство набора слов: «Solo Leveling» и «Leveling Solo». Сравнение
    // идёт через индекс, а не попарно, чтобы большая библиотека не тормозила.
    val byTokenSet = LinkedHashMap<String, MutableList<Int>>()
    representatives.forEachIndexed { groupIndex, indices ->
        indices.flatMap { mangaNameTokenKeys(mangas[it]) }.distinct().forEach { key ->
            byTokenSet.getOrPut(key) { mutableListOf() }.add(groupIndex)
        }
    }
    byTokenSet.values.forEach { groupIndices ->
        val representativeIndices = groupIndices.mapNotNull { representatives.getOrNull(it)?.firstOrNull() }
        unionAcrossSources(representativeIndices, mangas, uf)
    }

    val merged = mangas.indices.groupBy { uf.find(it) }.values
    val result = merged.map { indices ->
        val members = indices.map { mangas[it] }
        CrossSourceGroup(sortMembers(members, chapters, history))
    }
    return CrossSourceIndex(result)
}

private fun mangaNameKeys(manga: Manga): List<String> =
    (listOf(manga.title) + manga.alternateTitles)
        .map { normalizeTitleKey(it) }
        .filter { it.isNotBlank() }
        .distinct()

/** Ключи по набору слов: порядок слов не важен, лишние слова — уже другое название. */
private fun mangaNameTokenKeys(manga: Manga): List<String> =
    (listOf(manga.title) + manga.alternateTitles)
        .map { tokens(it) }
        .filter { it.isNotEmpty() }
        .map { "${manga.kind}:${it.sorted().joinToString(" ")}" }
        .distinct()

/**
 * Главная запись группы. Приоритет:
 *  1. источник с самой свежей историей чтения;
 *  2. источник с большим сохранённым прогрессом;
 *  3. раньше добавленная запись, затем стабильный id.
 */
private fun sortMembers(
    members: List<Manga>,
    chapters: List<Chapter>,
    history: List<HistoryItem>,
): List<Manga> {
    val lastHistoryAt = history.groupBy { it.mangaId }
        .mapValues { (_, items) -> items.maxOfOrNull { it.at } ?: 0L }
    val progressScore = chapters.groupBy { it.mangaId }.mapValues { (_, items) ->
        val completed = items.count { it.read }
        val furthestPage = items.maxOfOrNull { it.lastPageRead.coerceAtLeast(0) } ?: 0
        completed.toLong() * 1_000_000L + furthestPage
    }
    return members.sortedWith(
        compareByDescending<Manga> { lastHistoryAt[it.id] ?: 0L }
            .thenByDescending { progressScore[it.id] ?: 0L }
            .thenBy { it.addedAt }
            .thenBy { it.id },
    )
}
