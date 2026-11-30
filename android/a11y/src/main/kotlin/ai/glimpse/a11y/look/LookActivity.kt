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
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import ai.glimpse.assistant.LIVE_WINDOW_SECONDS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** One captured still, kept in memory only for the length of the request (PRD §8.2). */
class LookCapture(val jpeg: ByteArray, val capturedAt: Long = SystemClock.elapsedRealtime())

internal class CameraRequest(val id: Long, val live: (suspend (LookCapture) -> Unit)? = null) {
    val closed = CompletableDeferred<Unit>()
    val frames = Channel<LookCapture>(Channel.CONFLATED)
    val snapshot = AtomicReference<CompletableDeferred<LookCapture?>?>()
    val ready = CompletableDeferred<Unit>()

    fun deliver(capture: LookCapture) {
        if (closed.isCompleted) return
        ready.complete(Unit)
        if (snapshot.getAndSet(null)?.complete(capture) != true && live != null) frames.trySend(capture)
    }

    fun close() {
        closed.complete(Unit)
        frames.cancel()
        snapshot.getAndSet(null)?.complete(null)
    }
}

/**
 * Bridges the accessibility service and [LookActivity]: the service asks for a capture, the
 * activity delivers JPEG bytes (or null), nothing touches disk.
 */
object LookCoordinator {
    private val active = AtomicReference<CameraRequest?>()
    private val ids = AtomicLong()

    /**
     * Debug-build test hook only (set by the debug command receiver): one-shot Look answers from
     * this JPEG instead of opening the camera, so a menu or label can be tested on an emulator.
     */
    @Volatile var debugFrame: ByteArray? = null

    suspend fun capture(context: Context, timeoutMs: Long = 20_000): LookCapture? {
        debugFrame?.let { return LookCapture(it) }
        val live = active.get()?.takeIf { it.live != null }
        val request = live ?: CameraRequest(ids.incrementAndGet())
        val deferred = CompletableDeferred<LookCapture?>()
        request.snapshot.getAndSet(deferred)?.complete(null)
        if (request.closed.isCompleted) {
            request.snapshot.compareAndSet(deferred, null)
            return null
        }
        if (live == null) {
            if (!active.compareAndSet(null, request)) {
                request.close()
                return null
            }
            if (!open(context, request)) return null
        }
        val askingPermission = context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        return try {
            withTimeoutOrNull(if (askingPermission) maxOf(timeoutMs, 60_000) else timeoutMs) { deferred.await() }
        } finally {
            request.snapshot.compareAndSet(deferred, null)
            if (live == null) finish(request)
        }
    }

    suspend fun startLive(context: Context, onFrame: suspend (LookCapture) -> Unit): Boolean {
        val request = CameraRequest(ids.incrementAndGet(), onFrame)
        if (!active.compareAndSet(null, request) || !open(context, request)) return false
        var ready = false
        // A first-time permission prompt navigated with TalkBack takes far longer than a camera warm-up.
        val askingPermission = context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        try {
            ready = withTimeoutOrNull(if (askingPermission) 60_000 else 20_000) {
                kotlinx.coroutines.selects.select {
                    request.ready.onAwait { true }
                    request.closed.onAwait { false }
                }
            } == true
            return ready
        } finally {
            if (!ready) finish(request)
        }
    }

    fun stopLive(): Boolean {
        val request = active.get()?.takeIf { it.live != null } ?: return false
        finish(request)
        return true
    }

    internal fun find(id: Long): CameraRequest? = active.get()?.takeIf { it.id == id && !it.closed.isCompleted }

    internal fun finish(request: CameraRequest) {
        active.compareAndSet(request, null)
        request.close()
    }

