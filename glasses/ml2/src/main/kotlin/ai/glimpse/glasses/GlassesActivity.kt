package ai.glimpse.glasses

import ai.glimpse.devices.LinkState
import ai.glimpse.devices.TriggerKey
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The glasses' only screen. A blind wearer never needs to see it: buttons work whenever it is in
 * front, and every state is spoken. It exists for setup (permissions, pairing, learning the
 * controller's buttons) and for sighted helpers and developers.
 *
 * On Magic Leap 2, controller events reach the app that is in focus, so keep Glimpse Glasses
 * open (it keeps the screen on).
 */
class GlassesActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: GlassesPrefs
    private lateinit var status: TextView
    private lateinit var codeText: TextView
    private lateinit var matchButtons: LinearLayout
    private var triggerAxisDown = false
    private var uiJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = GlassesPrefs(this)
        setContentView(buildUi())
        requestNeededPermissions()
        GlassesClientService.start(this)
    }

    override fun onResume() {
        super.onResume()
        uiJob = scope.launch {
            while (true) {
                render()
                delay(500)
            }
        }
    }

    override fun onPause() {
        uiJob?.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // --- Buttons ---------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_HOME) return super.dispatchKeyEvent(event)
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down && event.repeatCount > 0) return prefs.keyFor(event.keyCode) != null || super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return super.dispatchKeyEvent(event)
        if (GlassesRuntime.onKey(event.keyCode, down, prefs)) return true
        return super.dispatchKeyEvent(event)
    }

    /** Analog triggers (controllers that report the trigger as an axis) act as LOOK. */
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_JOYSTICK == 0 && event.source and InputDevice.SOURCE_GAMEPAD == 0) return super.onGenericMotionEvent(event)
        val v = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        if (!triggerAxisDown && v > 0.6f) {
            triggerAxisDown = true
            GlassesRuntime.onKey(AXIS_TRIGGER_CODE, true, prefs)
            return true
        }
        if (triggerAxisDown && v < 0.3f) {
            triggerAxisDown = false
            GlassesRuntime.onKey(AXIS_TRIGGER_CODE, false, prefs)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    // --- Learn my buttons ---------------------------------------------------------------

    private fun learnButtons() {
        val steps = listOf(
            TriggerKey.SPEAK to "Press the button you'll hold to talk.",
            TriggerKey.LOOK to "Now press the button for look.",
            TriggerKey.HUSH to "Now press the button for stop.",
        )
        val learned = mutableMapOf<Int, TriggerKey>()
        var index = 0
        fun prompt() = say(steps[index].second)
        GlassesRuntime.learner = { code ->
            if (code !in learned) {
                learned[code] = steps[index].first
                index++
                if (index < steps.size) prompt() else {
                    GlassesRuntime.learner = null
                    prefs.saveLearned(learned)
                    say("Buttons saved. Hold the talk button and speak.")
                }
            }
        }
        prompt()
    }

    // --- Wake word ---------------------------------------------------------------------

    private fun teachWakeWord() {
        val hw = GlassesRuntime.hardware ?: run { say("Glasses are still starting. Try again in a moment."); return }
        val phrase = "Hey Glimpse"
        GlassesRuntime.wakeLoop?.stop()
        scope.launch {
            val result = GlassesWakeLoop.teach(this@GlassesActivity, hw, phrase, ::say)
            if (result is ai.glimpse.voice.wake.EnrollmentResult.Ready) {
                val store = GlassesWakeStore(this@GlassesActivity)
                store.save(result.model)
                store.enabled = true
                say(result.spoken)
            } else {
                say("Couldn't learn the wake word. Check the microphone permission and try again somewhere quiet.")
            }
            GlassesRuntime.refreshWakeWord()
        }
    }

    private fun toggleWakeWord() {
        val store = GlassesWakeStore(this)
        if (store.load() == null) { say("Teach the wake word first."); return }
        store.enabled = !store.enabled
        GlassesRuntime.refreshWakeWord()
        say(if (store.enabled) "Wake word on. Say hey Glimpse, then your request." else "Wake word off. The talk button still works.")
    }

    // --- UI ----------------------------------------------------------------------------

    private fun buildUi(): View {
        fun text(size: Float, bold: Boolean = false) = TextView(this).apply {
            textSize = size
            setTextColor(Color.WHITE)
            setPadding(0, 16, 0, 16)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 22f
            isAllCaps = false
            contentDescription = label
            setOnClickListener { onClick() }
        }
        status = text(26f, bold = true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        codeText = text(44f, bold = true).apply { visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
        matchButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            addView(button("Codes match") { GlassesRuntime.pendingCode.value?.answer?.complete(true) })
            addView(button("Don't match") { GlassesRuntime.pendingCode.value?.answer?.complete(false) })
        }
        val address = EditText(this).apply {
            hint = "Phone address (optional), e.g. 192.168.43.1"
            setText(prefs.manualPhoneAddress)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); textSize = 20f
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.BLACK)
            gravity = Gravity.TOP
            addView(text(32f, bold = true).apply { text = "Glimpse Glasses" })
            addView(status)
            addView(codeText)
            addView(matchButtons)
            addView(button("Pair with phone") {
                GlassesRuntime.connector?.requestPairing()
                say("Pairing. On your phone, say: pair my glasses.")
            })
            addView(button("Learn my buttons") { learnButtons() })
            addView(button("Teach wake word") { teachWakeWord() })
            addView(button("Wake word on or off") { toggleWakeWord() })
            addView(address)
            addView(button("Save phone address") {
                prefs.manualPhoneAddress = address.text.toString()
                say("Saved.")
            })
            addView(text(18f).apply {
                text = "Hold the talk button to speak to Glimpse. Tap look for what's in front of you; double-tap for live view. " +
                    "Triple-press talk to stop everything; hold the third press for SOS."
            })
        }
        return ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(column) }
    }

    private fun render() {
        val st = GlassesRuntime.status?.value
        status.text = when (st?.state) {
            LinkState.CONNECTED -> "Connected to ${st.phoneName ?: "phone"}"
            LinkState.PAIRING -> "Pairing with ${st.phoneName ?: "phone"}"
            LinkState.CONNECTING -> "Connecting…"
            LinkState.SEARCHING -> "Looking for your phone…" + (st.detail?.let { " ($it)" } ?: "")
            LinkState.NOT_PAIRED -> "Not paired. Press Pair with phone."
            LinkState.ERROR -> "Couldn't connect: ${st.detail ?: "unknown error"}"
            null -> "Starting…"
        }
        val pending = GlassesRuntime.pendingCode.value
        codeText.visibility = if (pending != null) View.VISIBLE else View.GONE
        matchButtons.visibility = codeText.visibility
        codeText.text = pending?.let { "Code ${it.code}" } ?: ""
    }

    private fun say(text: String) {
        if (GlassesRuntime.hardware?.sayLocally(text) != true) status.announceForAccessibility(text)
    }

    private fun requestNeededPermissions() {
        val needed = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) requestPermissions(needed.toTypedArray(), 11)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Capabilities are announced at connect; restart the link so the phone sees the new ones.
        stopService(android.content.Intent(this, GlassesClientService::class.java))
        GlassesClientService.start(this)
    }

    private companion object {
        /** Synthetic key code for analog triggers; maps to LOOK unless the wearer learned otherwise. */
        const val AXIS_TRIGGER_CODE = KeyEvent.KEYCODE_BUTTON_R2
    }
}
