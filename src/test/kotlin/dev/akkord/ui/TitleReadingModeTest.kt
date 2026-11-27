package dev.akkord.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TitleReadingModeTest {
    @Test
    fun storesFourDistinctTitleModes() {
        assertFalse(TitleReadingMode.PLAIN.usesAi)
        assertFalse(TitleReadingMode.PLAIN.usesVoice)
        assertTrue(TitleReadingMode.AI_SILENT.usesAi)
        assertFalse(TitleReadingMode.AI_SILENT.usesVoice)
        assertTrue(TitleReadingMode.AI_WITH_VOICE.usesAi)
        assertTrue(TitleReadingMode.AI_WITH_VOICE.usesVoice)
        assertFalse(TitleReadingMode.VOICE_ONLY.usesAi)
        assertTrue(TitleReadingMode.VOICE_ONLY.usesVoice)
    }

    @Test
    fun restoresModeByStableKey() {
        assertEquals(TitleReadingMode.PLAIN, TitleReadingMode.fromKey("plain"))
        assertEquals(TitleReadingMode.AI_WITH_VOICE, TitleReadingMode.fromKey("ai_voice"))
        assertEquals(TitleReadingMode.VOICE_ONLY, TitleReadingMode.fromKey("voice_only"))
        assertNull(TitleReadingMode.fromKey("unknown"))
    }
}
