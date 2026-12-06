//
//  PushManager.swift
//  AllineChat
//
//  iOS push notifications via Firebase Cloud Messaging — the same backend
//  the Android client and our server (server/src/fcm.ts) use.
//
//  Firebase is OPTIONAL at build time: everything Firebase-specific is behind
//  `#if canImport(FirebaseMessaging)`. With the SDK absent the app builds and
//  runs fine (push simply disabled); add the firebase-ios-sdk package and a
//  GoogleService-Info.plist and push lights up automatically — no code change.
//  See ios/PUSH_SETUP.md.
//

import Foundation
import Combine
import UIKit
import UserNotifications

#if canImport(FirebaseCore)
import FirebaseCore
#endif
#if canImport(FirebaseMessaging)
import FirebaseMessaging
#endif

final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        #if canImport(FirebaseCore) && canImport(FirebaseMessaging)
        // Only configure Firebase when its plist is present — otherwise
        // FirebaseApp.configure() throws and crashes the app on launch.
        if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
            FirebaseApp.configure()
            Messaging.messaging().delegate = self
            PushManager.shared.isAvailable = true
        } else {
            print("🔔 [Push] GoogleService-Info.plist missing — push disabled (see ios/PUSH_SETUP.md)")
        }
        #else
        print("🔔 [Push] Firebase SDK not added — push disabled (app runs normally)")
        #endif
        return true
    }

    func application(
        _ application: UIApplication,
        didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
        #if canImport(FirebaseMessaging)
        Messaging.messaging().apnsToken = deviceToken
        #endif
    }

    func application(
        _ application: UIApplication,
        didFailToRegisterForRemoteNotificationsWithError error: Error
    ) {
        print("🔔 [Push] APNs registration failed: \(error.localizedDescription)")
    }

    // Show banners while the app is foregrounded — but honor the in-app
    // Notification settings (master switch, per-type, sound, badge, quiet
    // hours). Background pushes are drawn by iOS from the server payload and
    // can't be gated here.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        let info = notification.request.content.userInfo
        let type = info["type"] as? String ?? "message"
        var options = NotificationPrefs.presentationOptions(forType: type)
        guard !options.isEmpty else { return [] }

        // Per-kind switches the master options don't cover. The server tags
        // these in `extra`, so they can be told apart without parsing text.
        let extra = info as? [String: Any] ?? [:]
        let kind = (extra["kind"] as? String) ?? ""
        if kind == "reaction", !NotificationExtras.reactionNotifications { return [] }
        if kind == "missed_call", !NotificationExtras.missedCallAlerts { return [] }
        // A group message carries a chatId for the group thread; a 1:1 push
        // does not, which is what distinguishes them here.
        let isGroup = (info["isGroup"] as? Bool) ?? (info["groupId"] != nil)
        if isGroup, !NotificationExtras.groupNotifications { return [] }

        // "Show unread count" governs the badge specifically — the master
        // "App icon badge" switch has already had its say inside
        // `presentationOptions`.
        if !NotificationExtras.showUnreadCount { options.remove(.badge) }

        // iOS ties vibration to the notification SOUND for third-party apps;
        // there is no separate haptic channel for a banner. With sound
        // suppressed we can still buzz ourselves while foregrounded, which is
        // the only part of "Vibrate" an app can actually honour.
        if NotificationExtras.vibrate, !options.contains(.sound) {
            await MainActor.run { Haptics.light() }
        }
        return options
    }

    // Tapping a notification — route to the sender's chat if we can.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let info = response.notification.request.content.userInfo
        if let sender = info["sender"] as? String, !sender.isEmpty {
            await MainActor.run { PushManager.shared.pendingChatToOpen = sender }
        }
    }
}

#if canImport(FirebaseMessaging)
extension AppDelegate: MessagingDelegate {
    // FCM token arrived (or rotated) — register it with our server.
    func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
        guard let fcmToken else { return }
        Task { @MainActor in PushManager.shared.updateToken(fcmToken) }
    }
}
#endif

@MainActor
final class PushManager: ObservableObject {
    static let shared = PushManager()

    /// A chat the user tapped a notification for, for the UI to consume.
    @Published var pendingChatToOpen: String?

    /// True once Firebase configured successfully (SDK present + plist).
    var isAvailable = false
    private var fcmToken: String?
    private var authToken: String?

    /// Call once the user is signed in. No-op unless Firebase is configured.
    /// Respects the in-app master switch: if notifications are turned off we
    /// don't register a token, so the server has nothing to push to.
    func onSignIn(token: String) {
        guard isAvailable else { return }
        authToken = token
        guard NotificationPrefs.allowNotifications else { return }
        requestAuthorizationAndRegister()
    }

    /// Master switch flipped in Settings. On → request auth & register this
    /// device's token; off → drop the token server-side so pushes stop.
    func setPushEnabled(_ enabled: Bool) {
        guard isAvailable else { return }
        if enabled {
            requestAuthorizationAndRegister()
        } else if let token = fcmToken, let auth = authToken {
            Task { await NetworkAPI.shared.unregisterFcmToken(token, authToken: auth) }
        }
    }

    /// Call on logout — drop this device's token from the server.
    func onSignOut() {
        let token = fcmToken
        let auth = authToken
        authToken = nil
        guard let token, let auth else { return }
        Task { await NetworkAPI.shared.unregisterFcmToken(token, authToken: auth) }
    }

    func updateToken(_ token: String) {
        fcmToken = token
        registerIfPossible()
    }

    private func requestAuthorizationAndRegister() {
        Task {
            let granted = (try? await UNUserNotificationCenter.current()
                .requestAuthorization(options: [.alert, .sound, .badge])) ?? false
            if granted {
                UIApplication.shared.registerForRemoteNotifications()
            }
            registerIfPossible()
        }
    }

    private func registerIfPossible() {
        guard let fcmToken, let authToken else { return }
        // Don't register while the master switch is off — keeps the "off means
        // the server can't reach this device" contract even if the FCM token
        // arrives after sign-in.
        guard NotificationPrefs.allowNotifications else { return }
        Task { await NetworkAPI.shared.registerFcmToken(fcmToken, authToken: authToken) }
    }
}
