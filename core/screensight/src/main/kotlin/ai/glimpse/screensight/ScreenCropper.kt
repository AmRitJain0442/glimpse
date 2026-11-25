package ai.glimpse.screensight

/**
 * Pure-Kotlin screenshot crop-bounds calculator for Screen Sight.
 *
 * Computes expanded bounds around an unlabelled control and clamps cleanly
 * to screen dimensions while rejecting zero-area or completely off-screen nodes.
 */
object ScreenCropper {

    const val DEFAULT_MARGIN_PX = 24

    /**
     * Compute a clamped crop rectangle around [nodeBounds] with [marginPx] padding
     * inside `[0, screenWidth) x [0, screenHeight)`.
     *
     * Returns `null` when the screen dimensions are non-positive, [nodeBounds] has zero area,
     * or [nodeBounds] does not intersect the visible screen at all.
     */
    fun cropBoundsWithMargin(
        nodeBounds: ScreenRect,
        screenWidth: Int,
        screenHeight: Int,
        marginPx: Int = DEFAULT_MARGIN_PX,
    ): ScreenRect? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        if (nodeBounds.isEmpty) return null

        // Reject completely off-screen nodes before applying margin so padding doesn't
        // fabricate a strip along the screen edge.
        val visibleLeft = nodeBounds.left.coerceIn(0, screenWidth)
        val visibleTop = nodeBounds.top.coerceIn(0, screenHeight)
        val visibleRight = nodeBounds.right.coerceIn(0, screenWidth)
        val visibleBottom = nodeBounds.bottom.coerceIn(0, screenHeight)
        if (visibleLeft >= visibleRight || visibleTop >= visibleBottom) return null

        val safeMargin = marginPx.coerceAtLeast(0)
        val left = (nodeBounds.left - safeMargin).coerceIn(0, screenWidth)
        val top = (nodeBounds.top - safeMargin).coerceIn(0, screenHeight)
        val right = (nodeBounds.right + safeMargin).coerceIn(0, screenWidth)
        val bottom = (nodeBounds.bottom + safeMargin).coerceIn(0, screenHeight)

        val result = ScreenRect(left = left, top = top, right = right, bottom = bottom)
        return result.takeUnless { it.isEmpty }
    }
}
