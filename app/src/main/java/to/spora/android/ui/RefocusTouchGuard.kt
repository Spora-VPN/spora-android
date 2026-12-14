package to.spora.android.ui

import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView

// How long after a window gains focus a touch on it is taken to be meant for
// whatever covered it. A double tap's second touch comes within 300 ms
// (ViewConfiguration's double-tap timeout) of the first one's release, and
// focus comes back only after that release, so 500 ms covers it with room;
// no one reads a modal and taps it that fast.
internal const val REFOCUS_TOUCH_GUARD_MS = 500L

/**
 * Drops touches that start right after a window (re)gains focus.
 *
 * On a first launch from a share link, the notification permission prompt
 * comes up over the link's dialog. A second tap on the prompt's button (a
 * double tap, or a tap while it animates out) lands on the dialog as soon as
 * the prompt is gone: MIUI puts Allow over the dialog's scrim, which dismissed
 * the dialog and its link; on stock Android, Don't allow sits over SAVE
 * CONNECTION, which saved the link and asked for VPN consent.
 *
 * Times are [SystemClock.uptimeMillis], the clock of input events.
 */
internal class RefocusTouchGuard(private val guardMillis: Long = REFOCUS_TOUCH_GUARD_MS) {
    private var focusedAt: Long? = null

    fun onWindowFocusChanged(hasFocus: Boolean, uptimeMillis: Long) {
        if (hasFocus) focusedAt = uptimeMillis
    }

    /** Whether a touch that went down at [downUptimeMillis] is to be dropped. */
    fun drops(downUptimeMillis: Long): Boolean {
        val at = focusedAt ?: return false
        // A touch that went down before focus came back was queued behind
        // whatever had it: dropped too
        return downUptimeMillis < at + guardMillis
    }
}

/** A guard fed by the focus of the window this composition is drawn in. */
@Composable
internal fun rememberRefocusTouchGuard(): RefocusTouchGuard {
    val guard = remember { RefocusTouchGuard() }
    val view = LocalView.current
    DisposableEffect(view) {
        // Shown as the window took focus, before this ran
        if (view.hasWindowFocus()) guard.onWindowFocusChanged(true, SystemClock.uptimeMillis())
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            guard.onWindowFocusChanged(hasFocus, SystemClock.uptimeMillis())
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            view.viewTreeObserver.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(listener)
        }
    }
    return guard
}

/**
 * Hides the gestures [guard] drops from everything after this modifier in the
 * chain and from the children: put it before their clickables. Each gesture
 * goes whole, its down, moves and release.
 */
internal fun Modifier.dropTouches(guard: RefocusTouchGuard): Modifier = pointerInput(guard) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!guard.drops(down.uptimeMillis)) return@awaitEachGesture
        down.consume()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