    private fun open(context: Context, request: CameraRequest): Boolean {
        val intent = Intent(context, LookActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(REQUEST_ID, request.id)
        return runCatching { context.startActivity(intent) }.isSuccess.also {
            if (!it) finish(request)
        }
    }

    internal const val REQUEST_ID = "ai.glimpse.look.request_id"
}

/**
 * Foreground Camera2 capture for one-shot Look and bounded Live View sessions.
 */
class LookActivity : Activity() {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var texture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private val scope = MainScope()
    private var request: CameraRequest? = null
    @Volatile private var stopped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val capture = LookCoordinator.find(intent.getLongExtra(LookCoordinator.REQUEST_ID, -1))
            ?: return finish()
        request = capture
        val live = capture.live
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(TextView(context).apply {
                text = if (live == null) "Looking" else
                    "Live View\nCamera snapshots are sent for analysis. Hold Volume Down to ask about what you see."
                gravity = Gravity.CENTER
                textSize = if (live == null) 28f else 20f
            })
            if (live != null) addView(Button(context).apply {
                text = "Stop Live View"
                setOnClickListener { LookCoordinator.finish(capture) }
            })
        })
        scope.launch {
            capture.closed.await()
            finish()
        }
        if (live != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            scope.launch {
                capture.ready.await()
                withTimeoutOrNull(LIVE_WINDOW_SECONDS * 1_000L) {
                    for (frame in capture.frames) live(frame)
                }
                LookCoordinator.finish(capture)
            }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            start()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) start() else fail()
    }

    private fun start() {
        val capture = request ?: return
        if (stopped || capture.closed.isCompleted) return
        val t = HandlerThread("glimpse-look").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        handler = h
        val manager = getSystemService(CameraManager::class.java) ?: return fail()
        val id = runCatching { manager.cameraIdList.firstOrNull { cid ->
            manager.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } }.getOrNull() ?: return fail()
        val characteristics = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: return fail()
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG).orEmpty()
        val size = sizes.filter { it.width <= 1920 && it.height <= 1920 }.maxByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { it.width * it.height } ?: return fail()
        val rotation = when (display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val jpegOrientation = ((characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0) - rotation + 360) % 360

        val imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
        reader = imageReader
        imageReader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val bytes = image.use { img ->
                val buffer = img.planes[0].buffer
                ByteArray(buffer.remaining()).also { buffer.get(it) }
            }
            capture.deliver(LookCapture(bytes))
        }, h)

        try {
            @Suppress("MissingPermission")
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (stopped || capture.closed.isCompleted) {
                        device.close()
                        return
                    }
                    camera = device
                    val st = SurfaceTexture(0).apply { setDefaultBufferSize(640, 480) }
                    texture = st
                    val preview = Surface(st).also { previewSurface = it }
                    val executor = Executor { h.post(it) }
                    val config = SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        listOf(OutputConfiguration(preview), OutputConfiguration(imageReader.surface)),
                        executor,
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                if (stopped || capture.closed.isCompleted) {
                                    s.close()
                                    return
                                }
                                session = s
                                runCatching {
                                    val warmup = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(preview)
                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                    }.build()
                                    s.setRepeatingRequest(warmup, null, h)
                                    val still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                        addTarget(imageReader.surface)
                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                        set(CaptureRequest.JPEG_QUALITY, 85.toByte())
                                        set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                                    }.build()
                                    h.postDelayed(object : Runnable {
                                        override fun run() {
                                            if (stopped || capture.closed.isCompleted) return
                                            runCatching { s.capture(still, null, h) }
                                                .onFailure { runOnUiThread { fail() } }
                                                .onSuccess {
                                                    if (capture.live != null) h.postDelayed(this, SAMPLE_MS)
                                                }
                                        }
                                    }, WARMUP_MS)
                                }.onFailure { runOnUiThread { fail() } }
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                s.close()
                                runOnUiThread { fail() }
                            }
                        },
                    )
                    runCatching { device.createCaptureSession(config) }.onFailure { runOnUiThread { fail() } }
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    runOnUiThread { fail() }
                }

                override fun onError(device: CameraDevice, error: Int) = onDisconnected(device)
            }, h)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun fail() {
        request?.let(LookCoordinator::finish)
        finish()
    }

    override fun onStop() {
        stopped = true
        scope.cancel()
        request?.let(LookCoordinator::finish)
        handler?.post {
            session?.close()
            camera?.close()
            reader?.close()
            previewSurface?.release()
            texture?.release()
            thread?.quitSafely()
        }
        super.onStop()
        finish()
    }

    private companion object {
        const val REQ_CAMERA = 41
        const val WARMUP_MS = 1_200L
        const val SAMPLE_MS = 2_500L
    }
}
