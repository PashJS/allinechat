package com.alline.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Captures payloads shared TO Alline Chat from other apps via the manifest's
 * ACTION_SEND intent-filters (text/plain, image and video types).
 *
 * MainActivity inspects every incoming Intent and calls consumeIntent();
 * HomeScreen observes the held state and pops a forward picker so the user
 * can pick a chat to send the shared content to.
 *
 * The bus is a singleton because the share intent can land before the
 * Compose tree has rendered, and we'd lose the payload waiting for state
 * to wire up.
 */
object ShareIntentBus {
    /** Shared payload. One of `Text` or `Media` depending on what we got. */
    sealed class Payload {
        data class Text(val text: String) : Payload()
        data class Media(val uri: Uri, val mimeType: String) : Payload()
    }

    var pending: Payload? by mutableStateOf<Payload?>(null)
        private set

    /** Convenience accessor that the old text-only callers still use. */
    val pendingSharedText: String?
        get() = (pending as? Payload.Text)?.text

    /** Pull a SEND payload off the intent. Returns true if anything was captured. */
    fun consumeIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.action != Intent.ACTION_SEND) return false
        val type = intent.type.orEmpty()

        // Image / Video share — payload is a content:// Uri on EXTRA_STREAM.
        if (type.startsWith("image/") || type.startsWith("video/")) {
            val uri: Uri? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                pending = Payload.Media(uri, type)
                return true
            }
        }

        // Text / URL share.
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        if (text != null) {
            pending = Payload.Text(text)
            return true
        }
        return false
    }

    fun clear() {
        pending = null
    }
}
