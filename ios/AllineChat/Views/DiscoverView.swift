//
//  DiscoverView.swift
//  AllineChat
//
//  The Discover tab: public channels + groups anyone can join, from
//  GET /discover (the same directory the web Communities tab shows).
//  Joining goes through POST /groups/join with the space's invite code;
//  the same call also fetches the membership for opening a space you
//  already belong to (the server treats a repeat join as a no-op and
//  returns the group either way).
//

import SwiftUI

struct DiscoverView: View {
    @Environment(AppState.self) private var appState

    /// iPad split view: see `ChatsListView.splitSelection`. Discover has
    /// three different things a tap can open (a joined/joinable space, a
    /// mini app's info screen, a running mini app), so its detail selection
    /// is its own enum rather than the chat one.
    var splitSelection: Binding<DiscoverDetailSelection?>? = nil

    @State private var spaces: [DiscoverSpace] = []
    @State private var loading = true
    @State private var query = ""
    @State private var filter: SpaceFilter = .all
    @State private var openedGroup: GroupInfo?
    /// Space ids with an in-flight join/open call (drives per-row spinners).
    @State private var busy: Set<String> = []

    // Mini Apps rail.
    @State private var miniAppCatalog = MiniAppCatalog.shared
    @State private var miniAppDetail: MiniAppEntry?
    @State private var runningMiniApp: MiniAppPackage?

    enum SpaceFilter: String, CaseIterable, Identifiable {
        case all = "All", channels = "Channels", groups = "Groups"
        var id: String { rawValue }
    }

    private var filtered: [DiscoverSpace] {
        var out = spaces
        switch filter {
        case .all: break
        case .channels: out = out.filter { $0.isChannel }
        case .groups: out = out.filter { !$0.isChannel }
        }
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !q.isEmpty {
            out = out.filter {
                $0.name.lowercased().contains(q) || $0.description.lowercased().contains(q)
            }
        }
        return out
    }

    var body: some View {
        if splitSelection != nil {
            // iPad split view: content column only — see ChatsListView.
            listCore
        } else {
            NavigationStack {
                listCore
                    .navigationDestination(item: $openedGroup) { group in
                        ChatView(group: group)
                    }
                    .navigationDestination(item: $miniAppDetail) { entry in
                        MiniAppDetailScreen(
                            entry: entry,
                            installed: miniAppCatalog.isInstalled(entry.id),
                            onGet: {
                                miniAppCatalog.install(entry.id)
                                openMiniApp(entry)
                            },
                            onOpen: { openMiniApp(entry) }
                        )
                    }
                    // A real push, not a modal cover with a hand-drawn back
                    // button standing in for one — that's what actually gets
                    // the back chevron the system's own long-press-to-preview
                    // behavior.
                    .navigationDestination(item: $runningMiniApp) { pkg in
                        MiniAppScreen(pkg: pkg) { runningMiniApp = nil }
                            .environment(appState)
                    }
                    // See ChatsListView's matching hook.
                    .onChange(of: openedGroup) { _, new in
                        TabBarVisibility.shared.setChatOpen(new != nil, for: "discover")
                    }
            }
        }
    }

    @ViewBuilder
    private var listCore: some View {
        List {
            if !miniAppCatalog.available.isEmpty {
                Section {
                    MiniAppStoreRail(
                        entries: miniAppCatalog.available,
                        installed: miniAppCatalog.installed,
                        onOpen: { entry in openMiniApp(entry) },
                        onShow: { entry in selectMiniAppDetail(entry) },
                        onGet: { entry in
                            miniAppCatalog.install(entry.id)
                            openMiniApp(entry)
                        }
                    )
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                }
            }

            Section {
                Picker("Filter", selection: $filter) {
                    ForEach(SpaceFilter.allCases) { f in Text(f.rawValue).tag(f) }
                }
                .pickerStyle(.segmented)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 4, trailing: 20))
            }

