//
//  HomeView.swift
//  AllineChat
//
//  Floating Liquid Glass tab bar (iOS 26 native) wiring up the
//  functional tabs we now have: Chats, Contacts, Settings, Profile.
//
//  iPad (and any regular-width scene — a full-screen iPad, or a wide
//  enough Split View/Stage Manager window) gets `iPadHomeView` instead: a
//  `NavigationSplitView` sidebar/content/detail layout mirroring the web
//  app's rail + list + main-pane structure, built from native iPadOS
//  components. `horizontalSizeClass` (not device idiom) is what gates it,
//  so a narrowed iPad multitasking window correctly falls back to the same
//  tab bar the iPhone uses instead of squeezing a three-column layout into
//  a phone-width space.
//

import SwiftUI

struct HomeView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @ObservedObject private var callManager = CallManager.shared
    @ObservedObject private var groupCall = GroupCallManager.shared
    @State private var selection: HomeTab = .chats
    @AppStorage(AccentColor.storageKey) private var accent: AccentColor = .blue

    var body: some View {
        if horizontalSizeClass == .regular {
            iPadHomeView()
        } else {
            compactBody
        }
    }

    private var compactBody: some View {
        TabView(selection: $selection) {
            ChatsListView()
                .tabItem {
                    Label("Chats", systemImage: "bubble.left.and.bubble.right.fill")
                }
                .tag(HomeTab.chats)

            ContactsView()
                .tabItem {
                    Label("Contacts", systemImage: "person.2.fill")
                }
                .tag(HomeTab.contacts)

            DiscoverView()
                .tabItem {
                    Label("Discover", systemImage: "safari.fill")
                }
                .tag(HomeTab.discover)

            SettingsRootView()
                .tabItem {
                    Label("Settings", systemImage: "gearshape.fill")
                }
                .tag(HomeTab.settings)

            YouTab()
                .tabItem {
                    Label("You", systemImage: "person.crop.circle.fill")
                }
                .tag(HomeTab.profile)
        }
        // iOS 26 floating tab bar — system handles the glass material,
        // refraction, dynamic-island spacing, and minimize-on-scroll.
        .tabBarMinimizeBehavior(.onScrollDown)
        // NOTE: tab-bar visibility is NOT set here. `.toolbar(_:for:.tabBar)`
        // propagates up to the TabView via a preference key from whatever
        // content is actually on screen — applying it to the TabView
        // container itself doesn't participate in that mechanism, so a
        // condition set here never actually toggled anything. It's read from
        // TabBarVisibility.shared on ChatView instead (see ChatView.swift),
        // which IS the documented application site.
        .tint(accent.color)
        .task {
            // Open the live socket as soon as the user lands on Home.
            // ChatsListView's polling still works without the socket,
            // but a connected socket is what gives real-time delivery.
            if let user = appState.currentUser, let token = appState.authToken {
                SocketClient.shared.connect(
                    userId: user.id,
                    username: user.username,
                    token: token
                )
                // Wire up calling: identify ourselves as the signaling
                // `sender` and start receiving call events.
                CallManager.shared.currentUsername = user.username
                GroupCallManager.shared.currentUsername = user.username
                CallManager.shared.attach()

                // Publish this device's E2E key so peers can encrypt to us
                // (pending until approved from another trusted device).
                await CryptoSession.shared.registerDevice(appState: appState)

                // Ask for push permission + register our FCM token so the
                // server can notify us of messages/calls while backgrounded.
                PushManager.shared.onSignIn(token: token)
            }
        }
        // The in-call surface — shown while ringing out or connected.
        // (CallKit renders the native incoming/outgoing UI on its own.)
        .fullScreenCover(isPresented: callActiveBinding) {
            CallView()
        }
        // Multi-party (group) call surface — incoming prompt + the mesh grid.
        .fullScreenCover(isPresented: groupCallBinding) {
            GroupCallView()
        }
    }

    private var callActiveBinding: Binding<Bool> {
        Binding(
            get: { callManager.phase == .outgoing || callManager.phase == .active },
            set: { _ in }
        )
    }

    private var groupCallBinding: Binding<Bool> {
        Binding(
            get: { groupCall.isActive || groupCall.isRinging },
            set: { _ in }
        )
    }
}

