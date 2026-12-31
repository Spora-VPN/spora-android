package to.spora.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.system.Os
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * VPN service for the client/connect mode.
 *
 * Uses a two-phase TUN establishment:
 * 1. Create TUN with no routes so STUN negotiation uses normal network
 * 2. After connect + socket protection, re-establish TUN with 0.0.0.0/0 route
 *    and use dup2 to swap the fd Rust is using
 *
 * Who owns the tunnel and its descriptor while connect() blocks, and what a
 * stop does to a dial in flight: [ClientTunnel].
 */
class ConnectVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunnel = ClientTunnel()
    @Volatile private var currentMtu: Int = DEFAULT_MTU
    @Volatile private var fullRoutesEstablished: Boolean = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val handle = tunnel.handle() ?: return
            try {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        SporaLog.d(TAG, "Screen ON — setting keepalive to 20s")
                        uniffi.spora_ffi.setKeepalive(handle, 20u)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        SporaLog.d(TAG, "Screen OFF — disabling keepalive")
                        uniffi.spora_ffi.setKeepalive(handle, 0u)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                val url = intent.getStringExtra(EXTRA_URL)
                val connectionId = intent.getStringExtra(EXTRA_CONNECTION_ID)
                if (url != null) {
                    startConnecting(url, connectionId)
                } else {
                    SporaLog.e(TAG, "Connect intent missing URL extra")
                    ConnectState.failed(UserError.GENERIC)
                    stopSelf()
                }
            }
            ACTION_DISCONNECT -> disconnect()
        }
        return START_NOT_STICKY
    }

    private fun startConnecting(url: String, connectionId: String?) {
        val currentState = ConnectState.uiState.value
        if (currentState.isConnecting || currentState.isConnected) return

        // The dial's cancel, for a stop that comes while connect() blocks.
        val canceller = uniffi.spora_ffi.ConnectCanceller()
        val attempt = tunnel.begin { canceller.cancel() }
        ConnectState.connecting(connectionId)
        startForeground(
            NOTIFICATION_ID,
            buildNotification(
                contentText = getString(R.string.notif_vpn_connecting),
                isOngoing = true,
                includeDisconnectAction = true,
            ),
        )

        serviceScope.launch {
            // Stopped before this coroutine ran: no interface to make.
            if (attempt.stopped) return@launch
            try {
                // Phase 1: Create TUN with no routes so STUN packets use normal network
                val initialBuilder = Builder()
                    .setSession("Spora VPN")
                    .addAddress(TUN_ADDRESS, TUN_PREFIX_LENGTH)
                    .setMtu(DEFAULT_MTU)

                val iface = initialBuilder.establish()
                    ?: throw IllegalStateException("Failed to establish VPN interface")
                val tunFd = iface.fd

                // Phase 2: Connect (blocks during STUN). Rust calls back to protect sockets.
                val protector = object : uniffi.spora_ffi.SocketProtectorCallback {
                    override fun protect(fd: Int) {
                        this@ConnectVpnService.protect(fd)
                    }
                }
                val mtuCallback = object : uniffi.spora_ffi.MtuCallback {
                    override fun onMtu(mtu: Int) {
                        SporaLog.d(TAG, "MTU callback: mtu=$mtu")
                        currentMtu = mtu
                        if (fullRoutesEstablished) {
                            rebuildTun(mtu)
                        }
                    }
                }
                val handle = try {
                    uniffi.spora_ffi.connect(
                        url,
                        tunFd,
                        protector,
                        mtuCallback,
                        recordDir = Diagnostics.recordDir(this@ConnectVpnService),
                        canceller = canceller,
                    )
                } catch (t: Throwable) {
                    // On every error, a cancel included, the core has left
                    // the descriptor to us.
                    try { iface.close() } catch (_: Exception) {}
                    throw t
                }
                // The core owns the descriptor now and closes it on
                // disconnect: let the interface object go without closing it
                // (fdsan would also abort on the core's close otherwise).
                iface.detachFd()
                if (!tunnel.adopt(attempt, handle, tunFd)) {
                    // Stopped as connect() returned: the tunnel it made must
                    // be torn down, not activated.
                    SporaLog.i(TAG, "connected after a stop; disconnecting")
                    try { uniffi.spora_ffi.disconnect(handle) } catch (_: Exception) {}
                    return@launch
                }

                // Phase 3: Re-establish TUN with full route and swap fd.
                // Use currentMtu which may have been updated by the MTU callback
                // during connect().
                rebuildTun(currentMtu)
                fullRoutesEstablished = true
            } catch (t: Throwable) {
                if (attempt.stopped) {
                    // A stop came meanwhile (the dial cancelled, or a late
                    // failure): it took whatever tunnel there was.
                    return@launch
                }
                SporaLog.e(TAG, "connect failed", t)
                ConnectState.failed(t.toUserError())
                try {
                    // Separate id: the foreground notification (NOTIFICATION_ID)
                    // is removed by the system when the service stops below.
                    notify(
                        buildNotification(
                            contentText = getString(R.string.notif_vpn_error, getString(t.toUserError().messageRes)),
                            isOngoing = false,
                            includeDisconnectAction = false,
                        ),
                        id = ERROR_NOTIFICATION_ID,
                    )
                } catch (_: Exception) {}
                // Its tunnel, if it came up before the routes failed.
                releaseTunnel(tunnel.end(attempt))
                stopSelf()
                return@launch
            }

            // The rest runs on the main thread, where disconnect() and the
            // screen broadcasts are delivered, so it serializes with both: a
            // disconnect that came while connect() was finishing is seen
            // here (no receiver left registered, no "Connected" posted after
            // the teardown), and no screen broadcast is handled between
            // reading the screen state and applying it.
            withContext(Dispatchers.Main) {
                if (!tunnel.isCurrent(attempt)) return@withContext
                ConnectState.connected(tunnel.handle())

                // Toggle keepalive based on screen state
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                }
                registerReceiver(screenReceiver, filter)

                // Usually the screen is on when they connect, but it may have
                // gone off while connect() was blocked (or this is a start
                // with the screen off): then the tunnel starts dormant,
                // exactly as the screen-off broadcast it missed would have
                // left it.
                try {
                    val screenOn = getSystemService(PowerManager::class.java)?.isInteractive != false
                    tunnel.handle()?.let { uniffi.spora_ffi.setKeepalive(it, if (screenOn) 20u else 0u) }
                } catch (_: Exception) {}

                try {
                    // "Connected — Dana's Home" when the label is known (design 5d)
                    val label = connectionId?.let { id ->
                        ConnectState.uiState.value.savedConnections.find { it.id == id }?.label
                    }
                    notify(
                        buildNotification(
                            contentText = if (label != null) {
                                getString(R.string.notif_vpn_connected_name, label.isolated())
                            } else {
                                getString(R.string.notif_vpn_connected)
                            },
                            isOngoing = true,
                            includeDisconnectAction = true,
                        )
                    )
                } catch (_: Exception) {}
            }
        }
    }

    private fun rebuildTun(mtu: Int) {
        // Never a full-route interface for a tunnel a stop already took.
        if (tunnel.handle() == null) return
        val newInterface = Builder()
            .setSession("Spora VPN")
            .addAddress(TUN_ADDRESS, TUN_PREFIX_LENGTH)
            .addRoute("0.0.0.0", 0)
            // The sharer's DNS forwarder, at its synthetic tunnel address
            // (spora-core `dns::PROXY_ADDR`): queries are answered from the
            // sharer's own resolvers, whatever they are. A convention both
            // ends are built to; nothing is negotiated.
            .addDnsServer(uniffi.spora_ffi.dnsForwarderAddress())
            .setMtu(mtu)
            .addDisallowedApplication("com.google.android.gms")
            .establish()
            ?: throw IllegalStateException("Failed to re-establish VPN interface")

        try {
            // Onto the descriptor the core reads, while it is still the
            // core's open TUN: a stop that took the tunnel meanwhile leaves
            // a number the core closes and the process may reuse.
            val swapped = tunnel.withTunFd { fd -> Os.dup2(newInterface.fileDescriptor, fd) }
            if (swapped) SporaLog.d(TAG, "TUN re-established with MTU=$mtu")
        } finally {
            newInterface.close()
        }
    }

    private fun disconnect() {
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        ConnectState.disconnected()
        val handle = takeTunnel()
        // The FFI disconnect blocks; this runs on the main thread, so hand the
        // teardown to a scope that outlives the service (stopSelf below
        // triggers onDestroy, which cancels serviceScope).
        teardownScope.launch { releaseTunnel(handle) }
        stopForegroundCompat()
        stopSelf()
    }

    /**
     * Stops the tunnel: a dial in flight is cancelled (its coroutine closes
     * the descriptor it still owns), and the running tunnel's handle, if any,
     * is handed back for [releaseTunnel]. Safe from any thread.
     */
    private fun takeTunnel(): Int? {
        val taken = tunnel.stop()
        fullRoutesEstablished = false
        currentMtu = DEFAULT_MTU
        return taken
    }

    /**
     * Blocking Rust teardown — never call on the main thread. The core
     * closes the tunnel's descriptor, which only it owns.
     */
    private fun releaseTunnel(handle: Int?) {
        if (handle == null) return
        try { uniffi.spora_ffi.disconnect(handle) } catch (_: Exception) {}
    }

    private fun notify(notification: Notification, id: Int = NOTIFICATION_ID) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id, notification)
    }

    private fun buildNotification(
        contentText: String,
        isOngoing: Boolean,
        includeDisconnectAction: Boolean,
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_spora)
            .setColor(0xFF3E4A40.toInt()) // soil — the VPN family accent
            .setContentTitle(getString(R.string.notif_vpn_title))
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setContentIntent(openPendingIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(isOngoing)
            .setOnlyAlertOnce(true)

        if (includeDisconnectAction) {
            val disconnectIntent = Intent(this, ConnectVpnService::class.java)
                .setAction(ACTION_DISCONNECT)
            val disconnectPendingIntent = PendingIntent.getService(
                this,
                1,
                disconnectIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, getString(R.string.notif_vpn_disconnect), disconnectPendingIntent)
        }

        return builder.build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val existing = nm.getNotificationChannel(NOTIFICATION_CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.notif_vpn_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_vpn_channel_desc)
        }

        nm.createNotificationChannel(channel)
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
    }

    // Called by the system when another app becomes the active VPN or the user
    // kills the VPN from settings; without this the UI keeps saying "Connected".
    override fun onRevoke() {
        SporaLog.i(TAG, "VPN revoked by system")
        disconnect()
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        serviceScope.cancel()
        val handle = takeTunnel()
        teardownScope.launch { releaseTunnel(handle) }
        ConnectState.serviceStopped()
        super.onDestroy()
    }

    companion object {
        // Outlives any service instance so blocking FFI teardown finishes even
        // after onDestroy cancels serviceScope
        private val teardownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private const val TAG = "ConnectVpnService"
        private const val NOTIFICATION_CHANNEL_ID = "spora_vpn"
        private const val NOTIFICATION_ID = 2
        private const val ERROR_NOTIFICATION_ID = 3

        private const val ACTION_CONNECT = "to.spora.android.action.CONNECT"
        private const val ACTION_DISCONNECT = "to.spora.android.action.DISCONNECT"
        private const val EXTRA_URL = "url"
        private const val EXTRA_CONNECTION_ID = "connection_id"

        // VPN configuration
        private const val TUN_ADDRESS = "10.11.0.2"
        private const val TUN_PREFIX_LENGTH = 24
        private const val DEFAULT_MTU = 1280

        fun connect(context: Context, url: String, connectionId: String? = null) {
            val intent = Intent(context, ConnectVpnService::class.java)
                .setAction(ACTION_CONNECT)
                .putExtra(EXTRA_URL, url)
            if (connectionId != null) {
                intent.putExtra(EXTRA_CONNECTION_ID, connectionId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun disconnect(context: Context) {
            val intent = Intent(context, ConnectVpnService::class.java)
                .setAction(ACTION_DISCONNECT)
            context.startService(intent)
        }
    }
}
