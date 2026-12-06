//
//  GroupInfoView.swift
//  AllineChat
//
//  iOS port of the Android group info page (UserInfoScreen.kt GroupInfoScreen):
//  photo + camera badge, name + edit, "N members · M Online", a live countdown
//  banner, quick actions (Mute/Search/Share/Leave), description, Media/Files/
//  Links, members (owner badge + add/remove), settings, and countdown events.
//

import SwiftUI
import PhotosUI

/// Lightweight decrypted-message shape passed in for Media/Files/Links + search.
struct GroupMediaMessage: Identifiable, Hashable {
    let id: String
    let sender: String
    let text: String
    let timestamp: String
}

// MARK: - Countdown helpers

enum Countdown {
    /// "D:HH:MM:SS" — days : hours : minutes : seconds.
    static func string(targetMs: Double, now: Date) -> String {
        let diff = max(0, targetMs / 1000 - now.timeIntervalSince1970)
        let total = Int(diff)
        let d = total / 86400, h = (total % 86400) / 3600, m = (total % 3600) / 60, s = total % 60
        return String(format: "%d:%02d:%02d:%02d", d, h, m, s)
    }
}

struct CountdownText: View {
    let targetMs: Double
    var font: Font = .system(size: 40, weight: .black, design: .rounded)
    var color: Color = .white
    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { ctx in
            Text(Countdown.string(targetMs: targetMs, now: ctx.date))
                .font(font)
                .foregroundStyle(color)
                .monospacedDigit()
        }
    }
}

// MARK: - Group info

struct GroupInfoView: View {
    let group: GroupInfo
    let messages: [GroupMediaMessage]
    var onSearch: () -> Void = {}
    var onLeft: () -> Void = {}   // called after a successful leave so the chat closes
    var onMuteChanged: (Bool) -> Void = { _ in }  // → ChatView posts a centered notice
    /// Every time `detail` changes here — rename, settings, banned keywords,
    /// anything — so ChatView's own copy (and, critically, the
    /// ChatViewModel's cached `bannedKeywords` that `send()` actually checks
    /// against) doesn't go stale the moment this popup closes. Without this,
    /// a keyword added here only took effect the NEXT time the chat happened
    /// to refetch group details, not on the very next send.
    var onDetailChanged: (GroupDetails) -> Void = { _ in }

    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var detail: GroupDetails?
    @State private var onlineCount = 0

    @State private var showRename = false
    @State private var showDescription = false
    @State private var showAddMembers = false
    @State private var showAddEvent = false
    @State private var showSettings = false
    @State private var showBannedKeywords = false
    @State private var showFullPhoto = false
    @State private var eventToDelete: GroupEvent?
    @State private var confirmLeave = false

    @State private var photoPicker: PhotosPickerItem?
    @State private var bannerPicker: PhotosPickerItem?
    @State private var bannerCrop: CropTarget?
    @State private var muted = false

    // Live (server-backed) values fall back to the passed-in group until fetched.
    private var name: String { detail?.name.nilIfBlank ?? group.name }
    private var avatar: String? { detail?.avatar ?? group.avatar }
    private var members: [String] { detail?.participants.nilIfEmpty ?? group.members }
    private var creator: String { detail?.creator ?? "" }
    private var adminOnly: Bool { detail?.adminOnly ?? false }
    private var events: [GroupEvent] { detail?.events ?? [] }
    private var bannerPhoto: String? { detail?.eventBanner }
    private var myName: String { appState.currentUser?.username ?? "" }
    private var isOwner: Bool { !creator.isEmpty && creator.caseInsensitiveCompare(myName) == .orderedSame }
    private var canEdit: Bool { !adminOnly || isOwner }

    /// A name you gave them beats their real profile name, which beats the
    /// bare @handle — same precedence `ChatView` uses for a message sender.
    private func memberDisplayName(_ username: String) -> String {
        ContactsService.shared.savedContact(forUsername: username)?.userChosenLabel
            ?? UserDirectory.shared.name(for: username)
            ?? username.capitalizedFirst
    }

