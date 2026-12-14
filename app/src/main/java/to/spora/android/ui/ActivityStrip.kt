package to.spora.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import to.spora.android.TrafficActivity
import to.spora.android.ui.theme.ColorSuccessDot

private val BarWidth = 2.dp
private val BarGap = 2.dp

/**
 * The activity strip, Spora's data-viz language: the run's real traffic, one
 * 2dp bar a second, newest on the right, at the three heights the core picks
 * (spora-core's `traffic::activity_levels`), a faint dot for an idle second.
 * As many bars as fit the width; read once a second while the app is in
 * front. Decorative: hidden from accessibility, like the status it sits by.
 */
@Composable
fun ActivityStrip(
    handle: Int?,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
    color: Color = ColorSuccessDot,
    opacity: Float = 0.75f,
    dotOpacity: Float = 0.28f,
) {
    val density = LocalDensity.current
    var bars by remember { mutableIntStateOf(0) }
    var levels by remember(handle) { mutableStateOf<ByteArray?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(handle, bars, lifecycle) {
        if (handle == null || bars == 0) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                levels = TrafficActivity.levels(handle, bars)
                // Just after the next second turns over, when the core has
                // one more whole second to show.
                delay(1_050 - System.currentTimeMillis() % 1_000)
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged {
                val step = with(density) { (BarWidth + BarGap).toPx() }
                val gap = with(density) { BarGap.toPx() }
                bars = ((it.width + gap) / step).toInt()
            },
    ) {
        val barWidth = BarWidth.toPx()
        val step = barWidth + BarGap.toPx()
        val shown = levels
        val count = ((size.width + BarGap.toPx()) / step).toInt()
        for (i in 0 until count) {
            // Until the first reading, and for seconds the core has not
            // got, an idle second: the strip keeps its shape.
            val level = shown?.getOrNull(i - (count - shown.size))?.toInt() ?: 0
            val x = i * step
            if (level <= 0) {
                drawRect(
                    color = color,
                    alpha = dotOpacity,
                    topLeft = Offset(x, size.height - barWidth),
                    size = Size(barWidth, barWidth),
                )
                continue
            }
            val h = size.height * when (level) {
                1 -> 0.3f
                2 -> 0.6f
                else -> 1f
            }
            drawRoundRect(
                color = color,
                alpha = opacity,
                topLeft = Offset(x, size.height - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
        }
    }
}
