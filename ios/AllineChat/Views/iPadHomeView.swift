//
//  iPadHomeView.swift
//  AllineChat
//
//  iPad layout — same five sections as the iPhone tab bar and the web
//  app's rail (Chats, Contacts, Discover, Settings, You), but built from
//  genuine iPadOS components instead of a hand-drawn tab bar or a copy of
//  the web's own chrome: a real `NavigationSplitView` with a native
//  `.sidebar`-styled `List` for section selection, exactly like
//  Mail/Notes/Settings on iPad.
//
//  The web app's own layout is three panes wide — a narrow icon rail, a
//  list (chats/contacts/communities/settings/you), and a main pane that
//  either shows the open chat or an empty state — which is what this
//  mirrors: sidebar = rail, content = that section's list, detail = the
//  open chat / mini app / empty state. Settings and You don't have a
//  separate list on the web either (their own content sits directly in
//  the list pane with no independent detail), so they're shown in the
//  CONTENT column here too, unmodified, with detail left on the empty
//  state — exactly matching the web's behavior for those two sections.
//

import SwiftUI

/// Chats and Contacts both just open a 1:1/group chat, so they share one
/// detail-selection type for the iPad split view (see `ChatsListView` and
/// `ContactsView`'s `splitSelection`).
enum ChatDetailSelection: Identifiable {
    case chat(ChatPreview)
    case group(GroupInfo)

    var id: String {
        switch self {
        case .chat(let c): return "chat-\(c.id)"
        case .group(let g): return "group-\(g.id)"
        }
    }
}

/// Discover can open three different things, so it gets its own detail
/// selection rather than sharing `ChatDetailSelection`.
enum DiscoverDetailSelection: Identifiable {
    case group(GroupInfo)
    case miniAppDetail(MiniAppEntry)
    case runningMiniApp(MiniAppPackage)

    var id: String {
        switch self {
        case .group(let g): return "group-\(g.id)"
        case .miniAppDetail(let e): return "detail-\(e.id)"
        case .runningMiniApp(let p): return "running-\(p.id)"
        }
    }
}

struct iPadHomeView: View {
    @Environment(AppState.self) private var appState
    @ObservedObject private var callManager = CallManager.shared
    @ObservedObject private var groupCall = GroupCallManager.shared
    @AppStorage(AccentColor.storageKey) private var accent: AccentColor = .blue

    @State private var railSelection: HomeTab? = .chats
    @State private var columnVisibility: NavigationSplitViewVisibility = .all

    // One selection per section that actually has a list→detail
    // relationship. Kept separate (rather than a single enum) so switching
    // sections doesn't clobber what was open in another one.
    @State private var chatsSelection: ChatDetailSelection?
    @State private var contactsSelection: ChatDetailSelection?
    @State private var discoverSelection: DiscoverDetailSelection?

    var body: some View {
        NavigationSplitView(columnVisibility: $columnVisibility) {
            sidebar
        } content: {
            // Forces a clean teardown/remount on every rail switch. Without
            // this, a section left with an active push inside its own
            // NavigationStack (e.g. drilled into a Settings sub-page) could
            // leave the content column stuck on stale state after switching
            // away and back — SwiftUI's identity for the switch's cases
            // isn't reliably enough to guarantee that on its own inside a
            // NavigationSplitView. A fresh identity per selection guarantees
            // whatever the previous section pushed doesn't survive the
            // switch and block the next section from rendering.
            content
                .id(railSelection)
        } detail: {
            detail
        }
        .navigationSplitViewStyle(.balanced)
        .tint(accent.color)
        .task {
            if let user = appState.currentUser, let token = appState.authToken {
                SocketClient.shared.connect(userId: user.id, username: user.username, token: token)
                CallManager.shared.currentUsername = user.username
                GroupCallManager.shared.currentUsername = user.username
                CallManager.shared.attach()
                await CryptoSession.shared.registerDevice(appState: appState)
                PushManager.shared.onSignIn(token: token)
            }
        }
        .fullScreenCover(isPresented: callActiveBinding) { CallView() }
        .fullScreenCover(isPresented: groupCallBinding) { GroupCallView() }
    }

    // MARK: - Sidebar (native iPadOS sidebar list, not a custom rail)

