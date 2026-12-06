//
//  SettingsScreens.swift
//  AllineChat
//
//  iOS Settings, ported to match Android (SettingsScreens.kt): a data-driven
//  model (Toggle / Nav / Slider / Info / Paragraph → Sections → routed pages),
//  a main screen with the Account card + category groups, and a detail renderer
//  using native SwiftUI Form. Toggles/sliders persist in UserDefaults; the two
//  functional ones (Read receipts, Typing indicators) reuse the existing keys.
//

import SwiftUI
import UIKit
import UserNotifications

// MARK: - Model

enum SettingRow: Identifiable {
    case toggle(title: String, subtitle: String? = nil, def: Bool = false, warning: Bool = false)
    case nav(title: String, subtitle: String? = nil, value: String? = nil)
    case slider(title: String, def: Double, range: ClosedRange<Double>, suffix: String = "")
    case info(title: String, value: String)
    case paragraph(title: String, body: String)

    var id: String {
        switch self {
        case .toggle(let t, _, _, _): return "t_" + t
        case .nav(let t, _, _): return "n_" + t
        case .slider(let t, _, _, _): return "s_" + t
        case .info(let t, _): return "i_" + t
        case .paragraph(let t, _): return "p_" + t
        }
    }
}

struct SettingsSectionData: Identifiable {
    let id = UUID()
    let header: String?
    let rows: [SettingRow]
    init(_ header: String?, _ rows: [SettingRow]) { self.header = header; self.rows = rows }
}

/// Live accessors for the *functional* Chat Settings — read from the same
/// UserDefaults keys the Settings UI writes, so toggling them takes effect
/// app-wide. (Read receipts / Typing reuse the legacy keys.)
enum ChatPrefs {
    private static func bool(_ key: String, _ def: Bool) -> Bool { UserDefaults.standard.object(forKey: key) as? Bool ?? def }
    static var readReceipts: Bool { bool("send_read_receipts", true) }
    static var typingIndicators: Bool { bool("typing_indicators", true) }
    static var linkPreviews: Bool { bool("set.chat.Link previews", true) }
    static var enterIsSend: Bool { bool("set.chat.Enter is send", false) }
    static var hdPhotoUpload: Bool { bool("set.chat.HD photo upload", false) }
    static var saveToGallery: Bool { bool("set.chat.Save to gallery", false) }
    static let autoDownloadKey = "set.chat.Auto-download media"
    static let archiveReadChatsKey = "set.chat.Archive read chats"
    static let messageTextSizeKey = "set.chat.slider.Message text size"
    static var messageTextSize: Double { UserDefaults.standard.object(forKey: messageTextSizeKey) as? Double ?? 16 }
}

/// Live accessors for the *functional* Notification settings. Background pushes
/// are displayed by iOS straight from the server's payload (our code never runs
/// for them), so the only client-side levers are: the master switch — which
/// controls whether this device has a push token registered server-side at all
/// — and the *foreground* presentation options chosen in `willPresent`.
enum NotificationPrefs {
    static let allowKey = "set.notifications.Allow Notifications"

    private static func bool(_ key: String, _ def: Bool) -> Bool { UserDefaults.standard.object(forKey: key) as? Bool ?? def }
    private static func int(_ key: String, _ def: Int) -> Int { UserDefaults.standard.object(forKey: key) as? Int ?? def }

    static var allowNotifications: Bool { bool(allowKey, true) }
    static var messageNotifications: Bool { bool("set.notifications.Message notifications", true) }
    static var callNotifications: Bool { bool("set.notifications.Call notifications", true) }
    static var playSound: Bool { bool("set.notifications.Play sound", true) }
    static var appIconBadge: Bool { bool("set.notifications.App icon badge", true) }

    /// Quiet hours window, stored as start/end hour-of-day (defaults 10 PM → 7 AM).
    static var quietHoursActive: Bool {
        guard bool("set.notifications.Quiet hours", false) else { return false }
        let h = Calendar.current.component(.hour, from: Date())
        let start = int("set.notifications.quietStart", 22)
        let end = int("set.notifications.quietEnd", 7)
        if start == end { return false }
        return start < end ? (h >= start && h < end) : (h >= start || h < end)
    }

    /// Presentation options for a foreground push of the given server `type`
    /// (`message` / `incoming_call` / `event`). Returns `[]` to show nothing.
    /// Safe to call from any thread — only reads UserDefaults.
    static func presentationOptions(forType type: String) -> UNNotificationPresentationOptions {
        guard allowNotifications, !quietHoursActive else { return [] }
        switch type {
        case "incoming_call": if !callNotifications { return [] }
        case "event": break
        default: if !messageNotifications { return [] }
        }
        var opts: UNNotificationPresentationOptions = [.banner, .list]
        if playSound { opts.insert(.sound) }
        if appIconBadge { opts.insert(.badge) }
        return opts
    }

    /// Side-effect hook fired when a settings toggle flips. Only the master
    /// switch needs to act immediately (register / unregister the push token).
    static func didChange(key: String, value: Bool) {
        guard key == allowKey else { return }
        Task { @MainActor in PushManager.shared.setPushEnabled(value) }
    }
}

// MARK: - Theme (functional Personalization)

/// App-wide appearance, applied at the root via `.preferredColorScheme`.
/// Persisted under the same route-namespaced key the Personalization picker
/// writes, so flipping it re-renders the whole app instantly via @AppStorage.
enum AppearanceMode: String, CaseIterable, Identifiable {
    case system = "System", light = "Light", dark = "Dark"
    var id: String { rawValue }
    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
    static let storageKey = "set.personalization.Appearance"
}

/// App-wide accent / tint, applied at the root via `.tint`.
enum AccentColor: String, CaseIterable, Identifiable {
    case blue = "Blue", indigo = "Indigo", purple = "Purple", pink = "Pink"
    case red = "Red", orange = "Orange", green = "Green", teal = "Teal"
    var id: String { rawValue }
    var color: Color {
        switch self {
        case .blue: return .blue
        case .indigo: return .indigo
        case .purple: return .purple
        case .pink: return .pink
        case .red: return .red
        case .orange: return .orange
        case .green: return .green
        case .teal: return .teal
        }
    }
    static let storageKey = "set.personalization.Accent Color"
}

// MARK: - Content (ported from Android settingsPageContent)

