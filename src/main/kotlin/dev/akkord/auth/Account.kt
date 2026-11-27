package dev.akkord.auth

import kotlinx.serialization.Serializable

/** Привилегии аккаунта. Сервер может выдать их по отдельности, не только по тарифу. */
@Serializable
enum class Privilege(
    val title: String,
    val description: String,
) {
    REMOTE_SCORE(
        "Серверные партитуры",
        "Akkord отправляет главу на сервер и получает готовую партитуру.",
    ),
    CLOUD_SYNC(
        "Облачная синхронизация",
        "Прогресс, закладки и настройки доступны на других устройствах.",
    ),
    PRIORITY_AI(
        "Приоритетный ИИ",
        "Более быстрая очередь и большие лимиты анализа.",
    ),
    MUSIC_GENERATION(
        "Генерация музыки",
        "Серверная генерация уникальных треков под сцену.",
    ),
}

@Serializable
enum class AccountTier(
    val label: String,
    val rank: Int,
    val defaultPrivileges: Set<Privilege>,
) {
    GUEST("Гость", 0, emptySet()),
    FREE("Free", 1, emptySet()),
    PLUS("Plus", 2, setOf(Privilege.REMOTE_SCORE, Privilege.PRIORITY_AI)),
    PRO(
        "Pro",
        3,
        setOf(
            Privilege.REMOTE_SCORE,
            Privilege.CLOUD_SYNC,
            Privilege.PRIORITY_AI,
            Privilege.MUSIC_GENERATION,
        ),
    ),
}

/**
 * Локальная копия профиля. Пароль никогда не сохраняется: только токен,
 * выданный сервером аккаунтов (или локальным демо-входом).
 */
@Serializable
data class Account(
    val id: String = "",
    val email: String = "",
    val displayName: String = "",
    val tier: AccountTier = AccountTier.GUEST,
    val token: String = "",
    /** 0 — бессрочно. Иначе Unix-время в миллисекундах. */
    val expiresAt: Long = 0L,
    /** Дополнительные привилегии, выданные сервером сверх тарифа. */
    val privileges: Set<Privilege> = emptySet(),
) {
    val signedIn: Boolean get() = id.isNotBlank() && token.isNotBlank()

    val expired: Boolean get() = expiresAt > 0L && expiresAt <= System.currentTimeMillis()

    val activeTier: AccountTier get() = if (expired) AccountTier.GUEST else tier

    val effectivePrivileges: Set<Privilege>
        get() = if (!signedIn || expired) emptySet() else privileges + activeTier.defaultPrivileges

    fun has(privilege: Privilege): Boolean = privilege in effectivePrivileges

    val title: String
        get() = displayName.ifBlank {
            email.substringBefore('@').ifBlank { if (signedIn) "Читатель" else "Гость" }
        }

    val initials: String
        get() = title.trim().split(' ', ' ', '.', '-', '_')
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "A" }
}
