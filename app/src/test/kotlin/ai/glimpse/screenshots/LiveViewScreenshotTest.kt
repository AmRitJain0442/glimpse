package ai.glimpse.screenshots

import ai.glimpse.a11y.look.LookActivity
import ai.glimpse.a11y.look.LookCoordinator
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the Live View camera screen (plain Views) the way the service opens it. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LiveViewScreenshotTest {

    @Test
    fun liveView() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // startLive registers the session and asks for LookActivity, then waits for frames.
        @Suppress("OPT_IN_USAGE")
        val session = GlobalScope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            LookCoordinator.startLive(app) { }
        }
        val intent = shadowOf(app).nextStartedActivity
        val controller = Robolectric.buildActivity(LookActivity::class.java, intent).setup()
        controller.get().window.decorView.captureRoboImage("build/outputs/roborazzi/live_view.png")
        LookCoordinator.stopLive()
        session.cancel()
    }
}