            if loading && spaces.isEmpty {
                Section {
                    HStack { Spacer(); ProgressView(); Spacer() }
                        .listRowBackground(Color.clear)
                        .padding(.vertical, 40)
                }
            } else if filtered.isEmpty {
                Section {
                    ContentUnavailableView(
                        query.isEmpty ? "Nothing here yet" : "No matches",
                        systemImage: query.isEmpty ? "safari" : "magnifyingglass",
                        description: Text(query.isEmpty
                            ? "Public channels and groups will show up here."
                            : "Try a different search.")
                    )
                    .listRowBackground(Color.clear)
                }
            } else {
                Section {
                    ForEach(filtered) { space in spaceRow(space) }
                }
            }
        }
        .navigationTitle("Discover")
        .searchable(text: $query,
                    placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search channels & groups")
        .refreshable {
            await load()
            await miniAppCatalog.refresh()
        }
        .task {
            await load()
            await miniAppCatalog.refresh()
        }
    }

    private func openMiniApp(_ entry: MiniAppEntry) {
        Task {
            guard let pkg = await miniAppCatalog.loadPackage(for: entry) else { return }
            if let splitSelection { splitSelection.wrappedValue = .runningMiniApp(pkg) }
            else { runningMiniApp = pkg }
        }
    }

    private func selectMiniAppDetail(_ entry: MiniAppEntry) {
        if let splitSelection { splitSelection.wrappedValue = .miniAppDetail(entry) }
        else { miniAppDetail = entry }
    }

    // MARK: - Row

    @ViewBuilder
    private func spaceRow(_ space: DiscoverSpace) -> some View {
        HStack(spacing: 12) {
            AvatarView(name: space.name, avatarURL: space.avatar, size: 52)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(space.name)
                        .font(.system(size: 16, weight: .semibold))
                        .lineLimit(1)
                    kindBadge(space)
                }
                Text(memberLabel(space.memberCount))
                    .font(.system(size: 12.5))
                    .foregroundStyle(.secondary)
                if !space.description.isEmpty {
                    Text(space.description)
                        .font(.system(size: 12.5))
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }

            Spacer(minLength: 8)

            if busy.contains(space.id) {
                ProgressView().frame(width: 64)
            } else if space.joined {
                Button("Open") { open(space) }
                    .font(.system(size: 13, weight: .semibold))
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .controlSize(.small)
            } else {
                Button("Join") { join(space) }
                    .font(.system(size: 13, weight: .semibold))
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)
                    .controlSize(.small)
            }
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
        .onTapGesture {
            if space.joined { open(space) } else { join(space) }
        }
    }

    private func kindBadge(_ space: DiscoverSpace) -> some View {
        Text(space.isChannel ? "CHANNEL" : "GROUP")
            .font(.system(size: 9, weight: .heavy))
            .foregroundStyle(space.isChannel ? Color.purple : Color.blue)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(
                Capsule().fill((space.isChannel ? Color.purple : Color.blue).opacity(0.12))
            )
    }

    private func memberLabel(_ n: Int) -> String {
        switch n {
        case ..<1000: return "\(n) member\(n == 1 ? "" : "s")"
        case ..<1_000_000: return String(format: "%.1fK members", Double(n) / 1000)
        default: return String(format: "%.1fM members", Double(n) / 1_000_000)
        }
    }

    // MARK: - Data

    private func load() async {
        guard let token = appState.authToken else { return }
        let fresh = await NetworkAPI.shared.getDiscover(token: token)
        spaces = fresh
        loading = false
    }

    /// Join, then drop straight into the space. `POST /groups/join` is
    /// idempotent, so Open reuses it to fetch the member list too.
    private func join(_ space: DiscoverSpace) { enter(space, isJoin: true) }
    private func open(_ space: DiscoverSpace) { enter(space, isJoin: false) }

    private func enter(_ space: DiscoverSpace, isJoin: Bool) {
        guard let token = appState.authToken, let code = space.inviteCode else { return }
        guard !busy.contains(space.id) else { return }
        busy.insert(space.id)
        Task {
            defer { busy.remove(space.id) }
            guard let group = await NetworkAPI.shared.joinGroup(inviteCode: code, token: token) else { return }
            if isJoin {
                Haptics.success()
                if let idx = spaces.firstIndex(where: { $0.id == space.id }) {
                    spaces[idx].joined = true
                }
            }
            let info = GroupInfo(
                id: group.id,
                name: group.name.isEmpty ? space.name : group.name,
                members: group.participants,
                avatar: group.avatar ?? space.avatar,
                isChannel: space.isChannel,
                creator: group.creator,
                visibility: "public",
                inviteCode: code
            )
            if let splitSelection { splitSelection.wrappedValue = .group(info) }
            else { openedGroup = info }
        }
    }
}
