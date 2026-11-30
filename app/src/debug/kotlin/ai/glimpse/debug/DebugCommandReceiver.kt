package ai.glimpse.debug

import ai.glimpse.a11y.wake.GlimpseControllerHolder
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.launch
import java.io.File

/**
 * Debug-only test hook for running the device test from a computer over adb:
 *
 *   adb shell am broadcast -a ai.glimpse.debug.ASK -n ai.glimpse/.debug.DebugCommandReceiver --es text "What time is it?"
 *     -> exactly what the "Ask Glimpse" box does with text dictated by the Wispr Flow app.
 *   adb shell am broadcast -a ai.glimpse.debug.AUDIO -n ai.glimpse/.debug.DebugCommandReceiver --es file cmd01.wav
 *     -> a 16 kHz mono WAV in the app's files/test_audio/, handled as if spoken with push-to-talk.
 *   adb shell am broadcast -a ai.glimpse.debug.ASK -n ai.glimpse/.debug.DebugCommandReceiver --es look_frame menu.jpg --es text "What's on the menu?"
 *     -> one-shot Look reads files/test_images/menu.jpg instead of the camera (until look_frame "" clears it).
 *   adb shell am broadcast -a ai.glimpse.debug.ASK -n ai.glimpse/.debug.DebugCommandReceiver --ez camera_probe true
 *     -> opens a Live View camera session without Gemini; logs "GlimpseCameraQA" once per frame.
 *        Needs the accessibility service on (background activity start). Don't use `uiautomator dump`
 *        during it: that unbinds the service, whose shutdown correctly stops Live View. `am broadcast`
 *        blocks until the session starts or times out, so background it to tap the permission prompt.
 *
 * Only the adb shell can send these (android.permission.DUMP). Not compiled into release builds.
 */
class DebugCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getBooleanExtra("camera_probe", false)) {
            val reply = goAsync()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                try {
                    val started = ai.glimpse.a11y.look.LookCoordinator.startLive(context) { frame ->
                        Log.i("GlimpseCameraQA", "live frame bytes=${frame.jpeg.size}")
                        File(context.cacheDir, "probe-frame.jpg").writeBytes(frame.jpeg) // run-as ai.glimpse cat cache/probe-frame.jpg
                    }
                    Log.i("GlimpseCameraQA", "started=$started")
                } finally {
                    reply.finish()
                }
            }
            return
        }
        if (intent.hasExtra("look_frame")) {
            // --es look_frame menu.jpg : one-shot Look answers from files/test_images/menu.jpg; --es look_frame "" clears.
            val name = intent.getStringExtra("look_frame").orEmpty()
            ai.glimpse.a11y.look.LookCoordinator.debugFrame =
                name.takeIf { it.isNotBlank() }?.let { File(File(context.filesDir, "test_images"), File(it).name).takeIf(File::isFile)?.readBytes() }
            Log.i("Glimpse", "debug: look frame ${if (ai.glimpse.a11y.look.LookCoordinator.debugFrame == null) "cleared" else name}")
            if (!intent.hasExtra("text")) return
        }
        val controller = GlimpseControllerHolder.controller
        if (controller == null) { Log.i("Glimpse", "debug: service not connected"); return }
        when (intent.action) {
            "ai.glimpse.debug.ASK" -> {
                val text = intent.getStringExtra("text").orEmpty()
                Log.i("Glimpse", "debug: ask \"$text\"")
                controller.submitTypedRequest(text, source = "debug-ask")
            }
            "ai.glimpse.debug.AUDIO" -> {
                val name = File(intent.getStringExtra("file").orEmpty()).name // no paths outside the folder
                val wav = File(File(context.filesDir, "test_audio"), name)
                if (!wav.isFile) { Log.i("Glimpse", "debug: no such clip $name"); return }
                val bytes = wav.readBytes()
                val pcm = if (bytes.size > 44 && String(bytes, 0, 4) == "RIFF") bytes.copyOfRange(44, bytes.size) else bytes
                Log.i("Glimpse", "debug: audio $name (${pcm.size / 32} ms)")
                controller.submitRecordedAudio(pcm)
            }
        }
    }
}
