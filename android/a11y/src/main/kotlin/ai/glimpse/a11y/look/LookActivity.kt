package ai.glimpse.a11y.look

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.ImageFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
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
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import ai.glimpse.assistant.LIVE_WINDOW_SECONDS
import ai.glimpse.a11y.nav.WalkingNavigator
import ai.glimpse.perception.CameraGrounding
import ai.glimpse.perception.Detection
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** What a live camera session is for: plain Live View, walk mode (with the route) or read mode. */
enum class LiveMode { LIVE, WALK, READ }

/** One captured still, kept in memory only for the length of the request (PRD §8.2). */
class LookCapture(val jpeg: ByteArray, val capturedAt: Long = SystemClock.elapsedRealtime())

internal class CameraRequest(
    val id: Long,
    val live: (suspend (LookCapture) -> Unit)? = null,
    val windowSeconds: Int = LIVE_WINDOW_SECONDS,
    val mode: LiveMode = LiveMode.LIVE,
) {
    val walk: Boolean get() = mode == LiveMode.WALK
    /** The latest Live View detections, drawn over the preview. Labels and boxes only. */
    @Volatile var detections: List<Detection> = emptyList()
    /** Read mode: the latest text in view (null until the first frame is read). */
    @Volatile var text: List<String>? = null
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

    suspend fun startLive(
        context: Context,
        windowSeconds: Int = LIVE_WINDOW_SECONDS,
        mode: LiveMode = LiveMode.LIVE,
        onFrame: suspend (LookCapture) -> Unit,
    ): Boolean {
        val request = CameraRequest(ids.incrementAndGet(), onFrame, windowSeconds, mode)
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

    /** Shows the latest Live View detections on the open camera screen. */
    fun publish(detections: List<Detection>) {
        active.get()?.takeIf { it.live != null }?.detections = detections
    }

    /** Shows the latest read-mode text on the open camera screen. */
    fun publishText(lines: List<String>) {
        active.get()?.takeIf { it.live != null }?.text = lines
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
 * Live View colours: the app's dark glass palette (brand/tokens.json, dark theme). Kept
 * here because this module cannot see the app's Compose theme; `GlassContrastTest` in
 * :app checks every pair.
 */
object LookPalette {
    const val BACKGROUND: Long = 0xFF06110D
    const val GLOW_GREEN: Long = 0xFF12704A
    const val GLOW_TEAL: Long = 0xFF0F5C63
    const val GLOW_ALPHA: Float = 0.6f
    const val PANEL: Long = 0xFF0C1A15
    const val PANEL_ALPHA: Float = 0.78f
    const val ON_BACKGROUND: Long = 0xFFE8F2EC
    const val PRIMARY: Long = 0xFF5EE39A
    const val PRIMARY_TOP: Long = 0xFF86F0B5
    const val ON_PRIMARY: Long = 0xFF04120C
    const val RIM: Long = 0x42E8F2EC
}

/** Drawables for the Live View screen: a glow backdrop, a frosted panel, a lit pill. */
private object LookStyle {
    fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    /**
     * The app's "Solid surfaces" choice. It lives in the app module's preferences, so the
     * file and key names are mirrored from ThemePreferenceStore. Never chosen: follow the
     * system "High contrast text" setting, as the app does.
     */
    fun solidSurfaces(context: Context): Boolean = runCatching {
        when (context.getSharedPreferences("glimpse_ui_prefs", Context.MODE_PRIVATE).getString("surfaces", null)) {
            "solid" -> true
            "glass" -> false
            else -> highContrastText(context)
        }
    }.getOrDefault(false)

    private fun highContrastText(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 36) {
            context.getSystemService(AccessibilityManager::class.java)?.isHighContrastTextEnabled == true
        } else {
            Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) == 1
        }
    }.getOrDefault(false)

    /** Atkinson Hyperlegible Next from the app's resources when present, else the system sans. */
    fun typeface(context: Context, style: Int): Typeface {
        val id = context.resources.getIdentifier("atkinson_hyperlegible_next", "font", context.packageName)
        val base = if (id != 0) runCatching { context.resources.getFont(id) }.getOrNull() else null
        return Typeface.create(base ?: Typeface.create("sans-serif-medium", Typeface.NORMAL), style)
    }

    fun backdrop(context: Context, solid: Boolean): Drawable {
        if (solid) return ColorDrawable(LookPalette.BACKGROUND.toInt())
        val width = context.resources.displayMetrics.widthPixels.toFloat()
        return LayerDrawable(
            arrayOf(
                ColorDrawable(LookPalette.BACKGROUND.toInt()),
                glow(LookPalette.GLOW_GREEN, 0.15f, 0.15f, width * 1.1f),
                glow(LookPalette.GLOW_TEAL, 0.95f, 0.85f, width),
            ),
        )
    }

    private fun glow(color: Long, x: Float, y: Float, radius: Float) = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        colors = intArrayOf(withAlpha(color, LookPalette.GLOW_ALPHA), withAlpha(color, 0f))
        setGradientCenter(x, y)
        gradientRadius = radius
    }

    fun panel(context: Context, solid: Boolean): Drawable = GradientDrawable().apply {
        setColor(if (solid) LookPalette.PANEL.toInt() else withAlpha(LookPalette.PANEL, LookPalette.PANEL_ALPHA))
        cornerRadius = dp(context, 28f).toFloat()
        setStroke(dp(context, 1f), LookPalette.RIM.toInt())
    }

    fun primaryPill(context: Context): Drawable {
        val pill = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(LookPalette.PRIMARY_TOP.toInt(), LookPalette.PRIMARY.toInt()),
        ).apply { cornerRadius = dp(context, 28f).toFloat() }
        return RippleDrawable(ColorStateList.valueOf(0x33000000), pill, null)
    }

    private fun withAlpha(color: Long, alpha: Float): Int =
        ((alpha * 255).toInt() shl 24) or (color.toInt() and 0x00FFFFFF)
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
    /** Live View's on-screen preview; one-shot Look keeps its preview off screen. */
    private var liveTexture: SurfaceTexture? = null
    private var ownsTexture = false
    private var permitted = false
    private var started = false
    private var detectionOverlay: DetectionOverlay? = null
    private var seeingText: TextView? = null
    private var navPanel: View? = null
    private var navTitle: TextView? = null
    private var navDirection: TextView? = null
    private var navStatus: TextView? = null
    private var readText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val capture = LookCoordinator.find(intent.getLongExtra(LookCoordinator.REQUEST_ID, -1))
            ?: return finish()
        request = capture
        val live = capture.live
        val solid = LookStyle.solidSurfaces(this)
        setContentView(if (live == null) lookingLayout(solid) else liveLayout(capture, solid))
        scope.launch {
            capture.closed.await()
            finish()
        }
        if (live != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            scope.launch {
                capture.ready.await()
                withTimeoutOrNull(capture.windowSeconds * 1_000L) {
                    for (frame in capture.frames) live(frame)
                }
                LookCoordinator.finish(capture)
            }
            scope.launch {
                while (true) {
                    refreshLive(capture)
                    delay(REFRESH_MS)
                }
            }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            permitted = true
            maybeStart()
        }
    }

    /** One-shot Look: a single frosted panel while the still is taken. */
    private fun lookingLayout(solid: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = LookStyle.backdrop(context, solid)
        val gutter = LookStyle.dp(context, 20f)
        setPadding(gutter, gutter, gutter, gutter)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = LookStyle.panel(context, solid)
            val pad = LookStyle.dp(context, 28f)
            setPadding(pad, pad, pad, pad)
            elevation = LookStyle.dp(context, 12f).toFloat()
            addView(text(context, "Looking", 28f, Typeface.NORMAL).apply { gravity = Gravity.CENTER }, matchWrap())
        }, matchWrap())
    }

    /**
     * Live View and walk mode: the camera with what Glimpse sees boxed on it, a "What I see"
     * panel, and (while walking, or in walk mode) the route panel, over the app's glass backdrop.
     */
    private fun liveLayout(capture: CameraRequest, solid: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = LookStyle.backdrop(context, solid)
        val gutter = LookStyle.dp(context, 16f)
        val gap = LookStyle.dp(context, 12f)
        setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(gutter + bars.left, gutter + bars.top, gutter + bars.right, gutter + bars.bottom)
            insets
        }

        val title = when (capture.mode) { LiveMode.WALK -> "Walk mode"; LiveMode.READ -> "Read mode"; LiveMode.LIVE -> "Live View" }
        addView(text(context, title, 26f, Typeface.BOLD).apply {
            setTextColor(LookPalette.PRIMARY.toInt())
            isAccessibilityHeading = true
        }, matchWrap())
        addView(text(context, "Camera snapshots are sent for analysis. Hold Volume Down to ask about what you see.", 14f, Typeface.NORMAL).apply {
            alpha = 0.85f
        }, matchWrap().apply { topMargin = LookStyle.dp(context, 4f); bottomMargin = gap })

        // The camera, 3:4 like the sensor, with detections drawn on top.
        val preview = TextureView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    liveTexture = st
                    maybeStart()
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
        val boxes = DetectionOverlay(context).also { detectionOverlay = it }
        val radius = LookStyle.dp(context, 24f).toFloat()
        val frame = AspectFrame(context, 3f / 4f).apply {
            contentDescription = "Camera view"
            setBackgroundColor(LookPalette.PANEL.toInt())
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
            clipToOutline = true
            addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(boxes, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        addView(FrameLayout(context).apply {
            addView(frame, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Read mode: the text in view, scrollable, read aloud as it changes.
        if (capture.mode == LiveMode.READ) addView(panel(context, solid).apply {
            addView(label(context, "Text in view"), matchWrap())
            addView(android.widget.ScrollView(context).apply {
                isVerticalScrollBarEnabled = true
                readText = text(context, "Hold the text steady in front of the camera…", 18f, Typeface.NORMAL).also { addView(it) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LookStyle.dp(context, 190f)).apply {
                topMargin = LookStyle.dp(context, 4f)
            })
        }, matchWrap().apply { topMargin = gap })

        // What Glimpse sees right now.
        if (capture.mode != LiveMode.READ) addView(panel(context, solid).apply {
            addView(label(context, "What I see"), matchWrap())
            seeingText = text(context, "Looking…", 18f, Typeface.NORMAL).also {
                addView(it, matchWrap().apply { topMargin = LookStyle.dp(context, 4f) })
            }
        }, matchWrap().apply { topMargin = gap })

        // The route, while walking directions run (always shown in walk mode).
        navPanel = panel(context, solid).apply {
            navTitle = label(context, "Walking directions").also { addView(it, matchWrap()) }
            navDirection = text(context, "", 20f, Typeface.BOLD).also {
                addView(it, matchWrap().apply { topMargin = LookStyle.dp(context, 4f) })
            }
            navStatus = text(context, "", 15f, Typeface.NORMAL).apply { alpha = 0.85f }.also {
                addView(it, matchWrap().apply { topMargin = LookStyle.dp(context, 4f) })
            }
            visibility = if (capture.walk) View.VISIBLE else View.GONE
        }.also { addView(it, matchWrap().apply { topMargin = gap }) }

        addView(Button(context).apply {
            text = when (capture.mode) { LiveMode.WALK -> "Stop Walk Mode"; LiveMode.READ -> "Stop Read Mode"; LiveMode.LIVE -> "Stop Live View" }
            setOnClickListener {
                if (capture.walk) WalkingNavigator.current?.stop()
                LookCoordinator.finish(capture)
            }
            isAllCaps = false
            textSize = 18f
            typeface = LookStyle.typeface(context, Typeface.BOLD)
            setTextColor(LookPalette.ON_PRIMARY.toInt())
            background = LookStyle.primaryPill(context)
            stateListAnimator = null
            minHeight = LookStyle.dp(context, 56f)
            minimumHeight = LookStyle.dp(context, 56f)
        }, matchWrap().apply { topMargin = gap })
    }

    private fun refreshLive(capture: CameraRequest) {
        val detections = capture.detections
        detectionOverlay?.show(detections)
        val seen = CameraGrounding.sightings(detections).take(4)
        setIfChanged(seeingText, if (seen.isEmpty()) "Nothing I'm sure of yet." else seen.joinToString("\n") { it.replaceFirstChar(Char::uppercase) })

        capture.text?.let { lines ->
            setIfChanged(readText, if (lines.isEmpty()) "No text in view yet. Hold it closer, flat to the camera." else lines.joinToString("\n"))
        }
        val nav = WalkingNavigator.current?.panel()?.takeIf { capture.mode != LiveMode.READ }
        navPanel?.visibility = if (nav != null || capture.walk) View.VISIBLE else View.GONE
        if (nav == null) {
            setIfChanged(navTitle, "Walking directions")
            setIfChanged(navDirection, "No route yet")
            setIfChanged(navStatus, "Say: navigate to, and a place.")
        } else {
            setIfChanged(navTitle, "Walking to ${nav.destination}")
            setIfChanged(navDirection, nav.lastDirection ?: "Starting…")
            setIfChanged(navStatus, nav.status)
        }
    }

    private fun setIfChanged(view: TextView?, value: String) {
        if (view != null && view.text.toString() != value) view.text = value
    }

    private fun maybeStart() {
        val capture = request ?: return
        if (!permitted || started) return
        if (capture.live != null && liveTexture == null) return
        started = true
        start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            permitted = true
            maybeStart()
        } else {
            fail()
        }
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
                    val st = (liveTexture ?: SurfaceTexture(0).also { ownsTexture = true }).apply { setDefaultBufferSize(640, 480) }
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
            if (ownsTexture) texture?.release()
            thread?.quitSafely()
        }
        super.onStop()
        finish()
    }

    private companion object {
        const val REQ_CAMERA = 41
        const val WARMUP_MS = 1_200L
        const val SAMPLE_MS = 2_500L
        const val REFRESH_MS = 500L

        fun matchWrap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

        fun text(context: Context, value: String, sizeSp: Float, style: Int) = TextView(context).apply {
            text = value
            textSize = sizeSp
            setTextColor(LookPalette.ON_BACKGROUND.toInt())
            typeface = LookStyle.typeface(context, style)
            setLineSpacing(0f, 1.2f)
        }

        fun label(context: Context, value: String) = text(context, value, 13f, Typeface.BOLD).apply {
            setTextColor(LookPalette.PRIMARY.toInt())
            letterSpacing = 0.04f
        }

        fun panel(context: Context, solid: Boolean) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = LookStyle.panel(context, solid)
            val pad = LookStyle.dp(context, 18f)
            setPadding(pad, LookStyle.dp(context, 14f), pad, LookStyle.dp(context, 14f))
        }
    }
}

/** Keeps the camera preview at the sensor's aspect ratio, as large as fits. */
private class AspectFrame(context: Context, private val widthOverHeight: Float) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec)
        var w = maxW
        var h = (maxW / widthOverHeight).toInt()
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && h > maxH) {
            h = maxH
            w = (maxH * widthOverHeight).toInt()
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }
}

