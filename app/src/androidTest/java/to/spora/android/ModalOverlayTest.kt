package to.spora.android

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import to.spora.android.ui.ModalOverlay
import to.spora.android.ui.REFOCUS_TOUCH_GUARD_MS

/**
 * A modal ignores touches that start right after its window gains focus: they
 * were meant for whatever covered it (a second tap on the notification
 * prompt that comes up over a share link's dialog on the first launch).
 *
 * The taps go through the system's input, as a finger's would: the guard
 * compares their times with the window's focus, which Compose's own test
 * input does not keep to.
 */
@RunWith(AndroidJUnit4::class)
class ModalOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    private var dialogView: View? = null
    @Volatile private var dismissals = 0
    @Volatile private var clicks = 0

    @Before
    fun showModal() {
        compose.setContent {
            ModalOverlay(visible = true, onDismiss = { dismissals++ }) {
                val view = LocalView.current
                SideEffect { dialogView = view }
                // Centered, like a modal's buttons
                Box(Modifier.fillMaxWidth().height(120.dp).clickable { clicks++ })
            }
        }
        compose.waitUntil(5_000) { compose.runOnUiThread { dialogView?.hasWindowFocus() == true } }
    }

    @Test
    fun aTapOnTheScrimRightAfterFocusDoesNotDismiss() {
        tapAt(0.5f, 0.9f)
        assertEquals(0, dismissals)

        SystemClock.sleep(REFOCUS_TOUCH_GUARD_MS)
        tapAt(0.5f, 0.9f)
        assertEquals(1, dismissals)
    }

    @Test
    fun aTapOnTheContentRightAfterFocusDoesNotClick() {
        tapAt(0.5f, 0.5f)
        assertEquals(0, clicks)

        SystemClock.sleep(REFOCUS_TOUCH_GUARD_MS)
        tapAt(0.5f, 0.5f)
        assertEquals(1, clicks)
        assertEquals(0, dismissals)
    }

    /** A tap at a fraction of the dialog window's width and height. */
    private fun tapAt(fx: Float, fy: Float) {
        val (x, y) = compose.runOnUiThread {
            val root = dialogView!!.rootView
            val at = IntArray(2).also(root::getLocationOnScreen)
            Pair(at[0] + root.width * fx, at[1] + root.height * fy)
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0),
            MotionEvent.obtain(downTime, downTime + 50, MotionEvent.ACTION_UP, x, y, 0),
        ).forEach { event ->
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        compose.waitForIdle()
    }
}
