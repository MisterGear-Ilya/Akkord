package dev.akkord.data

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class AppearanceSettingsTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun legacySettingsGetSafeAppearanceDefaults() {
        val settings = json.decodeFromString<Settings>("""{"musicEnabled":true,"volume":0.5}""")

        assertEquals("MIDNIGHT", settings.appearancePreset)
        assertEquals("LAVENDER", settings.accentPreset)
        assertEquals(false, settings.compactSidebar)
        assertEquals(0, settings.libraryColumns)
        assertEquals(true, settings.libraryContinueVisible)
        assertEquals(true, settings.showMiniPlayer)
        assertEquals(false, settings.reduceMotion)
    }

    @Test
    fun appearancePreferencesSurviveSerialization() {
        val expected = Settings(
            appearancePreset = "AMOLED",
            accentPreset = "MINT",
            compactSidebar = true,
            libraryColumns = 5,
            libraryContinueVisible = false,
            showMiniPlayer = false,
            reduceMotion = true,
        )

        val actual = json.decodeFromString<Settings>(json.encodeToString(expected))

        assertEquals(expected.appearancePreset, actual.appearancePreset)
        assertEquals(expected.accentPreset, actual.accentPreset)
        assertEquals(expected.compactSidebar, actual.compactSidebar)
        assertEquals(expected.libraryColumns, actual.libraryColumns)
        assertEquals(expected.libraryContinueVisible, actual.libraryContinueVisible)
        assertEquals(expected.showMiniPlayer, actual.showMiniPlayer)
        assertEquals(expected.reduceMotion, actual.reduceMotion)
    }
}