/** Boxes and labels for Live View detections (normalized 0..1 boxes), in the app's green. */
private class DetectionOverlay(context: Context) : View(context) {
    private var detections: List<Detection> = emptyList()
    private val density = context.resources.displayMetrics.density
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = LookPalette.PRIMARY.toInt()
    }
    private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LookPalette.PRIMARY.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = LookPalette.ON_PRIMARY.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
        typeface = LookStyle.typeface(context, Typeface.BOLD)
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = LookPalette.RIM.toInt()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(next: List<Detection>) {
        if (next == detections) return
        detections = next
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val corner = 10f * density
        for (d in detections) {
            val r = RectF(d.box.left * w, d.box.top * h, d.box.right * w, d.box.bottom * h)
            if (r.width() < 4 || r.height() < 4) continue
            canvas.drawRoundRect(r, corner, corner, box)
            val text = d.label
            val padX = 8f * density
            val chipH = label.textSize + 10f * density
            val chipW = label.measureText(text) + padX * 2
            val top = (r.top - chipH).takeIf { it >= 0 } ?: r.top
            val left = r.left.coerceAtMost(w - chipW).coerceAtLeast(0f)
            canvas.drawRoundRect(RectF(left, top, left + chipW, top + chipH), chipH / 2, chipH / 2, chip)
            canvas.drawText(text, left + padX, top + chipH / 2 - (label.descent() + label.ascent()) / 2, label)
        }
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 24f * density, 24f * density, rim)
    }
}
