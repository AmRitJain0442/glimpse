package ai.glimpse.a11y

import ai.glimpse.screensight.ScreenRect
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Captures frames on API 30+ via `AccessibilityService.takeScreenshot`, crops to a single
 * unlabelled control or downscales for whole-screen summaries, and catches `FLAG_SECURE` gracefully.
 */
object ScreenBitmapCropper {

    private const val SCREENSHOT_TIMEOUT_MS = 2_500L

    suspend fun takeScreenshotSoftwareBitmap(
        service: AccessibilityService,
        context: Context = service,
    ): Bitmap? = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val executor = context.mainExecutor
            runCatching {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    executor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            val bitmap = try {
                                val wrapped = Bitmap.wrapHardwareBuffer(
                                    hardwareBuffer,
                                    screenshot.colorSpace,
                                )
                                try {
                                    wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                } finally {
                                    wrapped?.recycle()
                                }
                            } catch (_: Throwable) {
                                null
                            } finally {
                                hardwareBuffer.close()
                            }
                            if (continuation.isActive) {
                                continuation.resume(bitmap)
                            } else {
                                bitmap?.recycle()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    },
                )
            }.onFailure {
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
        }
    }

    fun cropToJpeg(
        bitmap: Bitmap,
        cropBounds: ScreenRect,
        maxDimensionPx: Int = 512,
        jpegQuality: Int = 82,
    ): ByteArray? {
        val left = cropBounds.left.coerceIn(0, bitmap.width)
        val top = cropBounds.top.coerceIn(0, bitmap.height)
        val right = cropBounds.right.coerceIn(0, bitmap.width)
        val bottom = cropBounds.bottom.coerceIn(0, bitmap.height)
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return null

        val cropped = Bitmap.createBitmap(bitmap, left, top, width, height)
        return try {
            encodeScaledJpeg(cropped, maxDimensionPx = maxDimensionPx, jpegQuality = jpegQuality)
        } finally {
            cropped.recycle()
        }
    }

    fun downscaleFullScreenToJpeg(
        bitmap: Bitmap,
        maxDimensionPx: Int = 1024,
        jpegQuality: Int = 72,
    ): ByteArray? = encodeScaledJpeg(bitmap, maxDimensionPx = maxDimensionPx, jpegQuality = jpegQuality)

    private fun encodeScaledJpeg(
        source: Bitmap,
        maxDimensionPx: Int,
        jpegQuality: Int,
    ): ByteArray? {
        if (source.width <= 0 || source.height <= 0) return null
        val maxEdge = max(source.width, source.height)
        val toCompress: Bitmap
        val createdScaled: Boolean
        if (maxEdge > maxDimensionPx && maxDimensionPx > 0) {
            val scale = maxDimensionPx.toFloat() / maxEdge.toFloat()
            val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
            toCompress = Bitmap.createScaledBitmap(source, targetW, targetH, true)
            createdScaled = toCompress !== source
        } else {
            toCompress = source
            createdScaled = false
        }

        return try {
            ByteArrayOutputStream().use { out ->
                if (!toCompress.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)) {
                    null
                } else {
                    out.toByteArray()
                }
            }
        } finally {
            if (createdScaled) {
                toCompress.recycle()
            }
        }
    }
}
