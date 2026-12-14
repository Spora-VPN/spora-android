package to.spora.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import to.spora.android.ui.REFOCUS_TOUCH_GUARD_MS
import to.spora.android.ui.RefocusTouchGuard

class RefocusTouchGuardTest {

    @Test
    fun `nothing is dropped before the window has had focus`() {
        val guard = RefocusTouchGuard()
        assertFalse(guard.drops(0))
        assertFalse(guard.drops(10_000))
    }

    @Test
    fun `a second tap on the prompt that covered the window is dropped`() {
        // The times of the MIUI case: the dialog took focus back at 26.673
        // and the second tap went down at 26.779
        val guard = RefocusTouchGuard()
        guard.onWindowFocusChanged(false, 5_000)
        guard.onWindowFocusChanged(true, 26_673)
        assertTrue(guard.drops(26_779))
    }

    @Test
    fun `a touch queued before focus came back is dropped`() {
        val guard = RefocusTouchGuard()
        guard.onWindowFocusChanged(true, 1_000)
        assertTrue(guard.drops(990))
    }

    @Test
    fun `touches after the guard pass`() {
        val guard = RefocusTouchGuard()
        guard.onWindowFocusChanged(true, 1_000)
        assertTrue(guard.drops(1_000 + REFOCUS_TOUCH_GUARD_MS - 1))
        assertFalse(guard.drops(1_000 + REFOCUS_TOUCH_GUARD_MS))
        // Losing focus does not drop anything by itself
        guard.onWindowFocusChanged(false, 3_000)
        assertFalse(guard.drops(3_100))
    }

    @Test
    fun `each return of focus starts the guard again`() {
        val guard = RefocusTouchGuard()
        guard.onWindowFocusChanged(true, 1_000)
        assertFalse(guard.drops(5_000))
        guard.onWindowFocusChanged(false, 6_000)
        guard.onWindowFocusChanged(true, 9_000)
        assertTrue(guard.drops(9_200))
        assertFalse(guard.drops(9_000 + REFOCUS_TOUCH_GUARD_MS))
    }
}