func settingsPage(_ route: String) -> (title: String, sections: [SettingsSectionData]) {
    switch route {
    case "chat":
        return ("Chat Settings", [
            SettingsSectionData("MESSAGING", [
                .toggle(title: "Enter is send", subtitle: "Send messages with the Enter key"),
                .toggle(title: "Read receipts", subtitle: "Let others see when you've read", def: true),
                .toggle(title: "Typing indicators", subtitle: "Show when you're typing", def: true),
                .toggle(title: "Link previews", subtitle: "Generate previews for links", def: true),
            ]),
            SettingsSectionData("MEDIA", [
                .toggle(title: "Auto-download media", subtitle: "Download photos and videos automatically", def: true),
                .toggle(title: "Save to gallery", subtitle: "Keep received media in your photo gallery"),
                .toggle(title: "HD photo upload", subtitle: "Send photos at full resolution"),
            ]),
            SettingsSectionData("APPEARANCE", [
                .slider(title: "Message text size", def: 16, range: 12...24, suffix: "sp"),
                .nav(title: "Chat wallpaper", value: "Default"),
                .toggle(title: "Archive read chats", subtitle: "Move chats out of the inbox once read"),
            ]),
        ])

    case "notifications":
        return ("Notifications", [
            SettingsSectionData(nil, [
                .toggle(title: "Allow Notifications", subtitle: "Master switch for all alerts", def: true),
                .nav(title: "iOS Notification Settings", subtitle: "Alert style, lock screen & previews"),
            ]),
            SettingsSectionData("MESSAGES", [
                .toggle(title: "Message notifications", subtitle: "Alert me about new messages", def: true),
                .nav(title: "Show Previews", value: "When Unlocked"),
                .toggle(title: "Reaction notifications", subtitle: "When someone reacts to your message", def: true),
                .toggle(title: "Group notifications", subtitle: "Bundle alerts from the same chat", def: true),
            ]),
            SettingsSectionData("CALLS", [
                .toggle(title: "Call notifications", def: true),
                .toggle(title: "Missed call alerts", def: true),
            ]),
            SettingsSectionData("SOUND & HAPTICS", [
                .toggle(title: "Play sound", def: true),
                .toggle(title: "Vibrate", def: true),
                .nav(title: "Notification sound", value: "Default"),
                .nav(title: "Ringtone", value: "Classic"),
            ]),
            SettingsSectionData("BADGES", [
                .toggle(title: "App icon badge", subtitle: "Show an unread count on the app icon", def: true),
                .toggle(title: "Show unread count", def: true),
            ]),
            SettingsSectionData("SCHEDULE", [
                .toggle(title: "Quiet hours", subtitle: "Silence notifications on a schedule"),
                .nav(title: "Quiet hours schedule", value: "10 PM – 7 AM"),
            ]),
        ])

    case "personalization":
        return ("Personalization", [
            SettingsSectionData("THEME", [
                .nav(title: "Appearance", value: "Light"),
                .nav(title: "App Icon", value: "Default"),
                .nav(title: "Accent Color", value: "Blue"),
                .nav(title: "Components", value: "Liquid Glass"),
            ]),
            SettingsSectionData("CHAT", [
                .nav(title: "Chat Wallpaper", value: "Default"),
                .nav(title: "Bubble Style", value: "Rounded"),
                .nav(title: "Font", value: "System"),
            ]),
            SettingsSectionData("TEXT", [
                .slider(title: "Text size", def: 16, range: 12...24, suffix: "sp"),
                .toggle(title: "Bold text"),
                .toggle(title: "Larger emoji", subtitle: "Show standalone emoji bigger", def: true),
            ]),
            SettingsSectionData("MOTION & EFFECTS", [
                .toggle(title: "Liquid glass effects", subtitle: "Translucent, refracting surfaces", def: true),
                .toggle(title: "Reduce motion", subtitle: "Minimize animations"),
                .toggle(title: "Reduce transparency", subtitle: "Make blurred surfaces more solid"),
                .toggle(title: "Increase contrast"),
            ]),
            SettingsSectionData("SHAPE", [
                .slider(title: "Corner radius", def: 24, range: 0...32, suffix: "dp"),
            ]),
        ])

    case "calls":
        return ("Calls & Video", [
            SettingsSectionData(nil, [ .nav(title: "Who Can Call Me", value: "Everyone") ]),
            SettingsSectionData("AUDIO", [
                .toggle(title: "Noise suppression", subtitle: "Filter out background noise", def: true),
                .toggle(title: "Echo cancellation", def: true),
                .toggle(title: "Auto gain control", subtitle: "Normalize microphone volume", def: true),
                .nav(title: "Audio output", value: "Automatic"),
            ]),
            SettingsSectionData("VIDEO", [
                .toggle(title: "HD video", subtitle: "Send video at higher quality", def: true),
                .toggle(title: "Mirror front camera", def: true),
                .toggle(title: "Start calls with video off"),
                .nav(title: "Default camera", value: "Front"),
            ]),
            SettingsSectionData("DATA", [
                .toggle(title: "Low-data mode", subtitle: "Use less bandwidth on calls"),
                .nav(title: "Video quality", value: "Auto"),
            ]),
            SettingsSectionData("RINGTONE & HAPTICS", [
                .nav(title: "Ringtone", value: "Classic"),
                .toggle(title: "Ringtone vibration", def: true),
                .toggle(title: "Vibrate on connect"),
            ]),
        ])

    case "storage":
        return ("Data & Storage", [
            SettingsSectionData("STORAGE", [
                .info(title: "Total used", value: "1.2 GB"),
                .nav(title: "Manage Storage", subtitle: "Review and delete cached media"),
                .nav(title: "Clear Cache", value: "248 MB"),
            ]),
            SettingsSectionData("BREAKDOWN", [
                .info(title: "Photos & Videos", value: "820 MB"),
                .info(title: "Voice Messages", value: "180 MB"),
                .info(title: "Files & Documents", value: "210 MB"),
            ]),
            SettingsSectionData("AUTO-DOWNLOAD ON WI-FI", [
                .toggle(title: "Photos", def: true),
                .toggle(title: "Videos", def: true),
                .toggle(title: "Voice messages", def: true),
                .toggle(title: "Documents"),
            ]),
            SettingsSectionData("NETWORK", [
                .nav(title: "Network usage", value: "View"),
                .toggle(title: "Use less data for calls"),
            ]),
            SettingsSectionData("BACKUP", [
                .nav(title: "Chat backup", value: "Off"),
                .nav(title: "Backup frequency", value: "Weekly"),
                .toggle(title: "Include videos in backup"),
            ]),
        ])

    case "media":
        return ("Media Controlling", [
            SettingsSectionData("AUTOPLAY", [
                .toggle(title: "Autoplay videos", def: true),
                .toggle(title: "Autoplay GIFs", def: true),
                .toggle(title: "Start videos muted", def: true),
            ]),
            SettingsSectionData("VOICE MESSAGES", [
                .slider(title: "Playback speed", def: 1, range: 0.5...2, suffix: "x"),
                .toggle(title: "Continuous playback", subtitle: "Play the next voice message automatically", def: true),
                .toggle(title: "Raise to listen", subtitle: "Hold the phone to your ear to play", def: true),
            ]),
            SettingsSectionData("VIDEO", [
                .nav(title: "Streaming quality", value: "Auto"),
                .toggle(title: "Loop short videos"),
            ]),
            SettingsSectionData("PLAYBACK", [
                .toggle(title: "Background audio", subtitle: "Keep playing when you leave the app"),
                .toggle(title: "Picture-in-picture", def: true),
                .toggle(title: "Lock-screen controls", subtitle: "Show media controls on the lock screen", def: true),
            ]),
            SettingsSectionData("CAPTIONS", [ .toggle(title: "Always show captions") ]),
        ])

    case "mobiledata":
        return ("Mobile Data", [
            SettingsSectionData(nil, [ .toggle(title: "Use Mobile Data", subtitle: "Allow the app to use cellular data", def: true) ]),
            SettingsSectionData("DATA SAVER", [
                .toggle(title: "Data Saver", subtitle: "Aggressively reduce data usage on mobile", def: true),
                .toggle(title: "Smart quality switching", subtitle: "Automatically drop to lower quality on slow or metered connections", def: true),
                .nav(title: "Mobile media quality", value: "Standard"),
            ]),
            SettingsSectionData("MEDIA OPTIMIZATION", [
                .toggle(title: "Downscale photos", subtitle: "Send smaller photos on mobile data", def: true),
                .toggle(title: "Compress videos", subtitle: "Re-encode videos to a lower bitrate before sending", def: true),
                .toggle(title: "Disable HD uploads", def: true),
                .toggle(title: "Pause GIF autoplay", subtitle: "Don't animate GIFs on mobile data", def: true),
            ]),
            SettingsSectionData("AUTO-DOWNLOAD ON MOBILE", [
                .toggle(title: "Photos"),
                .toggle(title: "Videos"),
                .toggle(title: "Voice messages", def: true),
                .toggle(title: "Documents"),
            ]),
            SettingsSectionData("CALLS", [
                .toggle(title: "Low-data calls", subtitle: "Reduce call bitrate to save data", def: true),
                .toggle(title: "Disable video on mobile", subtitle: "Audio-only calls on cellular"),
            ]),
            SettingsSectionData("PRELOADING", [
                .toggle(title: "Preload next media", subtitle: "Buffer upcoming media (uses more data)"),
                .toggle(title: "Preload link previews"),
            ]),
            SettingsSectionData("DATA LIMIT", [
                .toggle(title: "Set monthly limit", subtitle: "Throttle media once the cap is reached"),
                .slider(title: "Monthly limit", def: 2, range: 1...10, suffix: " GB"),
                .toggle(title: "Warn near limit", def: true),
            ]),
            SettingsSectionData("USAGE", [
                .info(title: "Used this month", value: "320 MB"),
                .info(title: "Saved by Data Saver", value: "1.4 GB"),
                .nav(title: "Reset statistics"),
            ]),
        ])

    case "battery":
        return ("Battery", [
            SettingsSectionData(nil, [
                .info(title: "Battery usage", value: "Normal"),
                .info(title: "Background usage", value: "Low"),
            ]),
            SettingsSectionData("POWER MODE", [
                .toggle(title: "Battery saver", subtitle: "Limit background work to save power"),
                .toggle(title: "Match Low Power Mode", subtitle: "Enable Battery Saver when the phone does", def: true),
                .toggle(title: "Reduce animations", subtitle: "Use simpler transitions when low"),
            ]),
            SettingsSectionData("BACKGROUND", [
                .toggle(title: "Background sync", subtitle: "Keep messages up to date in the background", def: true),
                .toggle(title: "Background calls", subtitle: "Receive calls when the app is closed", def: true),
                .slider(title: "Sync frequency", def: 15, range: 1...60, suffix: " min"),
            ]),
            SettingsSectionData("OPTIMIZATION", [
                .toggle(title: "Pause media on low battery", subtitle: "Stop autoplay and processing below 20%", def: true),
                .toggle(title: "Dim video in calls", subtitle: "Lower brightness during calls to save power"),
                .nav(title: "App battery usage", subtitle: "See a breakdown by feature"),
            ]),
            SettingsSectionData("SYSTEM", [
                .nav(title: "Battery optimization", subtitle: "Allow Alline to run in the background"),
                .nav(title: "Background App Refresh", subtitle: "Let the app refresh on the system schedule"),
            ]),
        ])

    case "privacy":
        return ("Privacy", [
            SettingsSectionData("WHO CAN SEE", [
                .nav(title: "Last Seen & Online", value: "Everyone"),
                .nav(title: "Profile Photo", value: "Contacts"),
                .nav(title: "About", value: "Everyone"),
                .nav(title: "Read Receipts", value: "Contacts"),
            ]),
            SettingsSectionData("MESSAGING", [
                .nav(title: "Default disappearing messages", value: "Off"),
                .toggle(title: "Typing indicators", def: true),
                .toggle(title: "Filter unknown senders", subtitle: "Route messages from non-contacts to Requests"),
                .nav(title: "Blocked contacts"),
            ]),
            SettingsSectionData("DEVICES", [
                .toggle(title: "Notify my devices when opened", subtitle: "Alert your other devices whenever Alline is opened here", def: true),
                .nav(title: "Active sessions", subtitle: "See where you're signed in — and block a screen remotely"),
            ]),
            SettingsSectionData("ENCRYPTION", [
                .nav(title: "Verify security code", subtitle: "Confirm a chat is end-to-end encrypted"),
                .toggle(title: "Key change alerts", subtitle: "Warn me when a contact's encryption keys change", def: true),
                .toggle(title: "Sealed sender", subtitle: "Hide who a message is from — even from our servers"),
            ]),
            SettingsSectionData("CALLS", [
                .toggle(title: "Relay all calls", subtitle: "Route calls through our servers to hide your IP address from the other person"),
            ]),
            SettingsSectionData("ON THIS DEVICE", [
                .toggle(title: "App Lock", subtitle: "Require Face ID or a passcode to open Alline"),
                .nav(title: "Auto-lock", value: "After 1 minute"),
                .toggle(title: "Hide preview in app switcher", subtitle: "Blur chat content in recents", def: true),
                .toggle(title: "Block screenshots", subtitle: "Prevent screenshots & screen recording in chats"),
            ]),
            SettingsSectionData("ADVANCED", [
                .toggle(title: "Incognito keyboard", subtitle: "Ask the keyboard not to learn what you type"),
                .toggle(title: "Proxy media", subtitle: "Download media through our servers to hide your IP from senders"),
                .toggle(title: "Disable link previews", subtitle: "Don't fetch websites to build previews"),
                .toggle(title: "Auto-delete old messages", subtitle: "Remove messages past your disappearing window"),
            ]),
        ])

    case "security":
        return ("Security", [
            SettingsSectionData("ACCOUNT", [
                .nav(title: "Two-step verification", value: "Off"),
                .nav(title: "Change password"),
                .nav(title: "Recovery email", value: "Not set"),
            ]),
            SettingsSectionData("ENCRYPTION", [
                .info(title: "Encryption", value: "End-to-end"),
                .nav(title: "Encryption keys", subtitle: "View and manage this device's keys"),
                .toggle(title: "Maximum encryption", subtitle: "Adds an extra cipher layer over E2E. Much slower, higher battery use, and may fail to decrypt on older devices — not recommended.", warning: true),
                .toggle(title: "Require key verification", subtitle: "Block sending until a new contact's keys are verified"),
            ]),
            SettingsSectionData("APP LOCK", [
                .toggle(title: "App Lock", subtitle: "Require Face ID or a passcode to open Alline"),
                .toggle(title: "Biometric unlock", def: true),
                .nav(title: "Auto-lock", value: "After 1 minute"),
            ]),
            SettingsSectionData("SESSIONS", [
                .toggle(title: "Login alerts", subtitle: "Notify me of new sign-ins", def: true),
                .nav(title: "Active sessions"),
                .nav(title: "Linked devices"),
            ]),
            SettingsSectionData("ADVANCED", [
                .toggle(title: "Block screenshots", subtitle: "Prevent screenshots & screen recording"),
                .toggle(title: "Auto-wipe on failed unlock", subtitle: "Erase local data after 10 failed attempts", warning: true),
                .nav(title: "Security checkup", subtitle: "Review your account's protection"),
            ]),
        ])

    case "age":
        return ("Age Restrictions", [
            SettingsSectionData("YOUR AGE", [
                .nav(title: "Date of Birth", value: "Not set"),
                .nav(title: "Verify Age", subtitle: "Confirm you're 18+ with ID or a card"),
                .info(title: "Age status", value: "Unverified"),
            ]),
            SettingsSectionData("CONTENT", [
                .toggle(title: "Show 18+ content", subtitle: "Requires age verification", warning: true),
                .toggle(title: "Blur sensitive media", subtitle: "Hide explicit photos & videos until tapped", def: true),
                .toggle(title: "Safe search", subtitle: "Filter mature results in search", def: true),
                .nav(title: "Content rating", value: "Teen"),
            ]),
            SettingsSectionData("INTERACTIONS", [
                .toggle(title: "Restrict unknown adults", subtitle: "Limit messages from unverified adult accounts", def: true),
                .nav(title: "Who can add me", value: "Contacts of contacts"),
            ]),
            SettingsSectionData("PARENTAL CONTROLS", [
                .toggle(title: "Require PIN for changes", subtitle: "Lock these settings behind a PIN"),
                .nav(title: "Set PIN"),
                .nav(title: "Screen time limit", value: "Off"),
            ]),
        ])

    case "devices":
        return ("Devices", [
            SettingsSectionData("THIS DEVICE", [
                .info(title: "Status", value: "Trusted"),
                .info(title: "Encryption", value: "End-to-end"),
            ]),
            SettingsSectionData("LINKED DEVICES", [
                .nav(title: "Manage devices", subtitle: "Approve or remove devices that can read your chats"),
            ]),
        ])

    case "help":
        return ("Help", [
            SettingsSectionData("GET HELP", [
                .nav(title: "FAQ", subtitle: "Answers to common questions"),
                .nav(title: "Contact support"),
                .nav(title: "Report a problem"),
                .nav(title: "User guide"),
            ]),
            SettingsSectionData("ABOUT", [
                .info(title: "App version", value: Bundle.main.shortVersion),
                .nav(title: "What's new"),
            ]),
        ])

    case "feedback":
        return ("Feedback", [
            SettingsSectionData("SHARE YOUR THOUGHTS", [
                .nav(title: "Rate Alline Chat"),
                .nav(title: "Suggest a feature"),
                .nav(title: "Report a bug"),
            ]),
            SettingsSectionData("DIAGNOSTICS", [
                .toggle(title: "Share usage analytics", subtitle: "Help improve the app", def: true),
                .toggle(title: "Crash reports", def: true),
            ]),
        ])

    case "terms":
        return ("Terms of Service", [
            SettingsSectionData(nil, [
                .paragraph(title: "Acceptance of Terms", body: "By using Alline Chat you agree to these Terms of Service. If you do not agree, do not use the app. We may update these terms from time to time and will notify you of material changes."),
                .paragraph(title: "Your Account", body: "You are responsible for safeguarding your account and for any activity that happens under it. Keep your credentials private and notify us of any unauthorized use."),
                .paragraph(title: "Acceptable Use", body: "Don't use Alline Chat to break the law, harass others, distribute malware, or infringe anyone's rights. We may suspend accounts that violate these rules."),
                .paragraph(title: "Content", body: "You retain ownership of the content you send. Messages are end-to-end encrypted; we cannot read them and do not sell your data."),
            ]),
        ])

    case "policy":
        return ("Privacy Policy", [
            SettingsSectionData(nil, [
                .paragraph(title: "What We Collect", body: "We collect the minimum needed to run the service: your account identifier, device tokens for notifications, and basic diagnostics. Message content is end-to-end encrypted and never readable by us."),
                .paragraph(title: "How We Use It", body: "Data is used to deliver messages and calls, secure your account, and improve reliability. We do not sell personal data or use message content for advertising."),
                .paragraph(title: "Encryption", body: "Conversations are protected with end-to-end encryption. Keys live only on your trusted devices. Approving a new device is required before it can read your chats."),
                .paragraph(title: "Your Rights", body: "You can request export or deletion of your account data at any time from within the app. Deleting your account removes your data from our servers."),
            ]),
        ])

    default:
        return (route.capitalized, [ SettingsSectionData(nil, [ .info(title: "Coming soon", value: "") ]) ])
    }
}

