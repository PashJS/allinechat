//
//  AppLock.swift
//  AllineChat
//
//  Two on-device security layers, both surfaced as overlays from RootView:
//
//  1. App Lock — Face ID / passcode gate on open and on returning to the
//     app after the chosen auto-lock delay (Privacy → App Lock / Auto-lock).
//  2. Remote screen block — another of the account's devices blocked THIS
//     device's screen (Active Sessions → Block screen). The server pushes
//     `device:blocked {until, byLabel}`; the overlay stays until the timer
//     runs out, `device:unblocked` arrives, or the user unblocks with the
//     account password.
//
//  Plus the app-switcher privacy shield (Privacy → Hide preview).
//

import SwiftUI
import LocalAuthentication

// MARK: - Cross-file notifications (posted by SocketClient)

extension Notification.Name {
    /// This session was revoked from another device → sign out immediately.
    static let allineSignedOut = Notification.Name("allineSignedOut")
    /// Remote screen block for this device: userInfo = {until: Double(ms), byLabel: String}.
    static let allineDeviceBlocked = Notification.Name("allineDeviceBlocked")
    static let allineDeviceUnblocked = Notification.Name("allineDeviceUnblocked")
    /// Secret-chat lifecycle. userInfo = ["peer": String] for all four; the
    /// request events additionally carry ["at": String] (ISO timestamp).
    static let allineSecretRequest = Notification.Name("allineSecretRequest")
    static let allineSecretRequestSent = Notification.Name("allineSecretRequestSent")
    static let allineSecretApproved = Notification.Name("allineSecretApproved")
    static let allineSecretDeclined = Notification.Name("allineSecretDeclined")
    static let allineSecretOff = Notification.Name("allineSecretOff")
    /// Per-chat disappearing timer changed by either side.
    /// userInfo = ["chatId": String, "ttlMs": Int].
    static let allineDisappearingChanged = Notification.Name("allineDisappearingChanged")
}

// MARK: - Privacy prefs (read by RootView / SocketClient)

enum PrivacyPrefs {
    private static func bool(_ key: String, _ def: Bool) -> Bool {
        UserDefaults.standard.object(forKey: key) as? Bool ?? def
    }
    /// Privacy → Hide preview in app switcher (default on).
    static var hidePreview: Bool { bool("privacy.hidePreview", true) }
    /// Privacy → Notify my devices when opened (default on).
    static var notifyDevicesOnOpen: Bool { bool("privacy.notifyDevicesOnOpen", true) }
}

// MARK: - App Lock state

@MainActor
@Observable
final class AppLockManager {
    static let shared = AppLockManager()

    var locked = false
    /// True while the system auth sheet is up (prevents double prompts).
    private var prompting = false
    private var backgroundedAt: Date?

    var enabled: Bool { UserDefaults.standard.object(forKey: "applock.enabled") as? Bool ?? false }
    var biometricEnabled: Bool { UserDefaults.standard.object(forKey: "applock.biometric") as? Bool ?? true }
    /// Minutes in background before re-locking. 0 = immediately.
    var autoLockMinutes: Int { UserDefaults.standard.object(forKey: "applock.autolockMinutes") as? Int ?? 1 }

    /// Cold start: begin locked when the feature is on.
    func lockOnLaunchIfNeeded() {
        if enabled { locked = true }
    }

    /// Track background → foreground transitions for the auto-lock delay.
    func scenePhaseChanged(_ phase: ScenePhase) {
        switch phase {
        case .background:
            backgroundedAt = Date()
        case .active:
            if enabled, !locked, let t = backgroundedAt,
               Date().timeIntervalSince(t) >= Double(autoLockMinutes) * 60 {
                locked = true
            }
            backgroundedAt = nil
        default:
            break
        }
    }

