package to.spora.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientTunnelTest {
    private val tunnel = ClientTunnel()
    private var cancels = 0

    private fun begin() = tunnel.begin { cancels++ }

    private fun fd(): Int? {
        var seen: Int? = null
        tunnel.withTunFd { seen = it }
        return seen
    }

    @Test
    fun `a stop during the dial cancels it and refuses its late tunnel`() {
        val attempt = begin()
        assertNull(tunnel.stop())
        assertEquals(1, cancels)
        assertTrue(attempt.stopped)
        assertFalse(tunnel.isCurrent(attempt))

        // The cancel came as the dial finished: the handle is the caller's
        // to disconnect, and the slot holds neither it nor its descriptor.
        assertFalse(tunnel.adopt(attempt, handle = 7, fd = 42))
        assertNull(tunnel.handle())
        assertNull(fd())
        assertNull(tunnel.stop())
    }

    @Test
    fun `a finished connect is kept until a stop hands it back once`() {
        val attempt = begin()
        assertTrue(tunnel.adopt(attempt, handle = 7, fd = 42))
        assertTrue(tunnel.isCurrent(attempt))
        assertEquals(7, tunnel.handle())
        assertEquals(42, fd())

        assertEquals(7, tunnel.stop())
        assertEquals(1, cancels) // a finished dial's cancel does nothing in the core
        assertFalse(tunnel.isCurrent(attempt))
        assertNull(tunnel.handle())
        assertNull(fd())
        assertNull(tunnel.stop())
        assertEquals(1, cancels)
    }

    @Test
    fun `a newer connect stops an older one still dialing`() {
        val old = begin()
        val new = begin()
        assertEquals(1, cancels)
        assertTrue(old.stopped)
        assertFalse(tunnel.adopt(old, handle = 7, fd = 42))
        assertTrue(tunnel.adopt(new, handle = 8, fd = 43))
        assertEquals(8, tunnel.handle())
        assertEquals(43, fd())
    }

    @Test
    fun `a failed connect ends itself and leaves a newer one alone`() {
        val failed = begin()
        assertTrue(tunnel.adopt(failed, handle = 7, fd = 42))
        // its tunnel came up, then setting up the routes failed
        assertEquals(7, tunnel.end(failed))
        assertNull(fd())

        val older = begin()
        val newer = begin()
        assertTrue(tunnel.adopt(newer, handle = 8, fd = 43))
        assertNull(tunnel.end(older))
        assertTrue(tunnel.isCurrent(newer))
        assertEquals(8, tunnel.handle())
    }

    @Test
    fun `nothing to stop is nothing`() {
        assertNull(tunnel.stop())
        assertEquals(0, cancels)
        assertNull(fd())
    }
}