// MARK: - Detail renderer

struct SettingsDetailView: View {
    let route: String
    @Environment(\.openURL) private var openURL
    @Environment(AppState.self) private var appState

    // Maximum encryption needs the account password on every call (both
    // directions — the server re-verifies it either way), which the toggle
    // itself has nowhere to collect. Same pattern as the Devices/Sessions
    // screens: a password alert gates the actual network call.
    @State private var showMaxEncPassword = false
    @State private var maxEncPassword = ""
    @State private var maxEncPendingValue = false
    @State private var maxEncError: String?

    var body: some View {
        // Pages with real backing state render their own screen; the rest
        // use the data-driven Form below.
        switch route {
        case "storage": StorageSettingsView()
        case "age": AgeAndFamilyView()
        case "devices": DevicesSettingsView()
        default: dataDrivenForm
        }
    }

    // MARK: - Privacy / Security bound rows

    /// True for any toggle title Privacy/Security actually own on iOS — used
    /// to decide whether to render the bound row below or fall through to the
    /// generic UserDefaults-backed one.
    private static let privacyBoundTitles: Set<String> = [
        "Filter unknown senders", "Key change alerts", "Relay all calls",
        "Block screenshots", "Incognito keyboard",
    ]
    private static let securityBoundTitles: Set<String> = [
        "Maximum encryption", "Require key verification", "Auto-wipe on failed unlock",
    ]

