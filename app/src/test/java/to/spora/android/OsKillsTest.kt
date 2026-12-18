package to.spora.android

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OsKillsTest {

    private val pkg = "to.spora.android"

    private fun summary(sharing: Boolean, connected: Boolean) =
        OsKills.encodeSummary(OsKills.Work(sharing, connected))

    private fun exit(
        at: Long,
        reason: Int = ApplicationExitInfo.REASON_OTHER,
        summary: ByteArray? = summary(sharing = true, connected = false),
        process: String = pkg,
    ) = OsKills.Exit(at, reason, process, summary, "ScreenOffCPUCheckKill")

    @Test
    fun `summary round-trips what runs`() {
        for (sharing in listOf(false, true)) {
            for (connected in listOf(false, true)) {
                assertEquals(
                    OsKills.Work(sharing, connected),
                    OsKills.decodeSummary(summary(sharing, connected)),
                )
            }
        }
    }

    @Test
    fun `summary fits the platform's limit`() {
        assertTrue(summary(sharing = true, connected = true).size <= 128)
    }

    @Test
    fun `a summary that is not ours is unknown`() {
        assertNull(OsKills.decodeSummary(null))
        assertNull(OsKills.decodeSummary(ByteArray(0)))
        assertNull(OsKills.decodeSummary("other".toByteArray()))
    }

    @Test
    fun `a system kill while sharing is reported`() {
        val kill = OsKills.latestKill(listOf(exit(at = 100)), pkg, toldUpToMs = 0)!!
        assertEquals(100, kill.timestampMs)
        assertTrue(kill.sharing)
        assertFalse(kill.connected)
        assertEquals(ApplicationExitInfo.REASON_OTHER, kill.reason)
        assertEquals("ScreenOffCPUCheckKill", kill.description)
    }

    @Test
    fun `a system kill while connected is reported`() {
        val exits = listOf(exit(at = 100, summary = summary(sharing = false, connected = true)))
        val kill = OsKills.latestKill(exits, pkg, toldUpToMs = 0)!!
        assertFalse(kill.sharing)
        assertTrue(kill.connected)
    }

    @Test
    fun `a process that ran nothing is not reported`() {
        val exits = listOf(exit(at = 100, summary = summary(sharing = false, connected = false)))
        assertNull(OsKills.latestKill(exits, pkg, toldUpToMs = 0))
    }

    @Test
    fun `an exit without our summary is not reported`() {
        // An older release's process, or one that died before it set one
        assertNull(OsKills.latestKill(listOf(exit(at = 100, summary = null)), pkg, toldUpToMs = 0))
    }

    @Test
    fun `what the user or Spora caused is not reported`() {
        for (reason in listOf(
            ApplicationExitInfo.REASON_UNKNOWN, // a restart of the phone
            ApplicationExitInfo.REASON_EXIT_SELF,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            ApplicationExitInfo.REASON_PERMISSION_CHANGE,
            ApplicationExitInfo.REASON_USER_REQUESTED,
            ApplicationExitInfo.REASON_USER_STOPPED,
            ApplicationExitInfo.REASON_DEPENDENCY_DIED,
            16, // REASON_PACKAGE_UPDATED (API 34)
        )) {
            assertNull("reason $reason", OsKills.latestKill(listOf(exit(at = 100, reason = reason)), pkg, 0))
        }
    }

    @Test
    fun `the system's kills are reported`() {
        for (reason in listOf(
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_OTHER,
            14, // REASON_FREEZER (API 33)
        )) {
            assertEquals("reason $reason", 100L, OsKills.latestKill(listOf(exit(at = 100, reason = reason)), pkg, 0)?.timestampMs)
        }
    }

    @Test
    fun `what the user was told of is not reported again`() {
        assertNull(OsKills.latestKill(listOf(exit(at = 100)), pkg, toldUpToMs = 100))
        assertEquals(101L, OsKills.latestKill(listOf(exit(at = 101)), pkg, toldUpToMs = 100)?.timestampMs)
    }

    @Test
    fun `the newest kill wins, past later idle exits`() {
        val exits = listOf(
            exit(at = 100),
            exit(at = 300, summary = summary(sharing = false, connected = true)),
            // Later, a process that ran nothing ended: the kill still counts
            exit(at = 500, reason = ApplicationExitInfo.REASON_LOW_MEMORY, summary = summary(false, false)),
        )
        val kill = OsKills.latestKill(exits, pkg, toldUpToMs = 0)!!
        assertEquals(300, kill.timestampMs)
        assertTrue(kill.connected)
    }

    @Test
    fun `other processes of the package are not reported`() {
        assertNull(OsKills.latestKill(listOf(exit(at = 100, process = "$pkg:other")), pkg, 0))
    }
}