    private var nextEvent: GroupEvent? {
        let now = Date().timeIntervalSince1970 * 1000
        return events.filter { ($0.targetMs ?? 0) > now }.min { ($0.targetMs ?? 0) < ($1.targetMs ?? 0) }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    header
                    quickActions
                    if let ev = nextEvent { countdownBanner(ev) }
                    descriptionCard
                    mediaCard
                    membersCard
                    settingsCard
                    countdownCard
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 16)
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // `Button(_:systemImage:)`, not a hand-built Button+Image: the
                // title/systemImage form builds a real `Label`-backed button
                // the system sizes and hit-tests itself (toolbars render it
                // icon-only; the title still feeds VoiceOver). A bare `Image`
                // label leaves SwiftUI hit-testing only the glyph's own tiny
                // bounds — tappable on the icon alone — and pinning a frame to
                // widen that fights the system's sizing of the Liquid Glass
                // chrome and makes the button vanish entirely.
                ToolbarItem(placement: .topBarLeading) {
                    Button("Close", systemImage: "xmark") { dismiss() }
                }
            }
            .task { await refresh() }
            .task { await loadPresence() }
            .onChange(of: detail) { _, newValue in
                if let newValue { onDetailChanged(newValue) }
            }
            .task(id: members) {
                guard let token = appState.authToken else { return }
                await UserDirectory.shared.resolveNames(for: members, token: token)
            }
            .onAppear { muted = MuteStore.isMuted(group.id) }
            // Photo + banner pickers.
            .onChange(of: photoPicker) { _, item in Task { await uploadPhoto(item, isBanner: false) } }
            // Banner photo: load → crop → upload, so the user picks which part
            // of the photo becomes the (strictly sized) banner.
            .onChange(of: bannerPicker) { _, item in Task { await loadBannerForCrop(item) } }
            .fullScreenCover(item: $bannerCrop) { target in
                ImageCropperView(image: target.image, aspect: target.aspect,
                                 onCancel: { bannerCrop = nil },
                                 onCrop: { img in bannerCrop = nil; Task { await uploadBanner(img) } })
            }
            // Rename / description.
            .alert("Rename group", isPresented: $showRename) { RenameAlert() }
            .sheet(isPresented: $showDescription) {
                EditTextSheet(title: "Description", initial: detail?.description ?? "", placeholder: "What's this group about?") { v in
                    Task { await applyUpdate(description: v) }
                }
            }
            .sheet(isPresented: $showAddMembers) {
                AddMembersSheet(existing: members) { picked in Task { await addMembers(picked) } }
            }
            .sheet(isPresented: $showAddEvent) {
                AddEventSheet { title, atMs in Task { await addEvent(title: title, atMs: atMs) } }
            }
            .sheet(isPresented: $showSettings) {
                GroupSettingsView(groupId: group.id, detail: $detail, isOwner: isOwner)
            }
            .sheet(isPresented: $showBannedKeywords) {
                BannedKeywordsView(groupId: group.id, detail: $detail, isOwner: isOwner)
            }
            .fullScreenCover(isPresented: $showFullPhoto) {
                FullPhotoView(name: name, avatar: avatar)
            }
            .confirmationDialog("Delete event?", isPresented: Binding(get: { eventToDelete != nil }, set: { if !$0 { eventToDelete = nil } })) {
                Button("Delete", role: .destructive) { if let e = eventToDelete { Task { await deleteEvent(e) } }; eventToDelete = nil }
                Button("Cancel", role: .cancel) { eventToDelete = nil }
            } message: { Text(eventToDelete.map { "\"\($0.title)\" will be removed for everyone." } ?? "") }
            .confirmationDialog("Leave group?", isPresented: $confirmLeave) {
                Button("Leave", role: .destructive) { Task { await leave() } }
                Button("Cancel", role: .cancel) {}
            } message: { Text("You'll stop receiving messages from this group.") }
        }
    }

    // MARK: Header

    private var header: some View {
        VStack(spacing: 6) {
            ZStack(alignment: .bottomTrailing) {
                Button { showFullPhoto = true } label: {
                    GroupAvatarView(name: name, avatarURL: avatar, size: 120)
                        .overlay(Circle().stroke(.white, lineWidth: 4))
                        .shadow(color: .black.opacity(0.1), radius: 6, y: 2)
                }
                .buttonStyle(.plain)
                if canEdit {
                    PhotosPicker(selection: $photoPicker, matching: .images) {
                        Image(systemName: "camera.fill")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(.blue)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(.white))
                            .shadow(color: .black.opacity(0.12), radius: 2)
                    }
                    .offset(x: -2, y: -2)
                }
            }

            HStack(spacing: 6) {
                Text(name).font(.system(size: 26, weight: .black, design: .rounded))
                if canEdit {
                    Button { showRename = true } label: {
                        Image(systemName: "pencil").font(.system(size: 16)).foregroundStyle(.secondary)
                    }.buttonStyle(.plain)
                }
            }

            HStack(spacing: 7) {
                Text("\(members.count) members").font(.system(size: 15, weight: .medium)).foregroundStyle(.secondary)
                Circle().fill(.secondary.opacity(0.5)).frame(width: 3.5, height: 3.5)
                Text("\(onlineCount) Online").font(.system(size: 15, weight: .semibold)).foregroundStyle(Color(red: 0.137, green: 0.788, blue: 0.396))
            }
        }
        .padding(.top, 8)
    }

    // MARK: Quick actions

    private var quickActions: some View {
        HStack(spacing: 10) {
            QuickActionTile(icon: "bell.slash.fill", label: "Mute", sub: muted ? "On" : "Off", tint: .blue) { toggleMute() }
            QuickActionTile(icon: "magnifyingglass", label: "Search", tint: .blue) { dismiss(); onSearch() }
            ShareLink(item: URL(string: "https://allinechat.com")!, message: Text("Join \"\(name)\" on Alline")) {
                QuickActionTileLabel(icon: "paperplane.fill", label: "Share", tint: .blue)
            }.buttonStyle(.plain)
            QuickActionTile(icon: "rectangle.portrait.and.arrow.right", label: "Leave", tint: .red) { confirmLeave = true }
        }
    }

    // MARK: Countdown banner

    private func countdownBanner(_ ev: GroupEvent) -> some View {
        // Strict height — the banner is a fixed-height card. The background
        // photo is laid in via `.background` (clipped to the card) so the
        // image's own dimensions never dictate the banner size. Mirrors the
        // Android banner, where the image is matchParentSize + crop.
        VStack(spacing: 6) {
            Text("until \(ev.title)").font(.system(size: 13, weight: .semibold)).foregroundStyle(.white.opacity(0.7)).lineLimit(1)
            if let ms = ev.targetMs { CountdownText(targetMs: ms) }
        }
        .padding(.vertical, 22)
        .frame(maxWidth: .infinity)
        .frame(height: 124)
        .background {
            if let banner = bannerPhoto, let url = AvatarView.resolve(banner) {
                ZStack {
                    Color.black
                    AsyncImage(url: url) { img in img.resizable().scaledToFill() } placeholder: { Color.black }
                    LinearGradient(colors: [.black.opacity(0.25), .black.opacity(0.55)], startPoint: .top, endPoint: .bottom)
                }
            } else {
                LinearGradient(colors: [Color(red: 0.05, green: 0.1, blue: 0.24), Color(red: 0.16, green: 0.30, blue: 0.66)],
                               startPoint: .topLeading, endPoint: .bottomTrailing)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
        .overlay(alignment: .topTrailing) {
            if canEdit {
                PhotosPicker(selection: $bannerPicker, matching: .images) {
                    Image(systemName: "camera.fill").font(.system(size: 13)).foregroundStyle(.white)
                        .frame(width: 30, height: 30).background(Circle().fill(.black.opacity(0.3)))
                }
                .padding(10)
            }
        }
    }

    // MARK: Description

    private var descriptionCard: some View {
        let desc = detail?.description ?? ""
        return HStack(alignment: .top) {
            Text(desc.isEmpty ? "Add a group description…" : desc)
                .font(.system(size: 15))
                .foregroundStyle(desc.isEmpty ? .secondary : .primary)
            Spacer()
            if canEdit {
                Button("Edit") { showDescription = true }.font(.system(size: 15, weight: .semibold))
            }
        }
        .padding(16)
        .background(cardBG)
    }

    // MARK: Media / Files / Links

    private var mediaCard: some View {
        VStack(spacing: 0) {
            NavigationLink { SharedContentView(kind: .media, messages: messages) } label: {
                InfoRow(color: .blue, icon: "photo.fill", title: "Media", value: "\(count(.media))")
            }.buttonStyle(.plain)
            Divider().padding(.leading, 60)
            NavigationLink { SharedContentView(kind: .files, messages: messages) } label: {
                InfoRow(color: .purple, icon: "doc.fill", title: "Files", value: "\(count(.files))")
            }.buttonStyle(.plain)
            Divider().padding(.leading, 60)
            NavigationLink { SharedContentView(kind: .links, messages: messages) } label: {
                InfoRow(color: .green, icon: "link", title: "Links", value: "\(count(.links))")
            }.buttonStyle(.plain)
        }
        .background(cardBG)
    }

    private func count(_ kind: SharedKind) -> Int { messages.filter { kind.matches($0.text) }.count }

    // MARK: Members

    private var membersCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("MEMBERS").font(.system(size: 12, weight: .semibold)).foregroundStyle(.secondary).kerning(0.6)
                Spacer()
                if canEdit {
                    Button { showAddMembers = true } label: {
                        HStack(spacing: 4) { Text("Add Members").font(.system(size: 14, weight: .semibold)); Image(systemName: "person.badge.plus") }
                    }.buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 4)

            VStack(spacing: 0) {
                let ordered = members.sorted { a, _ in a.caseInsensitiveCompare(myName) == .orderedSame }
                ForEach(Array(ordered.enumerated()), id: \.element) { idx, m in
                    HStack(spacing: 12) {
                        AvatarView(name: m, avatarURL: UserDirectory.shared.avatar(for: m), size: 44)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(m.caseInsensitiveCompare(myName) == .orderedSame ? "You" : memberDisplayName(m))
                                .font(.system(size: 16, weight: .semibold))
                            Text("@\(m.lowercased())").font(.system(size: 13)).foregroundStyle(.secondary)
                        }
                        Spacer()
                        if !creator.isEmpty && m.caseInsensitiveCompare(creator) == .orderedSame {
                            Text("Owner").font(.system(size: 12, weight: .semibold)).foregroundStyle(.purple)
                                .padding(.horizontal, 12).padding(.vertical, 5)
                                .background(Capsule().fill(Color.purple.opacity(0.14)))
                        } else if isOwner {
                            // Menu anchors the confirm to THIS row (appears next
                            // to the username) instead of a sheet at the screen edge.
                            Menu {
                                Button(role: .destructive) {
                                    Task { await removeMember(m) }
                                } label: {
                                    Label("Remove @\(m.lowercased())", systemImage: "person.fill.xmark")
                                }
                            } label: {
                                Image(systemName: "ellipsis").foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 14).padding(.vertical, 10)
                    if idx < ordered.count - 1 { Divider().padding(.leading, 70) }
                }
            }
            .background(cardBG)
        }
    }

    // MARK: Settings

    private var settingsCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("SETTINGS").font(.system(size: 12, weight: .semibold)).foregroundStyle(.secondary).kerning(0.6).padding(.horizontal, 4)
            VStack(spacing: 0) {
                Button { toggleMute() } label: {
                    InfoRow(color: .indigo, icon: "bell.fill", title: "Notifications", value: muted ? "Off" : "On")
                }.buttonStyle(.plain)
                Divider().padding(.leading, 60)
                Button { showSettings = true } label: {
                    InfoRow(color: .green, icon: "lock.shield.fill", title: "Permissions", value: adminOnly ? "Only Owner" : "All Members")
                }.buttonStyle(.plain)
                Divider().padding(.leading, 60)
                Button { showSettings = true } label: {
                    InfoRow(color: .orange, icon: "person.crop.circle.badge.plus", title: "Member Requests", value: (detail?.requireApproval ?? false) ? "On" : "Off")
                }.buttonStyle(.plain)
                Divider().padding(.leading, 60)
                Button { showBannedKeywords = true } label: {
                    InfoRow(color: .red, icon: "exclamationmark.bubble.fill", title: "Banned Keywords", value: "\(detail?.bannedKeywords.count ?? 0)")
                }.buttonStyle(.plain)
            }
            .background(cardBG)
        }
    }

    // MARK: Countdown events

    private var countdownCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("COUNTDOWN").font(.system(size: 12, weight: .semibold)).foregroundStyle(.secondary).kerning(0.6)
                Spacer()
                Button { showAddEvent = true } label: {
                    HStack(spacing: 4) { Text("Add Event").font(.system(size: 14, weight: .semibold)); Image(systemName: "plus") }
                }.buttonStyle(.plain)
            }
            .padding(.horizontal, 4)
            VStack(spacing: 0) {
                if events.isEmpty {
                    Text("No upcoming events — add one!").font(.system(size: 14)).foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity).padding(.vertical, 18)
                } else {
                    let sorted = events.sorted { ($0.targetMs ?? .infinity) < ($1.targetMs ?? .infinity) }
                    ForEach(Array(sorted.enumerated()), id: \.element.id) { idx, ev in
                        HStack(spacing: 12) {
                            Image(systemName: "sparkles").foregroundStyle(.white)
                                .frame(width: 32, height: 32).background(RoundedRectangle(cornerRadius: 9).fill(Color.orange))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(ev.title).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                                Text(eventDateString(ev)).font(.system(size: 12)).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if let ms = ev.targetMs {
                                CountdownText(targetMs: ms, font: .system(size: 14, weight: .bold, design: .rounded), color: .blue)
                            }
                            if isOwner || ev.createdBy.caseInsensitiveCompare(myName) == .orderedSame {
                                Button { eventToDelete = ev } label: { Image(systemName: "xmark").font(.system(size: 13)).foregroundStyle(.secondary) }
                                    .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 14).padding(.vertical, 11)
                        if idx < sorted.count - 1 { Divider().padding(.leading, 58) }
                    }
                }
            }
            .background(cardBG)
            .animation(.easeInOut(duration: 0.28), value: events)
        }
    }

    private func eventDateString(_ ev: GroupEvent) -> String {
        guard let ms = ev.targetMs else { return "" }
        let f = DateFormatter(); f.dateFormat = "MMM d, yyyy • HH:mm"
        return f.string(from: Date(timeIntervalSince1970: ms / 1000))
    }

    // MARK: Shared bits

    private var cardBG: some View {
        RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground))
    }

    @ViewBuilder private func RenameAlert() -> some View {
        TextField("Group name", text: Binding(get: { detail?.name ?? name }, set: { v in
            if var d = detail { d.name = v; detail = d }
        }))
        Button("Save") { Task { await applyUpdate(name: detail?.name ?? name) } }
        Button("Cancel", role: .cancel) {}
    }

    // MARK: Actions

    private func refresh() async {
        guard let token = appState.authToken else { return }
        if let d = await NetworkAPI.shared.getGroupDetails(groupId: group.id, token: token) {
            await MainActor.run { withAnimation { detail = d } }
        }
    }

    private func loadPresence() async {
        guard let token = appState.authToken else { return }
        var c = 0
        for m in (detail?.participants.nilIfEmpty ?? group.members) {
            if m.caseInsensitiveCompare(myName) == .orderedSame { c += 1; continue }
            if await NetworkAPI.shared.getPresence(username: m, token: token).online { c += 1 }
        }
        await MainActor.run { onlineCount = c }
    }

    private func toggleMute() {
        muted.toggle()
        MuteStore.setMuted(group.id, muted: muted)
        if let token = appState.authToken {
            let v = muted
            Task { _ = await NetworkAPI.shared.setChatMuted(chatId: group.id, muted: v, token: token) }
        }
        onMuteChanged(muted)
        Haptics.selection()
    }

    private func applyUpdate(name: String? = nil, description: String? = nil) async {
        guard let token = appState.authToken else { return }
        if let d = await NetworkAPI.shared.updateGroup(groupId: group.id, name: name, description: description, token: token) {
            await MainActor.run { detail = d }
        }
    }

    private func uploadPhoto(_ item: PhotosPickerItem?, isBanner: Bool) async {
        guard let item,
              let data = try? await item.loadTransferable(type: Data.self),
              let img = UIImage(data: data) else { return }
        await applyImage(img, isBanner: isBanner)
    }

    /// Load the picked banner image and hand it to the cropper.
    private func loadBannerForCrop(_ item: PhotosPickerItem?) async {
        guard let item,
              let data = try? await item.loadTransferable(type: Data.self),
              let img = UIImage(data: data) else { return }
        await MainActor.run { bannerCrop = CropTarget(image: img, aspect: 2.4) }
    }

    /// Upload the cropped banner image.
    private func uploadBanner(_ img: UIImage) async { await applyImage(img, isBanner: true) }

    private func applyImage(_ img: UIImage, isBanner: Bool) async {
        guard let token = appState.authToken,
              let url = await NetworkAPI.shared.uploadImage(img, token: token) else { return }
        let d = isBanner
            ? await NetworkAPI.shared.updateGroup(groupId: group.id, eventBanner: url, token: token)
            : await NetworkAPI.shared.updateGroup(groupId: group.id, avatar: url, token: token)
        if let d { await MainActor.run { detail = d } }
    }

    private func addMembers(_ picked: [String]) async {
        guard let token = appState.authToken, !picked.isEmpty else { return }
        if let d = await NetworkAPI.shared.addGroupMembers(groupId: group.id, members: picked, token: token) {
            await MainActor.run { detail = d }
        }
    }

    private func removeMember(_ m: String) async {
        guard let token = appState.authToken else { return }
        if let d = await NetworkAPI.shared.removeGroupMember(groupId: group.id, member: m, token: token) {
            await MainActor.run { withAnimation { detail = d } }
        }
    }

    private func addEvent(title: String, atMs: String) async {
        guard let token = appState.authToken else { return }
        if let d = await NetworkAPI.shared.addGroupEvent(groupId: group.id, title: title, at: atMs, token: token) {
            await MainActor.run { withAnimation { detail = d } }
        }
    }

    private func deleteEvent(_ ev: GroupEvent) async {
        guard let token = appState.authToken else { return }
        if let d = await NetworkAPI.shared.removeGroupEvent(groupId: group.id, eventId: ev.id, token: token) {
            await MainActor.run { withAnimation { detail = d } }
        }
    }

    private func leave() async {
        guard let token = appState.authToken else { return }
        MuteStore.setMuted(group.id, muted: false)
        let ok = await NetworkAPI.shared.leaveGroup(groupId: group.id, token: token)
        if ok { await MainActor.run { dismiss(); onLeft() } }
    }
}

