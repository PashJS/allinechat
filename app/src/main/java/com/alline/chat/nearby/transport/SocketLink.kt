package com.alline.chat.nearby.transport

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Length-prefixed text framing over a raw byte stream (Bluetooth RFCOMM or a
 * Wi-Fi Direct TCP socket). Each message = 4-byte big-endian length + UTF-8
 * bytes, so messages never run together or split across reads.
 */
class SocketLink(
    input: InputStream,
    output: OutputStream,
    private val onText: (String) -> Unit,
    private val onClosed: () -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private val din = DataInputStream(input)
    private val dout = DataOutputStream(output)
    @Volatile private var running = true

    /** Blocking read loop — run on its own thread. Exits on close/EOF/error. */
    fun readLoop() {
        try {
            while (running) {
                val len = din.readInt()
                if (len <= 0 || len > 40 shl 20) break // sane bound (40 MiB: an offline photo or file, sealed)
                val buf = ByteArray(len)
                din.readFully(buf)
                onText(String(buf, Charsets.UTF_8))
            }
        } catch (t: Throwable) {
            if (running) onError("recv: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            close()
            onClosed()
        }
    }

    /** Send one framed message. Returns false if the link is broken. */
    @Synchronized
    fun send(text: String): Boolean = try {
        val b = text.toByteArray(Charsets.UTF_8)
        dout.writeInt(b.size)
        dout.write(b)
        dout.flush()
        true
    } catch (t: Throwable) {
        onError("send: ${t.message ?: t.javaClass.simpleName}")
        false
    }

    fun close() {
        running = false
        runCatching { din.close() }
        runCatching { dout.close() }
    }
}
