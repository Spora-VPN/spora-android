package to.spora.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Tells the user, at the next run, that the system ended Spora's process
 * while a share or a connection was running in it: phone makers' power
 * managers do (MIUI's kills a sharer for its CPU use with the screen off),
 * and nothing restarts what was running. The user is told what happened and
 * which setting keeps it from happening again; nothing is restarted.
 *
 * Android 11+ only: it keeps why each of the app's processes ended
 * ([ApplicationExitInfo]) together with a summary the process left for
 * itself ([ActivityManager.setProcessStateSummary]). The running process
 * keeps that summary saying whether it carries a share or a connection; at
 * the next start the latest such exit that the system caused (not the user,
 * not a crash) and the user has not been told of yet is [pending].
 */
object OsKills {
    /** What the ended process carried, when it ended and why. */
    data class Kill(
        val timestampMs: Long,
        val sharing: Boolean,
        val connected: Boolean,
        val reason: Int,
        val description: String?,
    )

    /** What a process carries; written into its state summary. */
    @VisibleForTesting
    internal data class Work(val sharing: Boolean, val connected: Boolean)

    /** One past exit, as [ApplicationExitInfo] tells it. */
    @VisibleForTesting
    internal data class Exit(
        val timestampMs: Long,
        val reason: Int,
        val processName: String,
        val summary: ByteArray?,
        val description: String? = null,
    )

    private const val TAG = "OsKills"
    private const val PREFS = "os_kills"
    // The newest exit the user was told of: older ones are never shown again
    private const val KEY_TOLD_UP_TO = "told_up_to_ms"

    // Summary format: this prefix, then 's' when a share runs, 'c' when a
    // connection does. A process that never set one (a release before this)
    // carried something unknown, and is not reported.
    private const val SUMMARY_PREFIX = "k1"

    // ApplicationExitInfo.REASON_FREEZER is API 33
    private const val REASON_FREEZER = 14

    private val _pending = MutableStateFlow<Kill?>(null)
    val pending: StateFlow<Kill?> = _pending.asStateFlow()

    /**
     * At process start (off the main thread): reads what the previous
     * processes left, then keeps this one's summary in step with what runs.
     */
    fun start(context: Context, scope: CoroutineScope) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val app = context.applicationContext
        val am = app.getSystemService(ActivityManager::class.java) ?: return
        // Not behind the read below: a share started by a cold service start
        // must be in the summary from its first moment
        scope.launch { keepSummary(am) }
        scope.launch {
            try {
                findKill(app, am)
            } catch (t: Throwable) {
                SporaLog.w(TAG, "past exits could not be read", t)
            }
        }
    }

    /** The notice was shown and closed: never again for this exit. */
    fun acknowledge(context: Context) {
        val kill = _pending.value ?: return
        _pending.value = null
        prefs(context).edit().putLong(KEY_TOLD_UP_TO, kill.timestampMs).apply()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun keepSummary(am: ActivityManager) {
        combine(ShareState.uiState, ConnectState.uiState) { share, connect ->
            Work(
                sharing = share.activeShares.isNotEmpty() || share.startingIds.isNotEmpty(),
                connected = connect.isConnected || connect.isConnecting,
            )
        }
            .distinctUntilChanged()
            .collect { work ->
                try {
                    am.setProcessStateSummary(encodeSummary(work))
                } catch (t: Throwable) {
                    SporaLog.w(TAG, "process state summary not set", t)
                }
            }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun findKill(app: Context, am: ActivityManager) {
        val exits = am.getHistoricalProcessExitReasons(app.packageName, 0, 0).map {
            Exit(
                timestampMs = it.timestamp,
                reason = it.reason,
                processName = it.processName,
                summary = it.processStateSummary,
                description = it.description,
            )
        }
        val told = prefs(app).getLong(KEY_TOLD_UP_TO, 0L)
        val kill = latestKill(exits, app.packageName, told) ?: return
        // What the system said is for bug reports: MIUI names its killer
        // and the CPU use that set it off there
        SporaLog.w(
            TAG,
            "the system ended the process at ${java.time.Instant.ofEpochMilli(kill.timestampMs)} " +
                "(sharing ${kill.sharing}, connected ${kill.connected}): " +
                "reason ${kill.reason}, ${kill.description ?: "no description"}",
        )
        _pending.value = kill
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @VisibleForTesting
    internal fun encodeSummary(work: Work): ByteArray =
        buildString {
            append(SUMMARY_PREFIX)
            if (work.sharing) append('s')
            if (work.connected) append('c')
        }.toByteArray(Charsets.US_ASCII)

    /** Null when the summary is not one of ours (none, or an older release's). */
    @VisibleForTesting
    internal fun decodeSummary(summary: ByteArray?): Work? {
        val text = summary?.toString(Charsets.US_ASCII) ?: return null
        if (!text.startsWith(SUMMARY_PREFIX)) return null
        val flags = text.substring(SUMMARY_PREFIX.length)
        return Work(sharing = 's' in flags, connected = 'c' in flags)
    }

    /**
     * Ended by the system, as opposed to the user (force stop, a revoked
     * permission), Spora itself (a crash, an ANR), an update, or a restart of
     * the phone (which leaves no reason: UNKNOWN). MIUI's own killers report
     * OTHER; others kill by signal.
     *
     * A cleaner that force-stops the app reports USER_REQUESTED, like the
     * user's own force stop, and is not told apart from it.
     */
    @VisibleForTesting
    internal fun systemKilled(reason: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_OTHER,
        REASON_FREEZER,
        -> true
        else -> false
    }

    /**
     * The newest exit after [toldUpToMs] of the main process that the system
     * caused while a share or a connection ran in it.
     */
    @VisibleForTesting
    internal fun latestKill(exits: List<Exit>, processName: String, toldUpToMs: Long): Kill? =
        exits
            .filter { it.processName == processName && it.timestampMs > toldUpToMs }
            .filter { systemKilled(it.reason) }
            .mapNotNull { exit ->
                val work = decodeSummary(exit.summary) ?: return@mapNotNull null
                if (!work.sharing && !work.connected) return@mapNotNull null
                Kill(exit.timestampMs, work.sharing, work.connected, exit.reason, exit.description)
            }
            .maxByOrNull { it.timestampMs }

    @VisibleForTesting
    internal fun reset() {
        _pending.value = null
    }
}
