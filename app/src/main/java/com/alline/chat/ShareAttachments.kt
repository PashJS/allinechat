package com.alline.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Location and contact sharing — the two entries in the attachment menu that
 * used to be toasts.
 *
 * Both ride the existing tagged-text contract (`[IMAGE]`, `[FILE]`, `[VOICE]`…)
 * rather than inventing a message type, so they are end-to-end encrypted, sync
 * across devices, forward, reply, delete and preview exactly like everything
 * else — with no server change at all.
 *
 *   [LOCATION]<lat>|<lon>|<label>
 *   [CONTACT]<name>|<phone>|<username>
 *
 * Fields are pipe-separated and the label/name is last-but-one on purpose:
 * a name containing a pipe would otherwise shift the numbers.
 */
object LocationShare {

    const val TAG = "[LOCATION]"

    data class Info(val lat: Double, val lon: Double, val label: String)

    fun encode(lat: Double, lon: Double, label: String = ""): String =
        "$TAG${"%.6f".format(java.util.Locale.US, lat)}|" +
        "${"%.6f".format(java.util.Locale.US, lon)}|${label.replace('|', ' ').trim()}"

    fun parse(text: String): Info? {
        if (!text.startsWith(TAG)) return null
        val parts = text.removePrefix(TAG).split('|', limit = 3)
        // Parsed with Locale.US: a device in a comma-decimal locale would
        // otherwise read "48,85" as a failure and drop the pin.
        val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull() ?: return null
        val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Info(lat, lon, parts.getOrNull(2)?.trim().orEmpty())
    }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * A single fix, best-effort.
     *
     * Uses the platform LocationManager rather than Play Services so the app
     * keeps working on devices without Google services — the same reason the
     * rest of the app avoids hard Play dependencies. Takes the freshest cached
     * fix when there is a recent one, and only then asks for a live update, so
     * the common case returns instantly instead of spinning up GPS.
     */
    @Suppress("MissingPermission")
    suspend fun current(context: Context, maxAgeMs: Long = 2 * 60_000L): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        if (providers.isEmpty()) return null

        val now = System.currentTimeMillis()
        val cached = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (cached != null && now - cached.time <= maxAgeMs) return cached

        val provider = when {
            providers.contains(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            providers.contains(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> providers.first()
        }

        return kotlinx.coroutines.withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : android.location.LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(location)
                    }
                    // Required on API < 30 or the listener is never registered
                    // on some OEM builds.
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(null)
                    }
                    @Deprecated("Required by the pre-30 interface")
                    override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                }
                runCatching {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, android.os.Looper.getMainLooper())
                }.onFailure { if (cont.isActive) cont.resume(null) }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
            }
        } ?: cached   // timed out — a stale fix beats no pin at all
    }

    /** A universal geo: link, with a web fallback every platform can open. */
    fun mapsUrl(info: Info): String =
        "https://www.google.com/maps/search/?api=1&query=${info.lat},${info.lon}"
}

object ContactShare {

    const val TAG = "[CONTACT]"

    data class Info(val name: String, val phone: String, val username: String)

    fun encode(name: String, phone: String, username: String = ""): String =
        "$TAG${name.replace('|', ' ').trim()}|${phone.replace('|', ' ').trim()}|${username.replace('|', ' ').trim()}"

    fun parse(text: String): Info? {
        if (!text.startsWith(TAG)) return null
        val parts = text.removePrefix(TAG).split('|', limit = 3)
        val name = parts.getOrNull(0)?.trim().orEmpty()
        val phone = parts.getOrNull(1)?.trim().orEmpty()
        val username = parts.getOrNull(2)?.trim().orEmpty()
        // A card with neither a name nor a number is not a contact.
        if (name.isEmpty() && phone.isEmpty()) return null
        return Info(name, phone, username)
    }

    /**
     * Read the name and first phone number for a contact URI returned by the
     * system picker. Only these two fields are read — the picker grants access
     * to one contact, and taking more of it than the user is sharing would be
     * a quiet overreach.
     */
    fun read(context: Context, uri: android.net.Uri): Info? {
        val resolver = context.contentResolver
        var name = ""
        var phone = ""
        runCatching {
            resolver.query(uri, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use
                val nameIdx = c.getColumnIndex(android.provider.ContactsContract.Contacts.DISPLAY_NAME)
                if (nameIdx >= 0) name = c.getString(nameIdx).orEmpty()
                // CommonDataKinds.Phone.CONTENT_URI is only needed when the
                // picker returns a Contacts row; a Phone row already has it.
                val numIdx = c.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (numIdx >= 0) phone = c.getString(numIdx).orEmpty()
                if (phone.isEmpty()) {
                    val idIdx = c.getColumnIndex(android.provider.ContactsContract.Contacts._ID)
                    val hasIdx = c.getColumnIndex(android.provider.ContactsContract.Contacts.HAS_PHONE_NUMBER)
                    val id = if (idIdx >= 0) c.getString(idIdx) else null
                    val has = hasIdx >= 0 && c.getInt(hasIdx) > 0
                    if (id != null && has) {
                        resolver.query(
                            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                            "${android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                            arrayOf(id), null
                        )?.use { p -> if (p.moveToFirst()) phone = p.getString(0).orEmpty() }
                    }
                }
            }
        }.onFailure { DebugState.log("Share", "contact read failed: ${it.message}") }
        if (name.isBlank() && phone.isBlank()) return null
        return Info(name.trim(), phone.trim(), "")
    }
}
