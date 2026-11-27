package dev.akkord.ui

import dev.akkord.core.Manga
import kotlin.test.Test
import kotlin.test.assertEquals

class MangaTitleTest {
    private fun manga(title: String, alternatives: List<String> = emptyList()) = Manga(
        id = "test:$title",
        sourceId = "test",
        url = "",
        title = title,
        alternateTitles = alternatives,
    )

    @Test
    fun keepsRussianMainTitleEntire() {
        assertEquals(
            "Второе прохождение в другой мир",
            displayTitle(manga("Второе прохождение в другой мир")),
        )
    }

    @Test
    fun prefersRussianAlternativeOverLatinTitle() {
        assertEquals(
            "Второе прохождение",
            displayTitle(
                manga(
                    "The Second Coming",
                    listOf("Second Coming", "Второе прохождение"),
                ),
            ),
        )
    }

    @Test
    fun fallsBackToMainTitleWhenNoRussianAlternativeExists() {
        assertEquals("Solo Leveling", displayTitle(manga("Solo Leveling", listOf("Only I Level Up"))))
    }
}
