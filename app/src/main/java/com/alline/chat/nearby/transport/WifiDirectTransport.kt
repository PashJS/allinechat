package com.alline.chat.nearby.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wi-Fi Direct transport. Best range from built-in APIs (~30–60 m+, through
 * walls) and high bandwidth — no Play Services required.
 *
 * Flow: discover peers → connect to the first → a group forms with one device as
 * "group owner" (GO). The GO runs a TCP server socket; the other dials in. Text
 * then rides a [SocketLink] over that socket.
 */
class WifiDirectTransport(private val appContext: Context) : BaseTransport() {

    private companion object {
        const val TAG = "WifiDirectTransport"
        const val PORT = 8988
    }

    override val kind = TransportKind.WIFI_DIRECT

    override fun requiredPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private val manager: WifiP2pManager? by lazy {
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    }
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null

    private val connected = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    // The connection-changed broadcast fires repeatedly; these ensure we only
    // ever spin up ONE server / client per session.
    private val serverStarted = AtomicBoolean(false)
    private val clientStarted = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var sockLink: SocketLink? = null

    @SuppressLint("MissingPermission")
    override fun start() {
        val mgr = manager
        if (mgr == null) {
            _link.value = LinkState.Unsupported("Wi-Fi Direct isn't available on this device.")
            return
        }
        channel = mgr.initialize(appContext, Looper.getMainLooper(), null)
        connected.set(false); connecting.set(false)
        serverStarted.set(false); clientStarted.set(false)
        _diag.value = null
        registerReceiver()
        _link.value = LinkState.Searching
        mgr.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {}
            override fun onFailure(reason: Int) {
                _link.value = LinkState.Error("Couldn't start discovery (code $reason).")
            }
        })
    }

    private fun registerReceiver() {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        }
        val r = object : BroadcastReceiver() {
            @SuppressLint("MissingPermission")
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> requestConnectionInfo()
                }
            }
        }
        receiver = r
        ContextCompat.registerReceiver(appContext, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (connected.get() || connecting.get()) return
        mgr.requestPeers(ch) { peers ->
            val peer = peers.deviceList.firstOrNull() ?: return@requestPeers
            if (!connecting.compareAndSet(false, true)) return@requestPeers
            _link.value = LinkState.Connecting
            val config = WifiP2pConfig().apply { deviceAddress = peer.deviceAddress }
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {}
                override fun onFailure(reason: Int) {
                    connecting.set(false)
                    _link.value = LinkState.Error("Connect failed (code $reason).")
                }
            })
        }
    }

    private fun requestConnectionInfo() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.requestConnectionInfo(ch) { info: WifiP2pInfo ->
            if (!info.groupFormed) return@requestConnectionInfo
            if (connected.get()) return@requestConnectionInfo
            if (info.isGroupOwner) {
                if (serverStarted.compareAndSet(false, true)) Thread({ runServer() }, "wifid-server").start()
            } else {
                val host = info.groupOwnerAddress?.hostAddress ?: return@requestConnectionInfo
                if (clientStarted.compareAndSet(false, true)) Thread({ runClient(host) }, "wifid-client").start()
            }
        }
    }

    private fun runServer() {
        try {
            // reuseAddress avoids "Address already in use" on a quick reconnect
            // (the previous PORT may still be in TIME_WAIT).
            val server = ServerSocket()
            server.reuseAddress = true
            server.bind(InetSocketAddress(PORT))
            serverSocket = server
            _diag.value = "Hosting on :$PORT — waiting for peer…"
            val socket = server.accept()
            manage(socket)
        } catch (t: Throwable) {
            Log.w(TAG, "server failed", t)
            _diag.value = "host error: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun runClient(host: String) {
        // The GO socket may not be ready instantly — retry briefly.
        repeat(15) {
            if (connected.get()) return
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(host, PORT), 3000)
                manage(socket)
                return
            } catch (t: Throwable) {
                _diag.value = "dialing $host… (${t.message ?: "retry"})"
                try { Thread.sleep(400) } catch (_: InterruptedException) { return }
            }
        }
        if (!connected.get()) _link.value = LinkState.Error("Couldn't reach the other phone.")
    }

    private fun manage(socket: Socket) {
        if (!connected.compareAndSet(false, true)) {
            runCatching { socket.close() }
            return
        }
        runCatching { socket.keepAlive = true; socket.tcpNoDelay = true }
        runCatching { serverSocket?.close() } // stop accepting; the live socket stays open
        val link = SocketLink(
            input = socket.getInputStream(),
            output = socket.getOutputStream(),
            onText = { addTheirs(it) },
            onClosed = { onLinkClosed() },
            onError = { _diag.value = it },
        )
        sockLink = link
        _diag.value = "Link established"
        _link.value = LinkState.Connected("Wi-Fi Direct")
        Thread({ link.readLoop() }, "wifid-read").start()
    }

    private fun onLinkClosed() {
        sockLink = null
        // Allow a fresh server/client to start if the group is still up.
        serverStarted.set(false); clientStarted.set(false)
        if (connected.compareAndSet(true, false)) {
            connecting.set(false)
            _link.value = LinkState.Searching
        }
    }

    override fun send(text: String) {
        val id = nextId()
        addMine(id, text, SonicStatus.SENDING)
        val link = sockLink
        if (link == null) { setStatus(id, SonicStatus.FAILED); return }
        // Socket I/O must not run on the caller's (UI) thread.
        scope.launch { setStatus(id, if (link.send(text)) SonicStatus.DELIVERED else SonicStatus.FAILED) }
    }

    @SuppressLint("MissingPermission")
    override fun stop() {
        connected.set(false); connecting.set(false)
        serverStarted.set(false); clientStarted.set(false)
        sockLink?.close(); sockLink = null
        runCatching { serverSocket?.close() }; serverSocket = null
        receiver?.let { runCatching { appContext.unregisterReceiver(it) } }
        receiver = null
        val mgr = manager; val ch = channel
        if (mgr != null && ch != null) runCatching { mgr.removeGroup(ch, null) }
        _link.value = LinkState.Off
    }
}