    private func isBoundToggle(_ title: String) -> Bool {
        (route == "privacy" && Self.privacyBoundTitles.contains(title))
            || (route == "security" && Self.securityBoundTitles.contains(title))
    }

    @ViewBuilder
    private func boundToggle(_ title: String, subtitle: String?, warning: Bool) -> some View {
        let privacy = PrivacySettings.shared
        let security = SecuritySettings.shared
        switch title {
        case "Filter unknown senders":
            Toggle(isOn: Binding(
                get: { privacy.prefs.silenceUnknown },
                set: { value in Task { _ = await privacy.setSilenceUnknown(value, appState: appState) } }
            )) { toggleLabel(title, subtitle, warning) }
        case "Key change alerts":
            Toggle(isOn: Binding(get: { privacy.keyChangeAlerts }, set: { privacy.setKeyChangeAlerts($0) })) {
                toggleLabel(title, subtitle, warning)
            }
        case "Relay all calls":
            Toggle(isOn: Binding(get: { privacy.relayCalls }, set: { privacy.setRelayCalls($0) })) {
                toggleLabel(title, subtitle, warning)
            }
        case "Block screenshots":
            Toggle(isOn: Binding(get: { privacy.blockScreenshots }, set: { privacy.setBlockScreenshots($0) })) {
                toggleLabel(title, "iOS can't prevent a screenshot the way Android does — this detects one being taken, it doesn't block it.", warning)
            }
        case "Incognito keyboard":
            Toggle(isOn: Binding(get: { privacy.incognitoKeyboard }, set: { privacy.setIncognitoKeyboard($0) })) {
                toggleLabel(title, subtitle, warning)
            }
        case "Maximum encryption":
            Toggle(isOn: Binding(
                get: { security.maxEncryption },
                set: { value in
                    maxEncPendingValue = value
                    maxEncPassword = ""
                    showMaxEncPassword = true
                }
            )) { toggleLabel(title, subtitle, warning) }
            .disabled(!security.maxEncryptionAvailable)
        case "Require key verification":
            Toggle(isOn: Binding(get: { security.requireKeyVerification }, set: { security.setRequireKeyVerification($0) })) {
                toggleLabel(title, subtitle, warning)
            }
        case "Auto-wipe on failed unlock":
            Toggle(isOn: Binding(get: { security.autoWipeOnFailedUnlock }, set: { security.setAutoWipe($0) })) {
                toggleLabel(title, subtitle, warning)
            }
        default:
            EmptyView()
        }
    }