    /// Face ID → device passcode fallback. If the device has no passcode at
    /// all we fail open rather than locking the user out of their own chats.
    func unlock() {
        guard locked, !prompting else { return }
        let ctx = LAContext()
        var err: NSError?
        guard ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &err) else {
            locked = false
            return
        }
        if !biometricEnabled { ctx.localizedFallbackTitle = "Use Passcode" }
        prompting = true
        ctx.evaluatePolicy(.deviceOwnerAuthentication,
                           localizedReason: "Unlock Alline Chat") { ok, _ in
            Task { @MainActor in
                self.prompting = false
                if ok { self.locked = false }
            }
        }
    }
}

/// Full-screen gate shown while AppLockManager.locked.
struct AppLockGateView: View {
    let manager: AppLockManager

    var body: some View {
        ZStack {
            Rectangle().fill(.ultraThinMaterial).ignoresSafeArea()
            VStack(spacing: 18) {
                Image(systemName: "lock.fill")
                    .font(.system(size: 44, weight: .semibold))
                    .foregroundStyle(.secondary)
                Text("Alline Chat is locked")
                    .font(.system(.title3, design: .rounded, weight: .semibold))
                Button {
                    manager.unlock()
                } label: {
                    Label("Unlock", systemImage: "faceid")
                        .font(.system(size: 16, weight: .semibold))
                        .padding(.horizontal, 22)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
            }
        }
        .onAppear { manager.unlock() }
    }
}

/// App-switcher cover: hides chat content in the multitasking snapshot.
struct PrivacyShieldView: View {
    var body: some View {
        ZStack {
            Rectangle().fill(.regularMaterial).ignoresSafeArea()
            Image(systemName: "bubble.left.and.bubble.right.fill")
                .font(.system(size: 52, weight: .semibold))
                .foregroundStyle(.tint)
        }
    }
}

// MARK: - Remote screen block overlay

struct DeviceBlockInfo: Equatable {
    /// ms-epoch when the block lifts.
    let until: Double
    let byLabel: String
}

struct DeviceBlockedOverlay: View {
    let info: DeviceBlockInfo
    /// Called when the countdown reaches zero (RootView clears the state).
    let onExpired: () -> Void

    @State private var password = ""
    @State private var unblocking = false
    @State private var error: String?

    var body: some View {
        ZStack {
            Rectangle().fill(.thickMaterial).ignoresSafeArea()
            VStack(spacing: 16) {
                Image(systemName: "lock.shield.fill")
                    .font(.system(size: 44, weight: .semibold))
                    .foregroundStyle(.red)
                Text("Screen blocked")
                    .font(.system(.title2, design: .rounded, weight: .bold))

                TimelineView(.periodic(from: .now, by: 1)) { context in
                    let remaining = max(0, info.until / 1000 - context.date.timeIntervalSince1970)
                    Text(countdown(remaining))
                        .font(.system(size: 42, weight: .heavy, design: .rounded))
                        .monospacedDigit()
                        .onChange(of: remaining <= 0) { _, expired in
                            if expired { onExpired() }
                        }
                }

                Text("Blocked by \(info.byLabel)")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                VStack(spacing: 10) {
                    SecureField("Account password", text: $password)
                        .textFieldStyle(.roundedBorder)
                        .frame(maxWidth: 280)
                    if let error {
                        Text(error).font(.caption).foregroundStyle(.red)
                    }
                    Button {
                        submitUnblock()
                    } label: {
                        if unblocking {
                            ProgressView().frame(maxWidth: 120)
                        } else {
                            Text("Unblock")
                                .font(.system(size: 15, weight: .semibold))
                                .frame(maxWidth: 120)
                        }
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .disabled(password.isEmpty || unblocking)
                }
                .padding(.top, 8)
            }
            .padding(24)
        }
    }

    private func countdown(_ s: TimeInterval) -> String {
        let t = Int(s.rounded())
        if t >= 3600 { return String(format: "%d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60) }
        return String(format: "%02d:%02d", t / 60, t % 60)
    }

    private func submitUnblock() {
        guard !unblocking else { return }
        unblocking = true
        error = nil
        SocketClient.shared.unblockDevice(password: password) { ok, message in
            unblocking = false
            if !ok { error = message ?? "Wrong password" }
            // On success the server emits device:unblocked → RootView clears.
        }
    }
}
