//
//  FeaturePrefs.swift
//  AllineChat
//
//  Live accessors for the settings that were previously decorative — the
//  rows wrote a value into UserDefaults and nothing ever read it back.
//
//  Every key here is spelled exactly as `SettingsScreens` derives it
//  (`set.<route>.<Title>`, or `set.<route>.slider.<Title>`), because that is
//  the contract between the data-driven rows and the code that acts on them.
//  Get a character wrong and the switch silently goes dead again — which is
//  precisely how this page full of no-op toggles came to exist.
//

import Foundation
import SwiftUI
import Network

private func flag(_ key: String, _ def: Bool) -> Bool {
    UserDefaults.standard.object(forKey: key) as? Bool ?? def
}
private func number(_ key: String, _ def: Double) -> Double {
    UserDefaults.standard.object(forKey: key) as? Double ?? def
}

// MARK: - Media

enum MediaPrefs {
    static var autoplayVideos: Bool     { flag("set.media.Autoplay videos", true) }
    static var autoplayGIFs: Bool       { flag("set.media.Autoplay GIFs", true) }
    static var startMuted: Bool         { flag("set.media.Start videos muted", true) }
    static var loopShortVideos: Bool    { flag("set.media.Loop short videos", false) }
    static var continuousPlayback: Bool { flag("set.media.Continuous playback", false) }
    static var backgroundAudio: Bool    { flag("set.media.Background audio", false) }
    static var lockScreenControls: Bool { flag("set.media.Lock-screen controls", true) }
    static var pictureInPicture: Bool   { flag("set.media.Picture-in-picture", true) }
    static var raiseToListen: Bool      { flag("set.media.Raise to listen", true) }
    static var alwaysShowCaptions: Bool { flag("set.media.Always show captions", false) }
    /// 0.5…2.0 playback rate.
    static var playbackSpeed: Double    { number("set.media.slider.Playback speed", 1.0) }

    /// A clip counts as "short" — and so eligible for looping — under this.
    static let shortVideoSeconds: Double = 30
}

// MARK: - Calls & video

enum CallPrefs {
    static var startWithVideoOff: Bool  { flag("set.calls.Start calls with video off", false) }
    static var hdVideo: Bool            { flag("set.calls.HD video", true) }
    static var mirrorFrontCamera: Bool  { flag("set.calls.Mirror front camera", true) }
    static var lowDataMode: Bool        { flag("set.calls.Low-data mode", false) }
    static var echoCancellation: Bool   { flag("set.calls.Echo cancellation", true) }
    static var noiseSuppression: Bool   { flag("set.calls.Noise suppression", true) }
    static var autoGainControl: Bool    { flag("set.calls.Auto gain control", true) }
    static var ringtoneVibration: Bool  { flag("set.calls.Ringtone vibration", true) }
    static var vibrateOnConnect: Bool   { flag("set.calls.Vibrate on connect", false) }

    /// Capture resolution, after HD and the two data-saving switches have had
    /// their say. Low-data always wins — it exists to cut bytes on the wire.
    static var captureHeight: Int {
        if lowDataMode || DataPrefs.lowDataCalls || StoragePrefs.lessDataForCalls
            || BatteryPrefs.saverActive { return 480 }
        return hdVideo ? 1080 : 720
    }
}

// MARK: - Battery

enum BatteryPrefs {
    static var batterySaver: Bool          { flag("set.battery.Battery saver", false) }
    static var matchLowPowerMode: Bool     { flag("set.battery.Match Low Power Mode", true) }
    static var reduceAnimations: Bool      { flag("set.battery.Reduce animations", false) }
    static var backgroundSync: Bool        { flag("set.battery.Background sync", true) }
    static var backgroundCalls: Bool       { flag("set.battery.Background calls", true) }
    static var dimVideoInCalls: Bool       { flag("set.battery.Dim video in calls", false) }
    static var pauseMediaOnLowBattery: Bool { flag("set.battery.Pause media on low battery", false) }
    /// Minutes between background refreshes.
    static var syncMinutes: Double         { number("set.battery.slider.Sync frequency", 15) }

    /// The app's own saver, OR the system's when the user asked us to follow it.
    static var saverActive: Bool {
        batterySaver || (matchLowPowerMode && ProcessInfo.processInfo.isLowPowerModeEnabled)
    }