    private func toggleLabel(_ title: String, _ subtitle: String?, _ warning: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
            if let s = subtitle { Text(s).font(.caption).foregroundStyle(warning ? Color.red : Color.secondary) }
        }
    }

    private var dataDrivenForm: some View {
        let page = settingsPage(route)
        return Form {
            ForEach(page.sections) { section in
                Section {
                    ForEach(section.rows) { row in rowView(row) }
                } header: {
                    if let h = section.header { Text(h) }
                }
            }
        }
        .navigationTitle(page.title)
        .navigationBarTitleDisplayMode(.inline)
        .alert(
            maxEncPendingValue ? "Turn on Maximum Encryption?" : "Turn off Maximum Encryption?",
            isPresented: $showMaxEncPassword
        ) {
            SecureField("Account password", text: $maxEncPassword)
            Button(maxEncPendingValue ? "Turn On" : "Turn Off") { confirmMaxEncryption() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(maxEncPendingValue
                 ? "This signs out every other device on this account and pins it to this one."
                 : "Other devices can be added to this account again.")
        }
        .alert("Security", isPresented: .init(
            get: { maxEncError != nil },
            set: { if !$0 { maxEncError = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(maxEncError ?? "")
        }
    }

    private func confirmMaxEncryption() {
        let password = maxEncPassword
        maxEncPassword = ""
        Task {
            let ok = await SecuritySettings.shared.requestMaxEncryption(
                maxEncPendingValue, password: password, appState: appState
            )
            if !ok { maxEncError = "Wrong password." }
        }
    }

    @ViewBuilder
    private func rowView(_ row: SettingRow) -> some View {
        switch row {
        case let .toggle(title, subtitle, def, warning):
            // Privacy/Security have their own real backing objects (server
            // sync for the server-owned ones, a dedicated local store for the
            // rest) — gated on `route` so a title reused elsewhere (e.g. Chat
            // Settings' own "Read receipts") isn't cross-wired to them.
            if isBoundToggle(title) {
                boundToggle(title, subtitle: subtitle, warning: warning)
            } else {
                SettingsToggleRow(title: title, subtitle: subtitle, warning: warning, key: boolKey(title), def: def)
            }

        case let .nav(title, subtitle, value):
            // A handful of navs are functional; the rest are inert display rows.
            switch title {
            case "iOS Notification Settings":
                // Deep-links into the iOS Settings app (OS-controlled chrome).
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                } label: { navRow(title, subtitle, value) }
                .buttonStyle(.plain)
            case "Appearance":
                AppearanceNavRow()
            case "Accent Color":
                AccentColorNavRow()
            case "App Icon":
                AppIconNavRow()
            case "Active sessions":
                NavigationLink { ActiveSessionsView() } label: { navRowPlain(title, subtitle) }
            case "Blocked contacts":
                NavigationLink { BlockedContactsView() } label: { navRowPlain(title, subtitle) }
            case "Change password":
                NavigationLink { ChangePasswordView() } label: { navRowPlain(title, subtitle) }
            case "Linked devices", "Manage devices", "Encryption keys":
                NavigationLink { ManageDevicesView() } label: { navRowPlain(title, subtitle) }
            case "Auto-lock":
                AutoLockNavRow()
            case "Quiet hours schedule":
                QuietHoursNavRow()
            case "Last Seen & Online" where route == "privacy":
                NavigationLink { AudiencePickerView(field: .lastSeen) } label: {
                    navRow(title, subtitle, PrivacySettings.shared.audience(for: .lastSeen))
                }
            case "Profile Photo" where route == "privacy":
                NavigationLink { AudiencePickerView(field: .profilePhoto) } label: {
                    navRow(title, subtitle, PrivacySettings.shared.audience(for: .profilePhoto))
                }
            case "About" where route == "privacy":
                NavigationLink { AudiencePickerView(field: .about) } label: {
                    navRow(title, subtitle, PrivacySettings.shared.audience(for: .about))
                }
            case "Read Receipts" where route == "privacy":
                NavigationLink { AudiencePickerView(field: .readReceipts) } label: {
                    navRow(title, subtitle, PrivacySettings.shared.audience(for: .readReceipts))
                }
            case "Security checkup":
                NavigationLink { SecurityCheckupView() } label: { navRowPlain(title, subtitle) }
            default:
                navRow(title, subtitle, value)
            }

        case let .slider(title, def, range, suffix):
            SettingsSliderRow(title: title, range: range, suffix: suffix, key: "set.\(route).slider.\(title)", def: def)

        case let .info(title, value):
            LabeledContent(title) { Text(value).foregroundStyle(.secondary) }

        case let .paragraph(title, body):
            VStack(alignment: .leading, spacing: 6) {
                Text(title).font(.headline)
                Text(body).font(.subheadline).foregroundStyle(.secondary)
            }
            .padding(.vertical, 4)
        }
    }

    @ViewBuilder
    private func navRow(_ title: String, _ subtitle: String?, _ value: String?) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let s = subtitle { Text(s).font(.caption).foregroundStyle(.secondary) }
            }
            Spacer()
            if let v = value { Text(v).foregroundStyle(.secondary) }
            Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(.tertiary)
        }
        .contentShape(Rectangle())
    }

    /// NavigationLink label variant — the link draws its own chevron.
    @ViewBuilder
    private func navRowPlain(_ title: String, _ subtitle: String?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
            if let s = subtitle { Text(s).font(.caption).foregroundStyle(.secondary) }
        }
    }

    // Functional keys map to their canonical stores (shared between the
    // Privacy and Security pages, and read by AppLockManager/PrivacyPrefs/
    // SocketClient); everything else is namespaced by route.
    private func boolKey(_ title: String) -> String {
        switch title {
        case "Read receipts": return "send_read_receipts"
        case "Typing indicators": return "typing_indicators"
        case "App Lock": return "applock.enabled"
        case "Biometric unlock": return "applock.biometric"
        case "Hide preview in app switcher": return "privacy.hidePreview"
        case "Notify my devices when opened": return "privacy.notifyDevicesOnOpen"
        default: return "set.\(route).\(title)"
        }
    }
}

