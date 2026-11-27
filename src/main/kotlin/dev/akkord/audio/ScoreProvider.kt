package dev.akkord.audio

import kotlinx.serialization.Serializable

/**
 * Кто выбирает партитуру главы.
 *
 * PRESENTER — встроенный презентационный композитор: отвечает мгновенно, не
 * требует Ollama и не ходит в сеть. Нужен, когда показываешь приложение и
 * нельзя ждать локальную модель.
 */
@Serializable
enum class ScoreProvider(
    val label: String,
    val short: String,
    val description: String,
) {
    AUTO(
        "Авто",
        "AUTO",
        "Сервер → Ollama → правила. Лучший доступный вариант.",
    ),
    PRESENTER(
        "Akkord",
        "PRESENTER",
        "Мгновенная презентационная партитура: быстрый кинематографичный ряд без Ollama.",
    ),
    PRESENTER_AUTO(
        "Akkord Auto",
        "PRESENTER_AUTO",
        "Сначала мгновенная партитура, затем уточнение через сервер или Ollama.",
    ),
    LOCAL(
        "Правила",
        "RULES",
        "Мгновенный локальный анализ текста и метаданных, без нейросети.",
    ),
    OLLAMA(
        "Ollama",
        "OLLAMA",
        "Локальная нейросеть: точнее, но требует запущенную модель.",
    ),
    SERVER(
        "Сервер",
        "SERVER",
        "Партитура с сервера Akkord; нужен аккаунт Plus/Pro и адрес сервера.",
    ),
}

