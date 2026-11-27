@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.akkord.ui

import androidx.compose.ui.text.font.FontFamily
import java.awt.GraphicsEnvironment

/**
 * Системные шрифты подбираются один раз при старте.
 *
 * Akkord сознательно не тащит в дистрибутив тяжёлые веб-шрифты: на Windows,
 * macOS и Linux достаточно хороших системных семейств. Для заголовков и книг
 * берём антикву (Georgia / Palatino / Noto Serif), для интерфейса — гротеск
 * (Segoe UI / SF / Inter / Noto Sans). Это даёт «редакционный» характер без
 * проблем с лицензиями и без ожидания загрузки шрифтов.
 */
private object FontPicker {
    private val available: Set<String> by lazy {
        runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment()
                .availableFontFamilyNames
                .mapTo(HashSet()) { it.trim() }
        }.getOrDefault(emptySet())
    }

    fun pick(candidates: List<String>, fallback: FontFamily): FontFamily {
        val name = candidates.firstOrNull { candidate ->
            available.any { it.equals(candidate, ignoreCase = true) }
        } ?: return fallback
        val exact = available.firstOrNull { it.equals(name, ignoreCase = true) } ?: name
        return runCatching { FontFamily(exact) }.getOrDefault(fallback)
    }
}

/** Антиква для крупных заголовков, обложек и длинного чтения. */
val DisplayFont: FontFamily by lazy {
    FontPicker.pick(
        listOf(
            "Georgia",
            "Iowan Old Style",
            "Palatino Linotype",
            "Book Antiqua",
            "Noto Serif",
            "Source Serif Pro",
            "DejaVu Serif",
            "Liberation Serif",
        ),
        FontFamily.Serif,
    )
}

/** Нейтральный гротеск для навигации, форм и служебных подписей. */
val UiFont: FontFamily by lazy {
    FontPicker.pick(
        listOf(
            "Segoe UI Variable Text",
            "Segoe UI",
            "SF Pro Text",
            "Inter",
            "Noto Sans",
            "Source Sans Pro",
            "DejaVu Sans",
            "Liberation Sans",
        ),
        FontFamily.SansSerif,
    )
}

/** Плотный выразительный шрифт для аниме-режима: заголовки и крупные цифры. */
val AnimeFont: FontFamily by lazy {
    FontPicker.pick(
        listOf(
            "Bahnschrift SemiBold",
            "Bahnschrift",
            "Segoe UI Black",
            "Arial Black",
            "Impact",
            "Noto Sans Black",
        ),
        UiFont,
    )
}

/** Моноширинный шрифт для горячих клавиш и технических подписей. */
val MonoFont: FontFamily by lazy {
    FontPicker.pick(
        listOf(
            "Cascadia Mono",
            "Cascadia Code",
            "Consolas",
            "SF Mono",
            "JetBrains Mono",
            "Noto Sans Mono",
            "DejaVu Sans Mono",
        ),
        FontFamily.Monospace,
    )
}

/** Для чтения используем ту же антикву, но с отдельным размером в ReaderScreen. */
val ReadingFont: FontFamily get() = DisplayFont
