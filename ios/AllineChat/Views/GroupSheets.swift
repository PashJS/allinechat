//
//  GroupSheets.swift
//  AllineChat
//
//  Sheets used by GroupInfoView: add a countdown event (native graphical
//  date+time picker), add members, and group settings (permissions / member
//  requests). All owner-gated where the server requires it.
//

import SwiftUI

// MARK: - Add event

struct AddEventSheet: View {
    /// (title, epoch-millis string)
    let onAdd: (String, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var date = Calendar.current.date(byAdding: .day, value: 1, to: Date()) ?? Date()

    var body: some View {
        NavigationStack {
            Form {
                Section("Event") {
                    TextField("Event name", text: $title)
                        .textInputAutocapitalization(.words)
                }
                Section("When") {
                    DatePicker("Date & time", selection: $date, in: Date()..., displayedComponents: [.date, .hourAndMinute])
                        .datePickerStyle(.graphical)
                }
            }
            .navigationTitle("New Event")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Add") {
                        let ms = String(Int(date.timeIntervalSince1970 * 1000))
                        onAdd(title.trimmingCharacters(in: .whitespacesAndNewlines), ms)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

// MARK: - Add members

struct AddMembersSheet: View {
    let existing: [String]
    let onAdd: ([String]) -> Void
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var directory: [User] = []
    @State private var query = ""
    @State private var selected: Set<String> = []

    private var existingLc: Set<String> { Set(existing.map { $0.lowercased() }) }
    private var visible: [User] {
        let pool = directory.filter { !existingLc.contains($0.username.lowercased()) }
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return q.isEmpty ? pool : pool.filter { $0.username.lowercased().contains(q) }
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(visible) { u in
                    Button {
                        let k = u.username.lowercased()
                        if selected.contains(k) { selected.remove(k) } else { selected.insert(k) }
                        Haptics.selection()
                    } label: {
                        HStack(spacing: 12) {
                            AvatarView(name: u.username, size: 40)
                            Text("@\(u.username)").font(.system(.body, design: .rounded, weight: .semibold))
                            Spacer()
                            Image(systemName: selected.contains(u.username.lowercased()) ? "checkmark.circle.fill" : "circle")
                                .font(.system(size: 22))
                                .foregroundStyle(selected.contains(u.username.lowercased()) ? Color.blue : Color.secondary.opacity(0.5))
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .searchable(text: $query, prompt: "Search by @username")
            .navigationTitle("Add Members")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(selected.isEmpty ? "Add" : "Add (\(selected.count))") {
                        let names = directory.filter { selected.contains($0.username.lowercased()) }.map { $0.username }
                        onAdd(names)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(selected.isEmpty)
                }
            }
            .task {
                guard let token = appState.authToken else { return }
                let me = appState.currentUser?.id ?? ""
                directory = (await NetworkAPI.shared.getUsers(token: token)).filter { $0.id != me }
            }
        }
    }
}

// MARK: - Group settings

struct GroupSettingsView: View {
    let groupId: String
    @Binding var detail: GroupDetails?
    let isOwner: Bool
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var adminOnly = false
    @State private var requireApproval = false

    var body: some View {
        NavigationStack {
            Form {
                Section(footer: Text("Controls who can rename the group, change the photo, edit the description, and add members.")) {
                    Picker("Who can edit", selection: $adminOnly) {
                        Text("All Members").tag(false)
                        Text("Only Owner").tag(true)
                    }
                    .disabled(!isOwner)
                    .onChange(of: adminOnly) { _, v in save(adminOnly: v) }
                }
                Section(footer: Text("New members must be approved before they can join.")) {
                    Toggle("Require approval to join", isOn: $requireApproval)
                        .disabled(!isOwner)
                        .onChange(of: requireApproval) { _, v in save(requireApproval: v) }
                }
                if !isOwner {
                    Section { Text("Only the owner can change these settings.").font(.footnote).foregroundStyle(.secondary) }
                }
            }
            .navigationTitle("Group Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
            .onAppear {
                adminOnly = detail?.adminOnly ?? false
                requireApproval = detail?.requireApproval ?? false
            }
        }
    }

    private func save(adminOnly a: Bool? = nil, requireApproval r: Bool? = nil) {
        guard isOwner, let token = appState.authToken else { return }
        Task {
            if let d = await NetworkAPI.shared.setGroupSettings(
                groupId: groupId, adminOnly: a, requireApproval: r, token: token
            ) {
                await MainActor.run { detail = d }
            }
        }
    }
}

// MARK: - Banned keywords

/// Its own small popup rather than a section buried in Group Settings — the
/// dedicated entry point GroupInfoView links to. A message containing any of
/// these words is blocked from sending in this group; enforced on the
/// sender's device, since group messages are end-to-end encrypted and the
/// server never reads them (see ChatViewModel.bannedKeywordHit).
struct BannedKeywordsView: View {
    let groupId: String
    @Binding var detail: GroupDetails?
    let isOwner: Bool
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var keywords: [String] = []
    @State private var showAdd = false
    @State private var newKeyword = ""
    @State private var saveFailed = false

    var body: some View {
        NavigationStack {
            List { keywordSection }
                .navigationTitle("Banned Keywords")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { toolbarContent }
                .onAppear { keywords = detail?.bannedKeywords ?? [] }
                .alert("Add Banned Keyword", isPresented: $showAdd) {
                    TextField("Word or phrase", text: $newKeyword)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button("Add", action: addKeyword)
                    Button("Cancel", role: .cancel) {}
                }
                .alert("Couldn't Save", isPresented: $saveFailed) {
                    Button("OK", role: .cancel) {}
                } message: {
                    Text("The word list couldn't be updated. Check your connection and try again.")
                }
        }
        .presentationSizing(.form)
        .presentationCornerRadius(28)
    }

    /// Split out of `body` — a `let` + ternary buried inside a `Section`'s
    /// `if`/`else` branches, all feeding a long modifier chain in one
    /// expression, was too much for the type checker to solve in one pass
    /// (it failed with an internal diagnostic-generation crash, not a real
    /// error). Smaller, separately-typed pieces fix it.
    @ViewBuilder
    private var keywordSection: some View {
        Section(footer: Text("Messages containing any of these words are blocked from sending in this group.")) {
            if keywords.isEmpty {
                Text("No banned keywords.").foregroundStyle(.secondary)
            } else {
                ForEach(keywords, id: \.self) { word in
                    Text(word)
                }
                .onDelete(perform: deleteAction)
            }
        }
    }

    private var deleteAction: ((IndexSet) -> Void)? {
        // Not a ternary — a bare method reference on one side of `?:`,
        // converting to an optional closure type, is what the compiler
        // choked on ("failed to produce diagnostic", i.e. an internal
        // crash, not a real type error). An explicit if/return avoids
        // whatever inference path that expression form was hitting.
        if isOwner { return removeKeywords }
        return nil
    }

    /// Pulled out of `body` as its own explicitly-typed `some ToolbarContent`
    /// property — inlining two `ToolbarItem`s directly in `.toolbar { }`'s
    /// closure trips the compiler into "ambiguous use of toolbar(content:)"
    /// (it can't decide between the `ViewBuilder` and `ToolbarContentBuilder`
    /// overloads of `.toolbar` from the closure body alone). Handing it an
    /// already-typed value sidesteps that entirely.
    ///
    /// `Button(_:systemImage:)` — NOT a hand-built `Button { } label: { Image }`.
    /// The title/systemImage form builds a real `Label`-backed button that the
    /// system sizes and hit-tests itself (toolbars render it icon-only, and
    /// the title still feeds VoiceOver). A bare `Image` as the label instead
    /// leaves SwiftUI hit-testing only the glyph's own tiny rendered bounds —
    /// which is why these were tappable only on the icon itself — and pinning
    /// an explicit frame to fix that just fights the system's sizing of the
    /// Liquid Glass chrome and makes the button vanish outright.
    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("Close", systemImage: "xmark") { dismiss() }
        }
        ToolbarItem(placement: .topBarTrailing) {
            Button("Add", systemImage: "plus") {
                guard isOwner else { return }
                newKeyword = ""
                showAdd = true
            }
        }
    }

    private func addKeyword() {
        let w = newKeyword.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !w.isEmpty, !keywords.contains(w) else { return }
        Task { await apply(keywords + [w]) }
    }

    private func removeKeywords(at offsets: IndexSet) {
        var updated = keywords
        updated.remove(atOffsets: offsets)
        Task { await apply(updated) }
    }

    /// The visible list only ever reflects what the server actually
    /// confirmed — not an optimistic local edit — so a failed save can never
    /// look like it worked (a word sitting in this list with no matching
    /// server-side record is exactly how "sent it anyway" bugs like this
    /// happen: the on-device enforcement check reads from `ChatViewModel`'s
    /// copy, which only ever updates from `detail`, which only ever updates
    /// from a CONFIRMED server response).
    private func apply(_ updated: [String]) async {
        guard isOwner, let token = appState.authToken else { return }
        if let d = await NetworkAPI.shared.setGroupSettings(groupId: groupId, bannedKeywords: updated, token: token) {
            await MainActor.run {
                detail = d
                keywords = d.bannedKeywords
            }
        } else {
            await MainActor.run { saveFailed = true }
        }
    }
}
