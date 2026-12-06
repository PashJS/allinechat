//
//  AllineChatApp.swift
//  AllineChat
//
//  iOS 26+ native port of the Android Alline Chat app. Entry point.
//

import SwiftUI

@main
struct AllineChatApp: App {
    // AppState restores any saved session in its own initializer, so a
    // returning user lands on Home without a login flash.
    @State private var appState = AppState()
    // Hooks UIKit's app lifecycle for Firebase / APNs push registration.
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    // Functional Personalization: appearance + accent persist in UserDefaults
    // and re-render the whole app the instant the Settings picker writes them.
    @AppStorage(AppearanceMode.storageKey) private var appearance: AppearanceMode = .system
    @AppStorage(AccentColor.storageKey) private var accent: AccentColor = .blue

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(appState)
                .tint(accent.color)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

/// Top-level router. Picks the right screen for the current auth state
/// and animates between them with a SwiftUI transition (no custom view
/// controllers — the rendering pipeline does the work). Also hosts the
/// security overlays: App Lock, the app-switcher privacy shield, and the
/// remote screen-block from another of the account's devices.
struct RootView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.scenePhase) private var scenePhase
    @State private var banInfo: BanInfo?
    @State private var appLock = AppLockManager.shared
    @State private var deviceBlock: DeviceBlockInfo?

    var body: some View {
        ZStack {
            switch appState.session {
            case .signedOut:
                LoginView()
                    .transition(.opacity.combined(with: .scale(scale: 1.02)))
            case .signedIn:
                HomeView()
                    .transition(.opacity.combined(with: .scale(scale: 0.98)))
            }

            // App Lock (Privacy → App Lock): Face ID / passcode gate.
            if appState.currentUser != nil, appLock.locked {
                AppLockGateView(manager: appLock).zIndex(2)
            }
            // Hide chat content in the app-switcher snapshot.
            if appState.currentUser != nil, scenePhase != .active, PrivacyPrefs.hidePreview {
                PrivacyShieldView().zIndex(3)
            }
            // Remote screen block wins over everything.
            if let block = deviceBlock {
                DeviceBlockedOverlay(info: block) { deviceBlock = nil }
                    .zIndex(4)
            }
        }
        // Personalization → text size / bold text / reduce motion. Applied
        // at the root so every screen inherits them; they were previously
        // written to UserDefaults and never read by anything.
        .personalized()
        .animation(.smooth(duration: 0.45), value: appState.session)
        .onAppear { appLock.lockOnLaunchIfNeeded() }
        .onChange(of: scenePhase) { _, phase in
            appLock.scenePhaseChanged(phase)
            // Drives the Displaying / Background status in Active Sessions.
            SocketClient.shared.setForeground(phase == .active)
        }
        // Admin ban → full-screen banned block.
        .onReceive(NotificationCenter.default.publisher(for: .allineBanned)) { note in
            let u = note.userInfo ?? [:]
            let until = (u["until"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            banInfo = BanInfo(
                type: u["type"] as? String ?? "ban",
                reason: u["reason"] as? String ?? "",
                until: until,
                appealable: u["appealable"] as? Bool ?? true
            )
        }
        // This session was revoked from another device → sign out instantly.
        .onReceive(NotificationCenter.default.publisher(for: .allineSignedOut)) { _ in
            guard appState.currentUser != nil else { return }
            PushManager.shared.onSignOut()
            SocketClient.shared.disconnect()
            appState.signOut()
        }
        // Remote screen block on/off (Active Sessions → Block screen elsewhere).
        .onReceive(NotificationCenter.default.publisher(for: .allineDeviceBlocked)) { note in
            let u = note.userInfo ?? [:]
            let until = (u["until"] as? Double) ?? 0
            guard until > Date().timeIntervalSince1970 * 1000 else { return }
            deviceBlock = DeviceBlockInfo(until: until,
                                          byLabel: u["byLabel"] as? String ?? "another device")
        }
        .onReceive(NotificationCenter.default.publisher(for: .allineDeviceUnblocked)) { _ in
            deviceBlock = nil
        }
        .fullScreenCover(item: $banInfo) { ban in
            BannedView(ban: ban) {
                appState.signOut()
                banInfo = nil
            }
        }
    }
}
