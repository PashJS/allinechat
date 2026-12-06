package com.alline.chat.nearby.transport

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

/** One line in the chat transcript (shared by every transport). */
data class SonicMessage(
    val id: Int,
    val text: String,
    val mine: Boolean,
    val status: SonicStatus,
)

enum class SonicStatus { SENDING, DELIVERED, SENT, RECEIVED, FAILED }

/** The available offline transports the user can pick between. */
enum class TransportKind(val label: String, val blurb: String) {
    BLUETOOTH("Bluetooth", "~8–10 m · through a wall"),
    WIFI_DIRECT("Wi-Fi Direct", "~30–60 m · high bandwidth"),
    NEARBY("Nearby", "Auto BT+Wi-Fi · ~30–100 m"),
}

/** Link status surfaced to the UI's header + animations. */
sealed interface LinkState {
    object Off : LinkState
    object Searching : LinkState           // advertising / discovering / listening
    object Connecting : LinkState
    data class Connected(val peer: String) : LinkState
    data class Busy(val info: String) : LinkState        // e.g. ultrasonic "Sending 2/4"
    data class Unsupported(val reason: String) : LinkState
    data class Error(val message: String) : LinkState
}

/**
 * Common contract for every offline messaging transport (ultrasonic, Bluetooth,
 * Wi-Fi Direct, Nearby Connections). The UI binds to whichever one is selected;
 * each owns its own transcript + link state so switching transports is clean.
 */
interface OfflineTransport {
    val kind: TransportKind
    val messages: StateFlow<List<SonicMessage>>
    val link: StateFlow<LinkState>
    /** Last human-readable diagnostic (errors / connection events) for the UI. */
    val diag: StateFlow<String?>

    /** Runtime (dangerous) permissions this transport needs granted first. */
    fun requiredPermissions(): List<String>

    fun start()
    fun stop()
    fun dispose()
    fun send(text: String)
}

/**
 * Shared plumbing: transcript list, id sequencing, link-state flow, and a
 * coroutine scope. Concrete transports implement only their connectivity.
 */
abstract class BaseTransport : OfflineTransport {

    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    protected val _messages = MutableStateFlow<List<SonicMessage>>(emptyList())
    override val messages: StateFlow<List<SonicMessage>> = _messages.asStateFlow()

    protected val _link = MutableStateFlow<LinkState>(LinkState.Off)
    override val link: StateFlow<LinkState> = _link.asStateFlow()

    protected val _diag = MutableStateFlow<String?>(null)
    override val diag: StateFlow<String?> = _diag.asStateFlow()
    protected fun diag(msg: String?) { _diag.value = msg }

    private val seq = AtomicInteger(1)
    protected fun nextId(): Int = seq.getAndIncrement()

    protected fun addMine(id: Int, text: String, status: SonicStatus = SonicStatus.SENDING) {
        _messages.update { it + SonicMessage(id, text, mine = true, status) }
    }

    protected fun addTheirs(text: String) {
        if (text.isEmpty()) return
        _messages.update { it + SonicMessage(nextId(), text, mine = false, SonicStatus.RECEIVED) }
    }

    protected fun setStatus(id: Int, status: SonicStatus) {
        _messages.update { list -> list.map { if (it.id == id && it.mine) it.copy(status = status) else it } }
    }

    override fun dispose() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }
}