    private var sidebar: some View {
        List(selection: $railSelection) {
            Label("Chats", systemImage: "bubble.left.and.bubble.right.fill")
                .tag(HomeTab.chats)
            Label("Contacts", systemImage: "person.2.fill")
                .tag(HomeTab.contacts)
            Label("Discover", systemImage: "safari.fill")
                .tag(HomeTab.discover)
            Label("Settings", systemImage: "gearshape.fill")
                .tag(HomeTab.settings)
            Label("You", systemImage: "person.crop.circle.fill")
                .tag(HomeTab.profile)
        }
        .listStyle(.sidebar)
        .navigationTitle("Alline")
    }

    // MARK: - Content (the list for whichever section is selected)

    @ViewBuilder
    private var content: some View {
        switch railSelection {
        case .chats:
            ChatsListView(splitSelection: $chatsSelection)
        case .contacts:
            ContactsView(splitSelection: $contactsSelection)
        case .discover:
            DiscoverView(splitSelection: $discoverSelection)
        case .settings:
            // No separate list on the web either — Settings' own content IS
            // the list pane, and it keeps its own internal drill-down.
            SettingsRootView()
        case .profile:
            // Same story: You is a single profile, not a list + detail.
            // The other four sections get the sidebar toggle for free from
            // their own visible NavigationStack bar — You hides its bar
            // (the custom photo header stands in for it) and that
            // automatic placement never actually shows up here even with
            // the bar forced visible, so it needs a real, explicit one.
            YouTab(sidebarToggle: {
                withAnimation(.snappy) {
                    columnVisibility = columnVisibility == .all ? .doubleColumn : .all
                }
            })
        case nil:
            ContentUnavailableView("Select a section", systemImage: "sidebar.left")
        }
    }

    // MARK: - Detail (the open chat / mini app, or the empty state)

    @ViewBuilder
    private var detail: some View {
        switch railSelection {
        case .chats:
            chatDetail(chatsSelection)
        case .contacts:
            chatDetail(contactsSelection)
        case .discover:
            discoverDetail
        default:
            // Settings and You don't have a detail pane on the web either —
            // it just shows the same empty state permanently.
            emptyDetail
        }
    }

    @ViewBuilder
    private func chatDetail(_ selection: ChatDetailSelection?) -> some View {
        switch selection {
        case .chat(let chat):
            ChatView(
                peer: chat.name,
                chatId: chat.id,
                peerAvatar: chat.avatar,
                peerStatus: chat.status,
                // A secret chat's `pending` means "waiting on the secret-chat
                // answer", not "message request" — see ChatsListView, which
                // makes the same distinction for the iPhone push.
                initialPending: !chat.secret && chat.status == "pending",
                iSentRequest: chat.iSentRequest,
                isSecret: chat.secret,
                secretRequestFrom: chat.secretRequestFrom,
                initialDisappearingTtlMs: chat.disappearingTtlMs
            )
            // Fresh per selection so switching chats doesn't carry over
            // scroll position / draft text from the previous one.
            .id(chat.id)
        case .group(let group):
            ChatView(group: group)
                .id(group.id)
        case nil:
            emptyDetail
        }
    }

    @ViewBuilder
    private var discoverDetail: some View {
        switch discoverSelection {
        case .group(let group):
            ChatView(group: group).id(group.id)
        case .miniAppDetail(let entry):
            MiniAppDetailScreen(
                entry: entry,
                installed: MiniAppCatalog.shared.isInstalled(entry.id),
                onGet: {
                    MiniAppCatalog.shared.install(entry.id)
                    Task {
                        guard let pkg = await MiniAppCatalog.shared.loadPackage(for: entry) else { return }
                        discoverSelection = .runningMiniApp(pkg)
                    }
                },
                onOpen: {
                    Task {
                        guard let pkg = await MiniAppCatalog.shared.loadPackage(for: entry) else { return }
                        discoverSelection = .runningMiniApp(pkg)
                    }
                }
            )
            .id(entry.id)
        case .runningMiniApp(let pkg):
            MiniAppScreen(pkg: pkg) { discoverSelection = nil }
                .environment(appState)
                .id(pkg.id)
        case nil:
            emptyDetail
        }
    }

    private var emptyDetail: some View {
        ContentUnavailableView {
            Label("No chat selected", systemImage: "bubble.left.and.bubble.right")
        } description: {
            Text("Choose a conversation from the left to start messaging.")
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
