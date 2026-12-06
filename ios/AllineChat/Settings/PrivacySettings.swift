//
//  PrivacySettings.swift
//  AllineChat
//
//  Port of Android's PrivacySettings.kt. Split the same way, for the same
//  reason: server-side prefs are audience rules the SERVER must enforce (a
//  client that merely hides a peer's last-seen has still been told it), while
//  the rest are properties of this phone and belong in local storage.
//

import SwiftUI
import Observation

@MainActor
@Observable
final class PrivacySettings {
    static let shared = PrivacySettings()

    // MARK: Device-local
    //
    // App Lock, its auto-lock delay, and "hide preview in app switcher" are
    // NOT duplicated here — they already have a real, working home
    // (AppLockManager and the `PrivacyPrefs` enum in AppLock.swift, wired into
    // RootView's scene-phase handling). A second store for the same facts
    // would just be a second place for them to disagree.
    private(set) var incognitoKeyboard = false
    private(set) var relayCalls = false
    private(set) var keyChangeAlerts = true

    /// iOS has no FLAG_SECURE equivalent — no public API can prevent a
    /// screenshot or screen recording the way Android's flag does. This is
    /// therefore an AFTER-THE-FACT detector (UIApplication's screenshot
    /// notification), not a blocker: it's the honest ceiling of what's
    /// possible here, not full parity with Android's toggle.
    private(set) var blockScreenshots = false

    // MARK: Server-side
    private(set) var prefs = PrivacyAudiencePrefs()
    var saveFailed = false

    private let defaults = UserDefaults.standard
    private static let kBlockSS = "privacy.block_screenshots"
    private static let kIncognitoKB = "privacy.incognito_kb"
    private static let kRelayCalls = "privacy.relay_calls"
    private static let kKeyAlerts = "privacy.key_change_alerts"

    static let audiences = ["Everyone", "Contacts", "Nobody"]

    private init() {
        blockScreenshots = defaults.bool(forKey: Self.kBlockSS)
        incognitoKeyboard = defaults.bool(forKey: Self.kIncognitoKB)
        relayCalls = defaults.bool(forKey: Self.kRelayCalls)
        keyChangeAlerts = defaults.object(forKey: Self.kKeyAlerts) as? Bool ?? true
    }

    // MARK: local toggles

    func setBlockScreenshots(_ value: Bool) {
        blockScreenshots = value
        defaults.set(value, forKey: Self.kBlockSS)
    }
    func setIncognitoKeyboard(_ value: Bool) {
        incognitoKeyboard = value
        defaults.set(value, forKey: Self.kIncognitoKB)
    }
    func setRelayCalls(_ value: Bool) {
        relayCalls = value
        defaults.set(value, forKey: Self.kRelayCalls)
    }
    func setKeyChangeAlerts(_ value: Bool) {
        keyChangeAlerts = value
        defaults.set(value, forKey: Self.kKeyAlerts)
    }

    // MARK: server sync

    func refresh(appState: AppState) async {
        guard let token = appState.authToken else { return }
        if let fetched = await NetworkAPI.shared.getPrivacyPrefs(token: token) {
            prefs = fetched
        }
    }

    /// Optimistic write, reverted on failure — the one place a silent failure
    /// would be genuinely dangerous: the UI must never claim a privacy setting
    /// is in force when the server didn't accept it.
    func chooseAudience(_ field: AudienceField, value: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let previous = prefs
        switch field {
        case .lastSeen: prefs.lastSeen = value
        case .profilePhoto: prefs.profilePhoto = value
        case .about: prefs.about = value
        case .readReceipts: prefs.readReceipts = value
        }
        guard let saved = await NetworkAPI.shared.setPrivacyPrefs(prefs, token: token) else {
            prefs = previous
            return false
        }
        prefs = saved
        return true
    }

    func setSilenceUnknown(_ value: Bool, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let previous = prefs
        prefs.silenceUnknown = value
        guard let saved = await NetworkAPI.shared.setPrivacyPrefs(prefs, token: token) else {
            prefs = previous
            return false
        }
        prefs = saved
        return true
    }

    func clear() { prefs = PrivacyAudiencePrefs() }

    enum AudienceField: String, CaseIterable {
        case lastSeen = "Last Seen & Online"
        case profilePhoto = "Profile Photo"
        case about = "About"
        case readReceipts = "Read Receipts"
    }

    func audience(for field: AudienceField) -> String {
        switch field {
        case .lastSeen: return prefs.lastSeen
        case .profilePhoto: return prefs.profilePhoto
        case .about: return prefs.about
        case .readReceipts: return prefs.readReceipts
        }
    }
}

// MARK: - Security

/// Port of Android's SecuritySettings.kt.
@MainActor
@Observable
final class SecuritySettings {
    static let shared = SecuritySettings()

    /// Server-authoritative — seeded from /me on login, mirrored not decided.
    private(set) var maxEncryption = false
    private(set) var requireKeyVerification = false
    private(set) var autoWipeOnFailedUnlock = false

    private let defaults = UserDefaults.standard
    private static let kMaxEnc = "security.max_encryption"
    private static let kRequireVerify = "security.require_key_verification"
    private static let kAutoWipe = "security.auto_wipe"

    private init() {
        maxEncryption = defaults.bool(forKey: Self.kMaxEnc)
        requireKeyVerification = defaults.bool(forKey: Self.kRequireVerify)
        autoWipeOnFailedUnlock = defaults.bool(forKey: Self.kAutoWipe)
    }

    func applyMaxEncryption(_ value: Bool) {
        maxEncryption = value
        defaults.set(value, forKey: Self.kMaxEnc)
    }

    func setRequireKeyVerification(_ value: Bool) {
        requireKeyVerification = value
        defaults.set(value, forKey: Self.kRequireVerify)
    }

    func setAutoWipe(_ value: Bool) {
        autoWipeOnFailedUnlock = value
        defaults.set(value, forKey: Self.kAutoWipe)
    }

    /// Ask the server to flip the account-wide setting, then mirror its
    /// verdict — never decide this locally. The server requires the account
    /// password on every call, not just when turning this on: it's the
    /// proof of ownership that lets it revoke every other device (and, on
    /// enable, promote the calling one to trusted) atomically.
    func requestMaxEncryption(_ value: Bool, password: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        guard await NetworkAPI.shared.setMaxEncryption(value, password: password, token: token) else { return false }
        applyMaxEncryption(value)
        return true
    }

    func clear() { maxEncryption = false }

    /// iOS has had CryptoKit's full algorithm set since iOS 13 — there is no
    /// "too old to build the cascade" tier the way there is on Android below 9.
    var maxEncryptionAvailable: Bool { true }
}