// MARK: - Small reusable pieces

private struct InfoRow: View {
    let color: Color; let icon: String; let title: String; var value: String? = nil
    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon).font(.system(size: 16)).foregroundStyle(.white)
                .frame(width: 32, height: 32).background(RoundedRectangle(cornerRadius: 9).fill(color))
            Text(title).font(.system(size: 16, weight: .medium)).foregroundStyle(.primary)
            Spacer()
            if let value { Text(value).font(.system(size: 14)).foregroundStyle(.secondary) }
            Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 14).padding(.vertical, 12)
        .contentShape(Rectangle())
    }
}

private struct QuickActionTileLabel: View {
    let icon: String; let label: String; var sub: String? = nil; let tint: Color
    var body: some View {
        VStack(spacing: 5) {
            Image(systemName: icon).font(.system(size: 22)).foregroundStyle(tint)
            Text(label).font(.system(size: 13, weight: .semibold))
            Text(sub ?? " ").font(.system(size: 11)).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 13)
        .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
    }
}

private struct QuickActionTile: View {
    let icon: String; let label: String; var sub: String? = nil; let tint: Color; let action: () -> Void
    var body: some View {
        Button(action: action) { QuickActionTileLabel(icon: icon, label: label, sub: sub, tint: tint) }
            .buttonStyle(.plain)
    }
}

