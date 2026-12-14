package to.spora.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug-build-only hook for driving UI state from adb, so any screen state
 * (errors, multiple active shares, connecting, …) can be reached without a
 * relay or peer:
 *
 *   adb shell am broadcast -n to.spora.android/.DebugStateReceiver \
 *     -a to.spora.android.debug.STATE --es cmd connect-failed --es msg "relay unreachable"
 *
 * Seeded connections live only in the in-memory state singletons — nothing is
 * persisted, so a process restart returns to real data. The receiver is
 * declared only in the debug manifest and protected by the DUMP permission,
 * which the adb shell holds but ordinary apps cannot obtain.
 */
class DebugStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd") ?: return
        val id = intent.getStringExtra("id")
        // e.g. --es err INVALID_URL / SHARE_LINK_LOST; defaults to GENERIC
        val err = intent.getStringExtra("err")
            ?.let { runCatching { UserError.valueOf(it) }.getOrNull() }
            ?: UserError.GENERIC
        SporaLog.d(TAG, "cmd=$cmd id=$id err=$err")
        when (cmd) {
            "seed" -> {
                val shares = intent.getIntExtra("shares", 0)
                val uses = intent.getIntExtra("uses", 0)
                ShareState.loadConnections((1..shares).map { i ->
                    SharedConnection("debug-share-$i", LABELS[(i - 1) % LABELS.size], DEBUG_SHARE)
                })
                ConnectState.loadConnections((1..uses).map { i ->
                    SavedUseConnection(
                        "debug-use-$i",
                        LABELS[(i - 1) % LABELS.size],
                        "https://spora.to/s/" + TOKENS[(i - 1) % TOKENS.size],
                    )
                })
            }
            "share-starting" -> ShareState.starting(id ?: return)
            "share-started" -> ShareState.started(
                id ?: return,
                // One handle per id, so that each strip draws its own traffic.
                handle = DEBUG_HANDLE + (id.hashCode() and 0xff),
                url = intent.getStringExtra("url") ?: "https://spora.to/s/debugurl",
            )
            "share-failed" -> ShareState.failed(id ?: return, err)
            "share-stopped" -> ShareState.stopped(id ?: return)
            "connect-connecting" -> ConnectState.connecting(id)
            "connect-connected" -> {
                ConnectState.connecting(id)
                ConnectState.connected(DEBUG_TUNNEL_HANDLE)
            }
            "connect-failed" -> ConnectState.failed(err, id)
            // Made-up traffic for every activity strip: --es kind
            // browse (default) | download | idle | off (real traffic again)
            "traffic" -> {
                val kind = intent.getStringExtra("kind") ?: "browse"
                TrafficActivity.demo = if (kind == "off") null else { handle, second ->
                    demoBytes(kind, handle, second)
                }
            }
            "connect-disconnected" -> ConnectState.disconnected()
            "reset" -> {
                SharedConnectionStore.init(context)
                UseConnectionStore.init(context)
                ShareState.loadConnections(SharedConnectionStore.getAll())
                ConnectState.loadConnections(UseConnectionStore.getAll())
            }
            else -> SporaLog.w(TAG, "Unknown cmd: $cmd")
        }
    }

    private companion object {
        const val TAG = "DebugStateReceiver"
        const val DEBUG_HANDLE = 9000
        const val DEBUG_TUNNEL_HANDLE = 9001

        /** A number in [0, 1) for [x] (splitmix64), the same every time. */
        fun noise(x: Long): Double {
            var z = x * -0x61c8864680b583ebL
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            z = z xor (z ushr 31)
            return (z ushr 11).toDouble() / (1L shl 53)
        }

        /** Bytes a second, roughly as a person browsing, idling or downloading. */
        fun demoBytes(kind: String, handle: Int, second: Long): Long {
            val r = { salt: Long -> noise(salt * 1_000_003 + handle) }
            val chatter = if (r(second) < 0.05) (300 + r(second + 7) * 1_500).toLong() else 0L
            return when (kind) {
                "idle" -> chatter
                "download" -> if (r(second) < 0.05) 2_000_000 else (9_000_000 + r(second) * 3_000_000).toLong()
                else -> {
                    // A page every 15 s or so: a burst of 1-3 s, then its tail.
                    val block = Math.floorDiv(second, 15L)
                    val start = block * 15 + (r(block * 31) * 8).toLong()
                    val len = 1 + (r(block * 37) * 3).toInt()
                    val off = second - start
                    when {
                        r(block * 41) < 0.25 -> chatter
                        off in 0 until len -> ((200_000 + r(block * 43) * 2_800_000) * Math.pow(0.45, off.toDouble())).toLong()
                        off in len until len + 3 -> (5_000 + r(second) * 25_000).toLong()
                        else -> chatter
                    }
                }
            }
        }

        // base64("debug") — toggling a seeded share on will feed this to the real
        // startShare() FFI call and fail (not a share), which conveniently
        // exercises the error path.
        const val DEBUG_SHARE = "ZGVidWc="

        val LABELS = listOf("Mom's Phone", "Anya", "Office", "Dacha", "Backup")

        // Made-up tokens shaped like real ones (48 base64url chars), so
        // screenshots (store listing included) show plausible links.
        val TOKENS = listOf(
            "h6oq8ZpkfGm6hBxCiiL11CLePU8hH4n9S71H3l7DXmWKjoJU",
            "xde8UW0nmCwxxcsAPUe5kojq_vc7rCl7makGphbrvh1VbwE5",
            "Rjy3-6BcAqGpg6aIUofGJNmPEJJI-YxmLRAluE0tj4GhnhZz",
        )
    }
}
