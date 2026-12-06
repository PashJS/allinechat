package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Which received media the server classified 18+, and whether this account may
 * see it.
 *
 * The classification itself happens server-side on upload (transformers.js
 * nudity + violence models); this is only the client half. Two rules:
 *
 *  - **Your own uploads are never covered.** You already saw what you sent.
 *  - **A cover cannot be tapped through.** Unlike the "tap to load" placeholder,
 *    there is no per-image reveal — the only way past it is a verified adult
 *    account with Media Controlling → Show 18+ content on. A one-off reveal
 *    would make the whole gate decorative.
 *
 * Lookups are batched: bubbles scroll into view rapidly and one request per
 * image would hammer the endpoint, so unknown URLs are collected for a beat and
 * asked about together.
 */
object SensitiveMedia {
    // url → true (18+) / false (clean). Absent means "not asked yet".
    private val verdicts = mutableStateMapOf<String, Boolean>()

    private val pending = LinkedHashSet<String>()
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var flushing = false

    /** Batch window — long enough to coalesce a fling, short enough to feel instant. */
    private const val FLUSH_DELAY_MS = 120L
    private const val MAX_BATCH = 200

    /**
     * Whether this URL should be covered right now, queueing a lookup if we
     * haven't asked about it yet.
     *
     * Unknown URLs return `false` (uncovered) for the one frame before the
     * answer lands. That's deliberate: the alternative — covering everything
     * optimistically — flashes a censor bar across every ordinary holiday photo
     * on every scroll. The exposure is a fraction of a second on a thumbnail,
     * against a guaranteed ugly false positive on every image otherwise.
     */
    fun covered(url: String?, isFromMe: Boolean): Boolean {
        if (url.isNullOrBlank()) return false
        if (isFromMe) return false
        if (AgeVerification.canReveal) return false
        val known = verdicts[url]
        if (known == null) {
            queue(url)
            return false
        }
        return known
    }

    private fun queue(url: String) {
        scope.launch {
            lock.withLock {
                if (verdicts.containsKey(url) || url in pending) return@withLock
                pending.add(url)
                if (flushing) return@withLock
                flushing = true
            }
            if (!flushing) return@launch
            delay(FLUSH_DELAY_MS)
            flush()
        }
    }

    private suspend fun flush() {
        val batch: List<String>
        lock.withLock {
            batch = pending.take(MAX_BATCH)
            pending.removeAll(batch.toSet())
            flushing = false
        }
        if (batch.isEmpty()) return

        val result = NetworkModule.mediaFlags(batch)
        if (result == null) {
            // Fail open. A network blip must not censor the whole chat — the
            // server-side classifier is itself fail-open for the same reason.
            batch.forEach { verdicts[it] = false }
            return
        }
        val (sensitive, ageVerified) = result
        batch.forEach { verdicts[it] = it in sensitive }

        // The verdict rides along with the flags, so a client running on stale
        // local state gets corrected here rather than staying uncovered.
        if (ageVerified != AgeVerification.verified) {
            AgeVerification.apply(
                AgeStatus(
                    verified = ageVerified,
                    band = AgeVerification.band,
                    method = AgeVerification.method
                )
            )
        }

        // Anything queued while that request was in flight.
        val more: Boolean
        lock.withLock {
            more = pending.isNotEmpty()
            if (more) flushing = true
        }
        if (more) { delay(FLUSH_DELAY_MS); flush() }
    }

    // No invalidation hook is needed when the age verdict changes: the cache
    // stores which URLs are 18+, which never changes, and `covered` consults
    // AgeVerification live on every call. Verifying uncovers instantly.
}

/**
 * The cover drawn over 18+ media. Fills whatever slot the image would have
 * taken, so the bubble keeps its size and the layout doesn't jump when the
 * verdict arrives.
 */
@Composable
fun SensitiveMediaCover(modifier: Modifier = Modifier, compact: Boolean = false) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF1C1C1E)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 14.dp)
        ) {
            Icon(
                AppIcons.VisibilityOff,
                contentDescription = null,
                tint = Color.White.copy(0.75f),
                modifier = Modifier.size(if (compact) 22.dp else 30.dp)
            )
            Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
            Text(
                "18+",
                color = Color.White,
                fontSize = if (compact) 13.sp else 15.sp,
                fontWeight = FontWeight.Bold
            )
            if (!compact) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Verify your age in Settings to view",
                    color = Color.White.copy(0.6f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
