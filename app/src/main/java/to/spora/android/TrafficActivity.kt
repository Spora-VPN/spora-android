package to.spora.android

import uniffi.spora_ffi.activityLevels
import uniffi.spora_ffi.trafficActivity

/**
 * The activity strip's bars for a running share or connection (spora-core's
 * `traffic`): one a second, oldest first; 0 = an idle second (a dot), 1, 2
 * and 3 = a bar of 30%, 60% and the full height.
 */
object TrafficActivity {
    /**
     * Made-up traffic for debug builds' injected states (bytes in a given
     * Unix second of a given handle), which have no running share or tunnel
     * behind them. The core maps it like real traffic. Null: real traffic.
     */
    @Volatile
    var demo: ((handle: Int, second: Long) -> Long)? = null

    /** The last [bars] bars of [handle]'s run; null once the run is gone. */
    fun levels(handle: Int, bars: Int): ByteArray? {
        demo?.let { bytesAt ->
            val now = System.currentTimeMillis() / 1000
            return try {
                activityLevels((bars downTo 1).map { bytesAt(handle, now - it).toULong() })
            } catch (e: Throwable) {
                null
            }
        }
        return try {
            trafficActivity(handle, bars.toUInt())
        } catch (e: Throwable) {
            // InvalidHandle: the run just ended, and the strip goes with it.
            null
        }
    }
}