// Reactive, self-persisting rows (local @State → live UI; written to UserDefaults).

private struct SettingsToggleRow: View {
    let title: String
    let subtitle: String?
    let warning: Bool
    let key: String
    @State private var on: Bool

    init(title: String, subtitle: String?, warning: Bool, key: String, def: Bool) {
        self.title = title; self.subtitle = subtitle; self.warning = warning; self.key = key
        _on = State(initialValue: UserDefaults.standard.object(forKey: key) as? Bool ?? def)
    }

    var body: some View {
        Toggle(isOn: $on) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let s = subtitle {
                    Text(s).font(.caption).foregroundStyle(warning ? Color.red : Color.secondary)
                }
            }
        }
        .onChange(of: on) { _, v in
            UserDefaults.standard.set(v, forKey: key)
            NotificationPrefs.didChange(key: key, value: v)
        }
    }
}

private struct SettingsSliderRow: View {
    let title: String
    let range: ClosedRange<Double>
    let suffix: String
    let key: String
    @State private var value: Double

    init(title: String, range: ClosedRange<Double>, suffix: String, key: String, def: Double) {
        self.title = title; self.range = range; self.suffix = suffix; self.key = key
        _value = State(initialValue: UserDefaults.standard.object(forKey: key) as? Double ?? def)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title)
                Spacer()
                Text(label).foregroundStyle(.secondary).monospacedDigit()
            }
            Slider(value: $value, in: range)
                .onChange(of: value) { _, v in UserDefaults.standard.set(v, forKey: key) }
        }
    }

    private var label: String {
        suffix == "x" ? String(format: "%.1f", value) + suffix : "\(Int(value.rounded()))" + suffix
    }
}

// MARK: - Personalization pickers (functional appearance + accent)

/// "Appearance" row → shows the live selection and pushes a System/Light/Dark
/// picker. Writing `mode` re-tints + re-schemes the whole app via @AppStorage.
private struct AppearanceNavRow: View {
    @AppStorage(AppearanceMode.storageKey) private var mode: AppearanceMode = .system
    var body: some View {
        NavigationLink { AppearancePickerView() } label: {
            LabeledContent("Appearance") { Text(mode.rawValue) }
        }
    }
}

private struct AppearancePickerView: View {
    @AppStorage(AppearanceMode.storageKey) private var mode: AppearanceMode = .system
    var body: some View {
        Form {
            Section {
                ForEach(AppearanceMode.allCases) { m in
                    Button { mode = m; Haptics.selection() } label: {
                        HStack {
                            Image(systemName: icon(m)).frame(width: 24)
                            Text(m.rawValue).foregroundStyle(.primary)
                            Spacer()
                            if m == mode { Image(systemName: "checkmark").fontWeight(.semibold) }
                        }
                    }
                }
            } footer: {
                Text("System follows your device's Light / Dark setting automatically.")
            }
        }
        .navigationTitle("Appearance")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func icon(_ m: AppearanceMode) -> String {
        switch m {
        case .system: return "circle.lefthalf.filled"
        case .light: return "sun.max"
        case .dark: return "moon.stars"
        }
    }
}

private struct AccentColorNavRow: View {
    @AppStorage(AccentColor.storageKey) private var accent: AccentColor = .blue
    var body: some View {
        NavigationLink { AccentColorPickerView() } label: {
            LabeledContent("Accent Color") {
                HStack(spacing: 6) {
                    Circle().fill(accent.color).frame(width: 14, height: 14)
                    Text(accent.rawValue)
                }
            }
        }
    }
}

private struct AccentColorPickerView: View {
    @AppStorage(AccentColor.storageKey) private var accent: AccentColor = .blue
    private let columns = [GridItem(.adaptive(minimum: 56), spacing: 16)]

