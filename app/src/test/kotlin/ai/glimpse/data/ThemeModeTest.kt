package ai.glimpse.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ThemeModeTest {
    @Test
    fun `system follows the device night mode`() {
        assertTrue(ThemeMode.System.isDark(systemIsDark = true))
        assertFalse(ThemeMode.System.isDark(systemIsDark = false))
    }

    @Test
    fun `light and dark override the device`() {
        assertFalse(ThemeMode.Light.isDark(systemIsDark = true))
        assertTrue(ThemeMode.Dark.isDark(systemIsDark = false))
    }

    @Test
    fun `storage round trips and unknown values fall back to system`() {
        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromStorage(it.storageKey)) }
        assertEquals(ThemeMode.System, ThemeMode.fromStorage(null))
        assertEquals(ThemeMode.System, ThemeMode.fromStorage("sepia"))
    }
}
