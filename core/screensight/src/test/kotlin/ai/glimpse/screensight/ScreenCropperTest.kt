package ai.glimpse.screensight

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ScreenCropper")
class ScreenCropperTest {

    @Test
    fun `adds margin around interior control within screen`() {
        val crop = ScreenCropper.cropBoundsWithMargin(
            nodeBounds = ScreenRect(100, 200, 180, 280),
            screenWidth = 1080,
            screenHeight = 2400,
            marginPx = 24,
        )
        assertEquals(ScreenRect(76, 176, 204, 304), crop)
    }

    @Test
    fun `clamps margin at screen edges`() {
        val topLeft = ScreenCropper.cropBoundsWithMargin(
            nodeBounds = ScreenRect(8, 12, 88, 92),
            screenWidth = 1080,
            screenHeight = 2400,
            marginPx = 24,
        )
        val bottomRight = ScreenCropper.cropBoundsWithMargin(
            nodeBounds = ScreenRect(1000, 2320, 1080, 2400),
            screenWidth = 1080,
            screenHeight = 2400,
            marginPx = 24,
        )
        assertEquals(ScreenRect(0, 0, 112, 116), topLeft)
        assertEquals(ScreenRect(976, 2296, 1080, 2400), bottomRight)
    }

    @Test
    fun `returns null for zero-area, invalid screen, or offscreen nodes`() {
        assertNull(ScreenCropper.cropBoundsWithMargin(ScreenRect(10, 10, 10, 50), 1080, 2400))
        assertNull(ScreenCropper.cropBoundsWithMargin(ScreenRect(10, 10, 50, 10), 1080, 2400))
        assertNull(ScreenCropper.cropBoundsWithMargin(ScreenRect(10, 10, 50, 50), 0, 2400))
        assertNull(ScreenCropper.cropBoundsWithMargin(ScreenRect(10, 10, 50, 50), 1080, -1))
        assertNull(ScreenCropper.cropBoundsWithMargin(ScreenRect(-100, 100, -5, 180), 1080, 2400, marginPx = 24))
        assertNull(ScreenCropper.cropBoundsWithMargin(ScreenRect(1085, 100, 1150, 180), 1080, 2400, marginPx = 24))
    }

    @Test
    fun `crops partially visible edge node and treats negative margin as zero`() {
        val partial = ScreenCropper.cropBoundsWithMargin(
            nodeBounds = ScreenRect(-10, 100, 60, 180),
            screenWidth = 1080,
            screenHeight = 2400,
            marginPx = -10,
        )
        assertEquals(ScreenRect(0, 100, 60, 180), partial)
    }
}