// MARK: - Full-screen photo

private struct FullPhotoView: View {
    let name: String; let avatar: String?
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let url = AvatarView.resolve(avatar) {
                AsyncImage(url: url) { img in img.resizable().scaledToFit() } placeholder: { ProgressView().tint(.white) }
            } else {
                GroupAvatarView(name: name, avatarURL: nil, size: 220)
            }
        }
        .onTapGesture { dismiss() }
    }
}

// MARK: - Edit-text sheet (description)

struct EditTextSheet: View {
    let title: String
    @State var text: String
    let placeholder: String
    let onSave: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    init(title: String, initial: String, placeholder: String, onSave: @escaping (String) -> Void) {
        self.title = title; self._text = State(initialValue: initial); self.placeholder = placeholder; self.onSave = onSave
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(placeholder, text: $text, axis: .vertical).lineLimit(3...8)
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) { Button("Save") { onSave(text.trimmingCharacters(in: .whitespacesAndNewlines)); dismiss() }.fontWeight(.semibold) }
            }
        }.presentationDetents([.medium])
    }
}

private extension String {
    var nilIfBlank: String? { trimmingCharacters(in: .whitespaces).isEmpty ? nil : self }
    var capitalizedFirst: String { isEmpty ? self : prefix(1).uppercased() + dropFirst() }
}
private extension Array where Element == String {
    var nilIfEmpty: [String]? { isEmpty ? nil : self }
}
