package ai.glimpse.data

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SolidSurfacesTest {
    @Test
    fun `never chosen follows high contrast text`() {
        assertTrue(resolveSolidSurfaces(stored = null, systemHighContrastText = true))
        assertFalse(resolveSolidSurfaces(stored = null, systemHighContrastText = false))
    }

    @Test
    fun `an explicit choice wins over the system`() {
        assertFalse(resolveSolidSurfaces(stored = false, systemHighContrastText = true))
        assertTrue(resolveSolidSurfaces(stored = true, systemHighContrastText = false))
    }
}
