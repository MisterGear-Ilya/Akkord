package dev.akkord.ui

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowPlacementTest {

    @Test
    fun `placement is moved inside selected screen`() {
        val screen = Rectangle(1920, 0, 1920, 1080)
        val placement = WindowPlacement(-3000, 2000, 5000, 1600)

        val result = placement.clampedTo(screen)

        assertTrue(result.x >= screen.x)
        assertTrue(result.y >= screen.y)
        assertTrue(result.x + result.width <= screen.x + screen.width)
        assertTrue(result.y + result.height <= screen.y + screen.height)
    }

    @Test
    fun `default placement is centered on first screen`() {
        val screen = Rectangle(0, 0, 1920, 1080)

        val result = WindowPlacementStore.initial(null, listOf(screen))

        assertEquals((screen.width - result.width) / 2, result.x)
        assertEquals((screen.height - result.height) / 2, result.y)
        assertEquals(false, result.maximized)
    }

    @Test
    fun `placement never becomes larger than a small screen`() {
        val screen = Rectangle(0, 0, 240, 210)
        val result = WindowPlacement(0, 0, 1180, 780).clampedTo(screen)

        assertTrue(result.width <= screen.width - 16)
        assertTrue(result.height <= screen.height - 16)
        assertTrue(result.x >= 0 && result.y >= 0)
    }

    @Test
    fun `saved placement is clamped after monitor change`() {
        val screen = Rectangle(0, 0, 1280, 720)
        val saved = WindowPlacement(2200, 1500, 1500, 900, maximized = true)

        val result = WindowPlacementStore.initial(saved, listOf(screen))

        assertTrue(result.x >= 0 && result.y >= 0)
        assertTrue(result.x + result.width <= screen.width)
        assertTrue(result.y + result.height <= screen.height)
        assertTrue(result.maximized)
    }
}