    /// Below this the "pause media" switch takes effect.
    static var batteryIsLow: Bool {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let level = UIDevice.current.batteryLevel
        return level >= 0 && level <= 0.2 && UIDevice.current.batteryState != .charging
    }

    static var shouldPauseMedia: Bool { pauseMediaOnLowBattery && batteryIsLow }
}

// MARK: - Mobile data & storage

/// What may cross the network right now, given the connection type and the
/// user's data rules. One decision point rather than a flag checked ad hoc,
/// so a new download site can't quietly ignore the rules.
enum DataPrefs {
    enum Kind: String { case photo, video, voice, document, linkPreview, gif }

    static var useMobileData: Bool      { flag("set.mobiledata.Use Mobile Data", true) }
    static var dataSaver: Bool          { flag("set.mobiledata.Data Saver", false) }
    static var photosOnCellular: Bool   { flag("set.mobiledata.Photos", true) }
    static var videosOnCellular: Bool   { flag("set.mobiledata.Videos", false) }
    static var voiceOnCellular: Bool    { flag("set.mobiledata.Voice messages", true) }
    static var documentsOnCellular: Bool { flag("set.mobiledata.Documents", false) }
    static var preloadLinkPreviews: Bool { flag("set.mobiledata.Preload link previews", true) }
    static var pauseGIFAutoplay: Bool   { flag("set.mobiledata.Pause GIF autoplay", false) }
    static var preloadNextMedia: Bool   { flag("set.mobiledata.Preload next media", false) }
    static var downscalePhotos: Bool    { flag("set.mobiledata.Downscale photos", false) }
    static var compressVideos: Bool     { flag("set.mobiledata.Compress videos", true) }
    static var disableHDUploads: Bool   { flag("set.mobiledata.Disable HD uploads", false) }
    static var disableVideoOnMobile: Bool { flag("set.mobiledata.Disable video on mobile", false) }
    static var lowDataCalls: Bool       { flag("set.mobiledata.Low-data calls", false) }
    static var smartQuality: Bool       { flag("set.mobiledata.Smart quality switching", true) }
    static var warnNearLimit: Bool      { flag("set.mobiledata.Warn near limit", true) }
    static var setMonthlyLimit: Bool    { flag("set.mobiledata.Set monthly limit", false) }
    /// Megabytes.
    static var monthlyLimitMB: Double   { number("set.mobiledata.slider.Monthly limit", 2048) }

    static var onCellular: Bool { NetworkReachability.shared.isCellular }

    /// May we fetch this kind of thing right now?
    static func allowsDownload(_ kind: Kind) -> Bool {
        guard onCellular else { return true }          // Wi-Fi: no restrictions.
        guard useMobileData else { return false }      // Mobile data off entirely.
        if setMonthlyLimit && DataUsage.shared.overLimit { return false }
        if dataSaver {
            // Saver keeps the cheap things and drops the expensive ones.
            switch kind {
            case .photo, .voice, .linkPreview: break
            case .video, .document, .gif: return false
            }
        }
        switch kind {
        case .photo: return photosOnCellular
        case .video: return videosOnCellular && !disableVideoOnMobile
        case .voice: return voiceOnCellular
        case .document: return documentsOnCellular
        case .linkPreview: return preloadLinkPreviews
        case .gif: return !pauseGIFAutoplay
        }
    }

    /// Longest edge + JPEG quality for an outgoing photo, after HD upload,
    /// Data Saver and "downscale photos" have been applied.
    static func uploadBudget(hdRequested: Bool) -> (maxPixel: CGFloat, quality: CGFloat) {
        let cellularSqueeze = onCellular && (dataSaver || downscalePhotos || disableHDUploads)
        if cellularSqueeze || BatteryPrefs.saverActive { return (1280, 0.75) }
        return hdRequested ? (3840, 0.95) : (1920, 0.85)
    }
}

/// Rolling monthly total of bytes this app moved over cellular. Small and
/// device-local — enough to enforce "Set monthly limit" and warn near it,
/// which is all the setting promises.
@MainActor
final class DataUsage {
    static let shared = DataUsage()
    private let bytesKey = "data.usage.bytes"
    private let periodKey = "data.usage.period"

    private var period: String {
        let c = Calendar.current.dateComponents([.year, .month], from: Date())
        return "\(c.year ?? 0)-\(c.month ?? 0)"
    }

