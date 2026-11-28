package ai.glimpse.a11y.look

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.Surface
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

/** One captured still, kept in memory only for the length of the request (PRD §8.2). */
class LookCapture(val jpeg: ByteArray)

/**
 * Bridges the accessibility service and [LookActivity]: the service asks for a capture, the
 * activity delivers JPEG bytes (or null), nothing touches disk.
 */
object LookCoordinator {
    @Volatile private var pending: CompletableDeferred<LookCapture?>? = null

    suspend fun capture(context: Context, timeoutMs: Long = 20_000): LookCapture? {
        val deferred = CompletableDeferred<LookCapture?>()
        pending?.complete(null)
        pending = deferred
        val intent = Intent(context, LookActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (runCatching { context.startActivity(intent) }.isFailure) return null
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            if (pending === deferred) pending = null
        }
    }

    internal fun deliver(capture: LookCapture?) {
        pending?.complete(capture)
        pending = null
    }
}

/**
 * Push-to-look capture screen. Runs the back camera for ~1.2 s so exposure and focus settle,
 * takes one still, hands it to [LookCoordinator], and closes. No preview is drawn: the user
 * can't see it, and TalkBack hears a single short label.
 */
class LookActivity : Activity() {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var texture: SurfaceTexture? = null
    private var delivered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Looking"
            gravity = Gravity.CENTER
            textSize = 28f
        })
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            start()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) start() else finishWith(null)
    }

    private fun start() {
        val t = HandlerThread("glimpse-look").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        handler = h
        val manager = getSystemService(CameraManager::class.java) ?: return finishWith(null)
        val id = manager.cameraIdList.firstOrNull { cid ->
            manager.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return finishWith(null)
        val sizes = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG).orEmpty()
        // ~2 MP is plenty for labels and keeps uploads small.
        val size = sizes.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { it.width * it.height }
            ?: return finishWith(null)

        val imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1)
        reader = imageReader
        imageReader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val bytes = image.use { img ->
                val buffer = img.planes[0].buffer
                ByteArray(buffer.remaining()).also { buffer.get(it) }
            }
            runOnUiThread { finishWith(LookCapture(bytes)) }
        }, h)

        try {
            @Suppress("MissingPermission")
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    val st = SurfaceTexture(0).apply { setDefaultBufferSize(640, 480) }
                    texture = st
                    val preview = Surface(st)
                    val executor = Executor { h.post(it) }
                    val config = SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        listOf(OutputConfiguration(preview), OutputConfiguration(imageReader.surface)),
                        executor,
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                val warmup = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                    addTarget(preview)
                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                                }.build()
                                s.setRepeatingRequest(warmup, null, h)
                                h.postDelayed({
                                    runCatching {
                                        val still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                            addTarget(imageReader.surface)
                                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                                            set(CaptureRequest.JPEG_QUALITY, 85.toByte())
                                        }.build()
                                        s.capture(still, null, h)
                                    }.onFailure { runOnUiThread { finishWith(null) } }
                                }, WARMUP_MS)
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) = runOnUiThread { finishWith(null) }
                        },
                    )
                    device.createCaptureSession(config)
                }

                override fun onDisconnected(device: CameraDevice) = runOnUiThread { finishWith(null) }
                override fun onError(device: CameraDevice, error: Int) = runOnUiThread { finishWith(null) }
            }, h)
        } catch (_: Exception) {
            finishWith(null)
        }
    }

    private fun finishWith(capture: LookCapture?) {
        if (delivered) return
        delivered = true
        LookCoordinator.deliver(capture)
        finish()
    }

    override fun onDestroy() {
        runCatching { session?.close() }
        runCatching { camera?.close() }
        runCatching { reader?.close() }
        runCatching { texture?.release() }
        thread?.quitSafely()
        if (!delivered) LookCoordinator.deliver(null)
        super.onDestroy()
    }

    private companion object {
        const val REQ_CAMERA = 41
        const val WARMUP_MS = 1_200L
    }
}
