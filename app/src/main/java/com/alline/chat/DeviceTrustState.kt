package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Snapshot of a "another device wants to join your account" notification
 * pushed from the server via `device:pending`. Populated by MainActivity's
 * socket listener, consumed by a global approval dialog in the UI.
 */
data class PendingDeviceRequest(
    val deviceId: String,
    val label: String,
    val fingerprint: String
)

/**
 * Top-level Compose-observable singleton tracking this device's trust
 * status with the server. Set by MainActivity after [NetworkModule.registerDevice]
 * resolves, flipped by socket listeners on `device:approved` / `device:revoked`.
 *
 * UI uses this for two decisions:
 *  - If [status] == "pending", route to NewDeviceOnboardingScreen instead of
 *    the inbox, and block all send/receive flows that depend on having
 *    a real chat key set.
 *  - If [status] == "revoked", show a hard "kicked" screen — the device has
 *    been explicitly removed from the account by a trusted device.
 *
 * `null` means we don't know yet (pre-register, or app just launched on a
 * logged-out screen).
 */
object DeviceTrustState {
    /** "trusted" | "pending" | "revoked" | null (unknown / not registered yet). */
    var status by mutableStateOf<String?>(null)

    /** 6-digit SAS shown to the user on this device's onboarding screen. */
    var fingerprint by mutableStateOf<String?>(null)

    /** Metadata about the revoke event — label of the device that did
     *  it, timestamp, approximate location. Populated when status flips
     *  to "revoked" (live via socket, or on cold start via registerDevice
     *  response). Rendered on the DeviceRevokedScreen as a calm metadata
     *  card so the user can spot an unexpected revoker. */
    var revokedBy by mutableStateOf<String?>(null)
    var revokedAt by mutableStateOf<Long?>(null)
    var revokedLocation by mutableStateOf<String?>(null)

    /** Set by the device:pending socket listener; cleared on dialog dismiss /
     *  device:approved / device:revoked for the same deviceId. */
    var pendingDeviceRequest by mutableStateOf<PendingDeviceRequest?>(null)

    /** Bumped by every device:list-updated event so observers (e.g. the
     *  Devices screen) can refetch /devices/me without polling. */
    var devicesListVersion by mutableIntStateOf(0)

    /** True once the socket completed a device key-proof (server emitted
     *  `device_proof_ok`). Sending is only truly authorised on the wire when
     *  this is true AND the device is trusted. */
    var socketProven by mutableStateOf(false)

    /** Reset on logout. */
    fun clear() {
        status = null
        fingerprint = null
        pendingDeviceRequest = null
        devicesListVersion = 0
        revokedBy = null
        revokedAt = null
        revokedLocation = null
        socketProven = false
    }

    val isPending: Boolean get() = status == "pending"
    val isRevoked: Boolean get() = status == "revoked"
    val isTrusted: Boolean get() = status == "trusted"
    /**
     * Whether this device may SEND. Only when explicitly trusted — the previous
     * `|| status == null` (unknown treated as allowed) was a hole: a failed/
     * pending registration left status null and silently allowed sends. Now a
     * device must be trusted to send; unknown/pending/revoked cannot.
     */
    val canChat: Boolean get() = status == "trusted"
}
