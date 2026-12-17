package to.spora.android

/**
 * Who holds the client tunnel, across the connect that makes it and the stop
 * that ends it. `ConnectVpnService` keeps one; every method is safe from any
 * thread.
 *
 * The core's `connect()` blocks through the whole relay dial (seconds when a
 * relay address answers nothing), and the user may stop meanwhile. So:
 *
 * - A stop cancels the dial in flight ([Attempt]'s `cancelDial`, the core's
 *   `ConnectCanceller`). Left to finish, the dial would still authenticate
 *   to the share, which serves one session at a time and takes the newest,
 *   knocking off whatever the user connected to since.
 * - The TUN descriptor is the caller's while `connect()` is in flight and on
 *   every error it throws (a cancel included), the core's once it returned a
 *   handle. The connect coroutine alone closes it in the first case, the
 *   core alone (on `disconnect`) in the second: a stop never closes it, as
 *   it used to while `connect()` still had its number, which the core then
 *   wrapped and closed a second time when its tunnel ended.
 * - A connect that returned a handle all the same (the cancel came as it
 *   finished) is not [adopt]ed: its caller disconnects it at once.
 */
internal class ClientTunnel {
    /** One connect: its dial's cancel, and whether a stop came for it. */
    class Attempt internal constructor(private val cancelDial: () -> Unit) {
        @Volatile
        var stopped: Boolean = false
            private set

        internal fun stop() {
            stopped = true
            cancelDial()
        }
    }

    private var current: Attempt? = null
    private var handle: Int? = null
    private var tunFd: Int = -1

    /**
     * A connect is starting; [cancelDial] stops its dial. An earlier one still
     * in flight is stopped (its result will not be adopted).
     */
    @Synchronized
    fun begin(cancelDial: () -> Unit): Attempt {
        current?.stop()
        return Attempt(cancelDial).also { current = it }
    }

    /**
     * [attempt]'s `connect()` returned [handle], whose tunnel owns [fd] from
     * now on. True: the tunnel is kept, for [stop] to hand back. False: a stop
     * (or a newer connect) came first, and the caller must disconnect
     * [handle] itself.
     */
    @Synchronized
    fun adopt(attempt: Attempt, handle: Int, fd: Int): Boolean {
        if (attempt !== current || attempt.stopped) return false
        this.handle = handle
        tunFd = fd
        return true
    }

    /** Whether [attempt] is the connect being served and no stop came for it. */
    @Synchronized
    fun isCurrent(attempt: Attempt): Boolean = attempt === current && !attempt.stopped

    /** The running tunnel's handle, if one was adopted and not stopped. */
    @Synchronized
    fun handle(): Int? = handle

    /**
     * Stop: the dial in flight, if any, is cancelled, and the running
     * tunnel's handle (null when there is none) is handed back, once, for the
     * caller to disconnect.
     */
    @Synchronized
    fun stop(): Int? {
        current?.stop()
        current = null
        val taken = handle
        handle = null
        tunFd = -1
        return taken
    }

    /**
     * [attempt] failed: if it is still the connect being served, it ends here
     * and its tunnel's handle, if it had one adopted, is handed back to
     * disconnect. A newer connect is left alone.
     */
    @Synchronized
    fun end(attempt: Attempt): Int? {
        if (attempt !== current) return null
        return stop()
    }

    /**
     * Run [block] on the running tunnel's descriptor, with no stop able to
     * take it meanwhile (so the number is still the core's open TUN, not one
     * the core closed and the process reused). False when there is none.
     */
    @Synchronized
    fun withTunFd(block: (Int) -> Unit): Boolean {
        if (tunFd < 0) return false
        block(tunFd)
        return true
    }
}