enum HomeTab: Hashable { case chats, contacts, discover, settings, profile }

/// Whether the floating tab bar should be hidden.
///
/// Deliberately NOT driven by ChatView's own `.toolbar(.hidden, for: .tabBar)`
/// lifecycle, and not by ChatView's onAppear/onDisappear either — TabView
/// keeps every tab's NavigationStack mounted even when it isn't the active
/// tab, so a pushed view's own lifecycle hooks don't reliably fire on a tab
/// switch (a chat opened from Contacts stayed "appeared" once you switched to
/// another tab, so its onDisappear never ran and the tab bar never came
/// back). Each tab that can push a chat reports its own open/closed state
/// under its own key instead; the bar is hidden as long as ANY tab has one
/// open, which also means tab A finishing doesn't reveal the bar over tab
/// B's still-open chat.
@MainActor
@Observable
final class TabBarVisibility {
    static let shared = TabBarVisibility()
    private var openReasons: Set<String> = []
    var hidden: Bool { !openReasons.isEmpty }

    func setChatOpen(_ isOpen: Bool, for tab: String) {
        if isOpen { openReasons.insert(tab) } else { openReasons.remove(tab) }
    }

    private init() {}
}

// MARK: - Settings → see SettingsScreens.swift (SettingsRootView, Android parity)

// MARK: - Profile

private struct ProfileTab: View {
    @Environment(AppState.self) private var appState

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    profileHeader

                    VStack(spacing: 0) {
                        ProfileRow(systemImage: "person.text.rectangle.fill",
                                   title: "Username",
                                   value: appState.currentUser.map { "@\($0.username)" } ?? "—")
                        Divider().padding(.leading, 56)
                        ProfileRow(systemImage: "envelope.fill",
                                   title: "Email",
                                   value: appState.currentUser?.email ?? "—")
                    }
                    .padding(.vertical, 6)
                    .background(
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .fill(Color(uiColor: .secondarySystemGroupedBackground))
                    )
                    .padding(.horizontal, 20)

                    Spacer(minLength: 60)
                }
                .padding(.top, 16)
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("Profile")
        }
    }

    private var profileHeader: some View {
        VStack(spacing: 14) {
            let initial = appState.currentUser?.username.prefix(1).uppercased() ?? "?"
            ZStack {
                Circle()
                    .fill(LinearGradient(
                        colors: [.blue, .purple],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ))
                Text(initial)
                    .font(.system(size: 44, weight: .heavy, design: .rounded))
                    .foregroundStyle(.white)
            }
            .frame(width: 96, height: 96)
            .shadow(color: .blue.opacity(0.25), radius: 16, x: 0, y: 6)

            Text("@\(appState.currentUser?.username ?? "user")")
                .font(.system(.title3, design: .rounded, weight: .semibold))
        }
        .padding(.bottom, 8)
    }
}

// MARK: - Reusable bits

private struct ProfileRow: View {
    let systemImage: String
    let title: String
    let value: String

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: systemImage)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(.blue)
                .frame(width: 28)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(.subheadline, design: .rounded))
                    .foregroundStyle(.secondary)
                Text(value)
                    .font(.system(.body, design: .rounded, weight: .medium))
                    .foregroundStyle(.primary)
            }
            Spacer()
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 12)
    }
}

extension Bundle {
    var shortVersion: String {
        (object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? "—"
    }
}

#Preview {
    HomeView()
        .environment({
            let s = AppState()
            s.session = .signedIn(
                User(id: "1", username: "pavel", email: "p@x.com"),
                token: "demo"
            )
            return s
        }())
}