    var body: some View {
        Form {
            Section {
                LazyVGrid(columns: columns, spacing: 16) {
                    ForEach(AccentColor.allCases) { c in
                        Button { accent = c; Haptics.selection() } label: {
                            ZStack {
                                Circle().fill(c.color).frame(width: 44, height: 44)
                                if c == accent {
                                    Circle().strokeBorder(Color.primary.opacity(0.9), lineWidth: 3)
                                        .frame(width: 54, height: 54)
                                    Image(systemName: "checkmark").foregroundStyle(.white).fontWeight(.bold)
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 8)
            } header: {
                Text("Accent")
            } footer: {
                Text("Tints buttons, links, switches and the tab bar across the app.")
            }
        }
        .navigationTitle("Accent Color")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - App Icon (alternate icons from the asset catalog)

/// One selectable home-screen icon. `id` is the asset-catalog set name
/// (empty = the primary `AppIcon`); `gradient` previews its background.
struct AppIconOption: Identifiable {
    let id: String
    let label: String
    let gradient: [Color]
    var altName: String? { id.isEmpty ? nil : id }
}

let appIconOptions: [AppIconOption] = [
    AppIconOption(id: "", label: "Default",
                  gradient: [.white, Color(red: 0xE6/255, green: 0xEA/255, blue: 0xF4/255)]),
    AppIconOption(id: "AppIconMidnight", label: "Midnight",
                  gradient: [Color(red: 0x1A/255, green: 0x0E/255, blue: 0x24/255),
                             Color(red: 0x0F/255, green: 0x06/255, blue: 0x13/255)]),
    AppIconOption(id: "AppIconOcean", label: "Ocean",
                  gradient: [Color(red: 0x00/255, green: 0x62/255, blue: 0xFF/255),
                             Color(red: 0x4A/255, green: 0x37/255, blue: 0xFF/255)]),
    AppIconOption(id: "AppIconSunset", label: "Sunset",
                  gradient: [Color(red: 0xFF/255, green: 0x7A/255, blue: 0x00/255),
                             Color(red: 0xFF/255, green: 0x49/255, blue: 0xC0/255)]),
]

private struct AppIconNavRow: View {
    @AppStorage("set.personalization.App Icon") private var selected = ""
    var body: some View {
        NavigationLink { AppIconPickerView() } label: {
            LabeledContent("App Icon") {
                Text(appIconOptions.first { $0.id == selected }?.label ?? "Default")
            }
        }
    }
}

private struct AppIconPickerView: View {
    @AppStorage("set.personalization.App Icon") private var selected = ""

    var body: some View {
        Form {
            Section {
                ForEach(appIconOptions) { opt in
                    Button { choose(opt) } label: {
                        HStack(spacing: 14) {
                            RoundedRectangle(cornerRadius: 13, style: .continuous)
                                .fill(LinearGradient(colors: opt.gradient, startPoint: .top, endPoint: .bottom))
                                .frame(width: 50, height: 50)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                                        .strokeBorder(Color.primary.opacity(0.12))
                                )
                            Text(opt.label).foregroundStyle(.primary)
                            Spacer()
                            if opt.id == selected {
                                Image(systemName: "checkmark").fontWeight(.semibold)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            } footer: {
                Text("Changes the icon shown on your Home Screen.")
            }
        }
        .navigationTitle("App Icon")
        .navigationBarTitleDisplayMode(.inline)
        // Reconcile with whatever icon iOS actually has set (it persists
        // natively across launches, independent of our mirror).
        .onAppear { selected = UIApplication.shared.alternateIconName ?? "" }
    }

    private func choose(_ opt: AppIconOption) {
        guard opt.id != selected else { return }
        guard UIApplication.shared.supportsAlternateIcons else { return }
        UIApplication.shared.setAlternateIconName(opt.altName) { error in
            Task { @MainActor in
                if let error {
                    print("App icon change failed: \(error.localizedDescription)")
                } else {
                    selected = opt.id
                    Haptics.selection()
                }
            }
        }
    }
}

// MARK: - Settings menu (the entry screen)

struct SettingsMenuItem: Identifiable {
    let id = UUID()
    let icon: String
    let title: String
    let color: Color
    let route: String
}
struct SettingsMenuGroup: Identifiable {
    let id = UUID()
    let header: String
    let items: [SettingsMenuItem]
}

let settingsMenu: [SettingsMenuGroup] = [
    SettingsMenuGroup(header: "PREFERENCES", items: [
        SettingsMenuItem(icon: "bubble.left.fill", title: "Chat Settings", color: Color(red: 0.20, green: 0.78, blue: 0.35), route: "chat"),
        SettingsMenuItem(icon: "bell.fill", title: "Notifications", color: Color(red: 1.0, green: 0.23, blue: 0.19), route: "notifications"),
        SettingsMenuItem(icon: "paintpalette.fill", title: "Personalization", color: Color(red: 0.69, green: 0.32, blue: 0.87), route: "personalization"),
        SettingsMenuItem(icon: "video.fill", title: "Calls & Video", color: Color(red: 0.19, green: 0.69, blue: 0.78), route: "calls"),
    ]),
    SettingsMenuGroup(header: "DATA & DEVICE", items: [
        SettingsMenuItem(icon: "internaldrive.fill", title: "Data & Storage", color: Color(red: 0.35, green: 0.34, blue: 0.84), route: "storage"),
        SettingsMenuItem(icon: "play.fill", title: "Media Controlling", color: Color(red: 1.0, green: 0.58, blue: 0.0), route: "media"),
        SettingsMenuItem(icon: "antenna.radiowaves.left.and.right", title: "Mobile Data", color: Color(red: 0.20, green: 0.78, blue: 0.35), route: "mobiledata"),
        SettingsMenuItem(icon: "battery.100", title: "Battery", color: Color(red: 1.0, green: 0.70, blue: 0.0), route: "battery"),
    ]),
    SettingsMenuGroup(header: "PRIVACY & SECURITY", items: [
        SettingsMenuItem(icon: "lock.fill", title: "Privacy", color: .blue, route: "privacy"),
        SettingsMenuItem(icon: "checkmark.shield.fill", title: "Security", color: Color(red: 0.20, green: 0.78, blue: 0.35), route: "security"),
        SettingsMenuItem(icon: "hand.raised.fill", title: "Age Restrictions", color: Color(red: 1.0, green: 0.23, blue: 0.19), route: "age"),
        SettingsMenuItem(icon: "laptopcomputer.and.iphone", title: "Devices", color: Color(red: 0.35, green: 0.34, blue: 0.84), route: "devices"),
    ]),
    SettingsMenuGroup(header: "ABOUT & SUPPORT", items: [
        SettingsMenuItem(icon: "questionmark.circle.fill", title: "Help", color: .blue, route: "help"),
        SettingsMenuItem(icon: "exclamationmark.bubble.fill", title: "Feedback", color: Color(red: 0.69, green: 0.32, blue: 0.87), route: "feedback"),
        SettingsMenuItem(icon: "doc.text.fill", title: "Terms of Service", color: Color(red: 0.56, green: 0.56, blue: 0.58), route: "terms"),
        SettingsMenuItem(icon: "lock.shield.fill", title: "Privacy Policy", color: Color(red: 0.56, green: 0.56, blue: 0.58), route: "policy"),
    ]),
]

// MARK: - Search index (every category + control title → its page)

struct SettingsSearchEntry: Identifiable {
    let id = UUID()
    let route: String
    let pageTitle: String
    let label: String
}

private func searchableTitle(_ row: SettingRow) -> String {
    switch row {
    case .toggle(let t, _, _, _): return t
    case .nav(let t, _, _): return t
    case .slider(let t, _, _, _): return t
    case .info(let t, _): return t
    case .paragraph(let t, _): return t
    }
}

let settingsSearchIndex: [SettingsSearchEntry] = {
    var out: [SettingsSearchEntry] = []
    for group in settingsMenu {
        for item in group.items {
            let page = settingsPage(item.route)
            out.append(SettingsSearchEntry(route: item.route, pageTitle: page.title, label: item.title))
            for section in page.sections {
                for row in section.rows {
                    out.append(SettingsSearchEntry(route: item.route, pageTitle: page.title, label: searchableTitle(row)))
                }
            }
        }
    }
    return out
}()

// MARK: - Settings root (profile card + categories + search)

struct SettingsRootView: View {
    @Environment(AppState.self) private var appState
    @State private var query = ""

    private var results: [SettingsSearchEntry] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return [] }
        return settingsSearchIndex.filter {
            $0.label.lowercased().contains(q) || $0.pageTitle.lowercased().contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if query.isEmpty {
                    if let user = appState.currentUser {
                        Section {
                            NavigationLink { AccountDetailView() } label: { accountCard(user) }
                        }
                    }
                    ForEach(settingsMenu) { group in
                        Section(group.header) {
                            ForEach(group.items) { item in
                                NavigationLink { SettingsDetailView(route: item.route) } label: { menuRow(item) }
                            }
                        }
                    }
                } else {
                    Section {
                        if results.isEmpty {
                            Text("No settings found").foregroundStyle(.secondary)
                        } else {
                            ForEach(results) { e in
                                NavigationLink { SettingsDetailView(route: e.route) } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(e.label)
                                        Text(e.pageTitle).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("Settings")
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search settings")
        }
    }

    private func accountCard(_ user: User) -> some View {
        HStack(spacing: 14) {
            AvatarView(name: user.username, avatarURL: user.avatar, size: 56)
            VStack(alignment: .leading, spacing: 3) {
                Text(user.username).font(.system(size: 20, weight: .bold))
                Text(user.email?.isEmpty == false ? user.email! : "Account, profile & sign-out")
                    .font(.system(size: 13)).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 6)
    }

    private func menuRow(_ item: SettingsMenuItem) -> some View {
        HStack(spacing: 12) {
            Image(systemName: item.icon)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 29, height: 29)
                .background(RoundedRectangle(cornerRadius: 7, style: .continuous).fill(item.color))
            Text(item.title)
        }
    }
}

// MARK: - Account detail (avatar + account rows + sign out)

struct AccountDetailView: View {
    @Environment(AppState.self) private var appState

    var body: some View {
        Form {
            if let user = appState.currentUser {
                Section {
                    HStack {
                        Spacer()
                        VStack(spacing: 10) {
                            AvatarView(name: user.username, avatarURL: user.avatar, size: 92)
                            Text("@\(user.username)").font(.title3.weight(.bold))
                        }
                        Spacer()
                    }
                    .padding(.vertical, 8)
                    .listRowBackground(Color.clear)
                }
                // Alline Plus — subscription (StoreKit 2 → backend-verified).
                Section {
                    NavigationLink { AllinePlusScreen() } label: {
                        HStack(spacing: 12) {
                            Text("✦")
                                .font(.system(size: 22, weight: .bold))
                                .foregroundStyle(
                                    LinearGradient(colors: [Color(red: 0, green: 0.24, blue: 1), Color(red: 0.87, green: 0, blue: 1)],
                                                   startPoint: .bottomLeading, endPoint: .topTrailing)
                                )
                            VStack(alignment: .leading, spacing: 1) {
                                Text("Alline Plus")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(
                                        LinearGradient(colors: [Color(red: 0, green: 0.24, blue: 1), Color(red: 0.87, green: 0, blue: 1)],
                                                       startPoint: .leading, endPoint: .trailing)
                                    )
                                Text(PlusStore.shared.status.plus ? "Active ✦" : "1 TB storage, HD calls & exclusive perks")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                Section("ACCOUNT") {
                    LabeledContent("Username") { Text(user.username).foregroundStyle(.secondary) }
                    LabeledContent("Email") { Text(user.email?.isEmpty == false ? user.email! : "Add").foregroundStyle(.secondary) }
                    LabeledContent("Phone") { Text("Add").foregroundStyle(.secondary) }
                    LabeledContent("User ID") {
                        Text(String(user.id.prefix(12))).foregroundStyle(.secondary).font(.system(.body, design: .monospaced))
                    }
                }
            }
            Section {
                Button(role: .destructive) { signOut() } label: {
                    HStack { Spacer(); Label("Sign Out", systemImage: "rectangle.portrait.and.arrow.right"); Spacer() }
                }
            }
        }
        .navigationTitle("Account")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func signOut() {
        Haptics.light()
        let token = appState.authToken
        PushManager.shared.onSignOut()
        SocketClient.shared.disconnect()
        appState.signOut()
        if let token { Task { await NetworkAPI.shared.logout(token: token) } }
    }
}
