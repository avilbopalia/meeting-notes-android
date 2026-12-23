package com.meetingnotes.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
    @Test
    fun labelsAndPersistenceNamesAreStable() {
        assertEquals("System", ThemeMode.SYSTEM.label)
        assertEquals("Light", ThemeMode.LIGHT.label)
        assertEquals("Flexoki Light", ThemeMode.FLEXOKI_LIGHT.label)
        assertEquals("Dark", ThemeMode.DARK.label)
        ThemeMode.entries.forEach { mode ->
            assertEquals(mode, ThemeMode.valueOf(mode.name))
        }
    }

    @Test
    fun darkDecisionRespectsExplicitThemeAndSystemMode() {
        assertTrue(ThemeMode.SYSTEM.isDark(true))
        assertFalse(ThemeMode.SYSTEM.isDark(false))
        assertTrue(ThemeMode.DARK.isDark(false))
        assertFalse(ThemeMode.LIGHT.isDark(true))
        assertFalse(ThemeMode.FLEXOKI_LIGHT.isDark(true))
    }
}