    private(set) var bytes: Int64 {
        get { Int64(UserDefaults.standard.integer(forKey: bytesKey)) }
        set { UserDefaults.standard.set(Int(newValue), forKey: bytesKey) }
    }

    private func rollIfNewMonth() {
        let stored = UserDefaults.standard.string(forKey: periodKey)
        guard stored != period else { return }
        UserDefaults.standard.set(period, forKey: periodKey)
        bytes = 0
    }

    func record(_ count: Int) {
        guard count > 0, DataPrefs.onCellular else { return }
        rollIfNewMonth()
        bytes += Int64(count)
    }

    var usedMB: Double { Double(bytes) / 1_048_576 }
    var overLimit: Bool { DataPrefs.setMonthlyLimit && usedMB >= DataPrefs.monthlyLimitMB }
    var nearLimit: Bool { DataPrefs.setMonthlyLimit && usedMB >= DataPrefs.monthlyLimitMB * 0.9 }
    func reset() { bytes = 0 }
}

/// Is the current path cellular? Cheap, always-on, and the thing every data
/// rule hinges on.
final class NetworkReachability: @unchecked Sendable {
    static let shared = NetworkReachability()
    private let monitor = NWPathMonitor()
    private var cellular = false
    private let lock = NSLock()

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            lock.lock()
            cellular = path.usesInterfaceType(.cellular)
            lock.unlock()
        }
        monitor.start(queue: DispatchQueue(label: "alline.reachability"))
    }

    var isCellular: Bool {
        lock.lock(); defer { lock.unlock() }
        return cellular
    }
}

// MARK: - Storage

enum StoragePrefs {
    static var keepPhotos: Bool     { flag("set.storage.Photos", true) }
    static var keepVideos: Bool     { flag("set.storage.Videos", true) }
    static var keepVoice: Bool      { flag("set.storage.Voice messages", true) }
    static var keepDocuments: Bool  { flag("set.storage.Documents", true) }
    static var backupIncludesVideos: Bool { flag("set.storage.Include videos in backup", false) }
    static var lessDataForCalls: Bool { flag("set.storage.Use less data for calls", false) }

    /// Should a received item of this kind be written to the on-disk cache?
    static func caches(_ kind: DataPrefs.Kind) -> Bool {
        switch kind {
        case .photo, .gif: return keepPhotos
        case .video: return keepVideos
        case .voice: return keepVoice
        case .document: return keepDocuments
        case .linkPreview: return true
        }
    }
}

// MARK: - Notifications (the ones the master switch doesn't cover)

enum NotificationExtras {
    static var reactionNotifications: Bool { flag("set.notifications.Reaction notifications", true) }
    static var groupNotifications: Bool    { flag("set.notifications.Group notifications", true) }
    static var missedCallAlerts: Bool      { flag("set.notifications.Missed call alerts", true) }
    static var showUnreadCount: Bool       { flag("set.notifications.Show unread count", true) }
    static var vibrate: Bool               { flag("set.notifications.Vibrate", true) }
}

// MARK: - Privacy

enum PrivacyExtras {
    static var autoDeleteOldMessages: Bool { flag("set.privacy.Auto-delete old messages", false) }
    static var disableLinkPreviews: Bool   { flag("set.privacy.Disable link previews", false) }
    static var proxyMedia: Bool            { flag("set.privacy.Proxy media", false) }
    static var sealedSender: Bool          { flag("set.privacy.Sealed sender", true) }
}

enum SecurityExtras {
    static var loginAlerts: Bool { flag("set.security.Login alerts", true) }
}

// MARK: - Age / content

enum AgePrefs {
    // "Show 18+ content" is owned by `AgeVerificationState` (same key), which
    // pairs it with age verification — a second accessor here would let code
    // reveal explicit media without the verified half of that check.
    static var blurSensitiveMedia: Bool   { flag("set.age.Blur sensitive media", true) }
    static var safeSearch: Bool           { flag("set.age.Safe search", true) }
    static var restrictUnknownAdults: Bool { flag("set.age.Restrict unknown adults", false) }
    static var requirePINForChanges: Bool { flag("set.age.Require PIN for changes", false) }
}

// MARK: - Diagnostics

enum FeedbackPrefs {
    static var crashReports: Bool  { flag("set.feedback.Crash reports", true) }
    static var usageAnalytics: Bool { flag("set.feedback.Share usage analytics", false) }
}

import UIKit
