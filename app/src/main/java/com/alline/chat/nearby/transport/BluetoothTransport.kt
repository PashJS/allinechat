package com.alline.chat.nearby.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth Classic (RFCOMM) transport. Good for ~8–10 m, through a wall or two.
 *
 * To keep connection setup robust (full BT discovery + matching is notoriously
 * flaky), this uses **already-paired** phones: pair the two devices once in
 * Android's Bluetooth settings, then this links them automatically.
 *
 * Both sides open an RFCOMM server socket AND, for paired peers, attempt to
 * connect — but only the device whose Bluetooth name sorts lower initiates, so
 * we don't form two crossed connections. The first established socket wins.
 */
class BluetoothTransport(
    private val appContext: Context,
    /** RFCOMM service id. Offline chats pass one derived from the pair, so only the other half listens on it. */
    private val serviceUuid: UUID
) : BaseTransport() {

    private companion object {
        const val TAG = "BluetoothTransport"
        const val SERVICE_NAME = "AllineNearby"
    }

    override val kind = TransportKind.BLUETOOTH

    override fun requiredPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private val adapter: BluetoothAdapter? by lazy {
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    private val connected = AtomicBoolean(false)
    @Volatile private var serverSocket: BluetoothServerSocket? = null
    @Volatile private var sockLink: SocketLink? = null
    @Volatile private var acceptThread: Thread? = null

    @SuppressLint("MissingPermission")
    override fun start() {
        val a = adapter
        if (a == null || !a.isEnabled) {
            _link.value = LinkState.Unsupported("Turn on Bluetooth to use this transport.")
            return
        }
        connected.set(false)
        _link.value = LinkState.Searching

        // Server side — accept an inbound RFCOMM connection.
        acceptThread = Thread({ acceptLoop(a) }, "bt-accept").apply { start() }

        // Client side — connect to paired peers we should initiate to.
        val bonded = runCatching { a.bondedDevices }.getOrNull().orEmpty()
        if (bonded.isEmpty()) {
            _link.value = LinkState.Error("Pair the two phones in Bluetooth settings first.")
        }
        val myName = runCatching { a.name }.getOrNull() ?: ""
        for (device in bonded) {
            val remoteName = runCatching { device.name }.getOrNull() ?: device.address
            // Single-initiator tie-break so we don't form two crossed sockets.
            if (myName <= remoteName) {
                Thread({ connectTo(device) }, "bt-connect").start()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun acceptLoop(a: BluetoothAdapter) {
        try {
            val server = a.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, serviceUuid)
            serverSocket = server
            while (!connected.get()) {
                val socket = server.accept() ?: break
                manage(socket)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "accept loop ended", t)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectTo(device: android.bluetooth.BluetoothDevice) {
        if (connected.get()) return
        try {
            adapter?.cancelDiscovery()
            val socket = device.createInsecureRfcommSocketToServiceRecord(serviceUuid)
            _link.value = LinkState.Connecting
            socket.connect() // blocking
            manage(socket)
        } catch (t: Throwable) {
            Log.w(TAG, "connect failed to ${device.address}", t)
        }
    }

    @SuppressLint("MissingPermission")
    private fun manage(socket: BluetoothSocket) {
        // First link wins; close any extra.
        if (!connected.compareAndSet(false, true)) {
            runCatching { socket.close() }
            return
        }
        runCatching { serverSocket?.close() }
        val peer = runCatching { socket.remoteDevice?.name }.getOrNull() ?: "device"
        val link = SocketLink(
            input = socket.inputStream,
            output = socket.outputStream,
            onText = { addTheirs(it) },
            onClosed = { onLinkClosed() },
            onError = { diag(it) },
        )
        sockLink = link
        _link.value = LinkState.Connected(peer)
        Thread({ link.readLoop() }, "bt-read").start()
    }

    private fun onLinkClosed() {
        sockLink = null
        if (connected.compareAndSet(true, false)) {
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

    override fun stop() {
        connected.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        sockLink?.close(); sockLink = null
        _link.value = LinkState.Off
    }
}
