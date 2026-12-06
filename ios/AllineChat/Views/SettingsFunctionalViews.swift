//
//  SettingsFunctionalViews.swift
//  AllineChat
//
//  The settings destinations that talk to the real backend (or real device
//  state), pushed from SettingsDetailView's nav rows:
//
//    • ActiveSessionsView   — GET /sessions + revoke + remote screen-block
//    • BlockedContactsView  — GET /blocked + /block + /unblock
//    • ChangePasswordView   — POST /me/password (evicts other sessions)
//    • ManageDevicesView    — GET /devices/me + approve/revoke (password)
//    • QuietHoursScheduleView — the schedule NotificationPrefs enforces
//    • AutoLockPickerView   — App Lock re-lock delay
//    • StorageSettingsView  — live cache size + clear
//

import SwiftUI
import UIKit

// MARK: - Active Sessions

struct ActiveSessionsView: View {
    @Environment(AppState.self) private var appState

    @State private var sessions: [SessionInfo] = []
    @State private var loading = true
    @State private var blockTarget: SessionInfo?
    @State private var showRevokeAll = false
    @State private var revokeAllPassword = ""
    @State private var errorText: String?

    var body: some View {
        List {
            if loading && sessions.isEmpty {
                Section { HStack { Spacer(); ProgressView(); Spacer() }.listRowBackground(Color.clear) }
            }
            Section {
                ForEach(sessions) { s in sessionRow(s) }
            } footer: {
                Text("Every device signed in to your account. Signing one out takes effect on that device immediately.")
            }
            if sessions.count > 1 {
                Section {
                    Button(role: .destructive) {
                        revokeAllPassword = ""
                        showRevokeAll = true
                    } label: {
                        HStack { Spacer(); Text("Sign out all other devices"); Spacer() }
                    }
                }
            }
        }
        .navigationTitle("Active Sessions")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refresh() }
        // Keep the Displaying/Background/Offline pills live while on screen.
        .task {
            while !Task.isCancelled {
                await refresh()
                try? await Task.sleep(for: .seconds(4))
            }
        }
        .sheet(item: $blockTarget) { s in
            SessionBlockSheet(session: s)
                .presentationDetents([.medium])
        }
        .alert("Sign out all other devices?", isPresented: $showRevokeAll) {
            SecureField("Account password", text: $revokeAllPassword)
            Button("Sign Out", role: .destructive) { revokeAll() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Everyone except this device is signed out instantly.")
        }
        .alert("Sessions", isPresented: .init(get: { errorText != nil },
                                              set: { if !$0 { errorText = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorText ?? "") }
    }

    @ViewBuilder
    private func sessionRow(_ s: SessionInfo) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Text(s.deviceLabel).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                if s.isMain { tag("MAIN", .orange) }
                if s.current { tag("THIS DEVICE", .blue) }
                Spacer()
                statusPill(s.status)
            }
            if !s.location.isEmpty {
                Text(s.location).font(.system(size: 12.5)).foregroundStyle(.secondary)
            }
            Text("Last active \(relative(s.lastSeenAt))")
                .font(.system(size: 12)).foregroundStyle(.tertiary)

            HStack(spacing: 10) {
                if !s.current && !s.deviceId.isEmpty {
                    Button("Block screen") { blockTarget = s }
                        .font(.system(size: 13, weight: .semibold))
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .controlSize(.small)
                }
                Button(s.current ? "Sign out this device" : "Sign out", role: .destructive) {
                    revoke(s)
                }
                .font(.system(size: 13, weight: .semibold))
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .controlSize(.small)
            }
            .padding(.top, 2)
        }
        .padding(.vertical, 4)
    }

    private func tag(_ text: String, _ color: Color) -> some View {
        Text(text)
            .font(.system(size: 9, weight: .heavy))
            .foregroundStyle(color)
            .padding(.horizontal, 5).padding(.vertical, 2)
            .background(Capsule().fill(color.opacity(0.14)))
    }

    private func statusPill(_ status: String) -> some View {
        let (label, color): (String, Color) = {
            switch status {
            case "displaying": return ("Displaying", .green)
            case "background": return ("Background", .orange)
            default: return ("Offline", .gray)
            }
        }()
        return HStack(spacing: 4) {
            Circle().fill(color).frame(width: 7, height: 7)
            Text(label).font(.system(size: 11, weight: .semibold)).foregroundStyle(color)
        }
        .padding(.horizontal, 8).padding(.vertical, 3)
        .background(Capsule().fill(color.opacity(0.12)))
    }

    private func relative(_ ms: Double) -> String {
        guard ms > 0 else { return "—" }
        let date = Date(timeIntervalSince1970: ms / 1000)
        let f = RelativeDateTimeFormatter()
        f.unitsStyle = .short
        return f.localizedString(for: date, relativeTo: Date())
    }

    private func refresh() async {
        guard let token = appState.authToken else { return }
        let fresh = await NetworkAPI.shared.getSessions(token: token)
        if !fresh.isEmpty { sessions = fresh }
        loading = false
    }

    private func revoke(_ s: SessionInfo) {
        guard let token = appState.authToken else { return }
        let isCurrent = s.current
        Task {
            let ok = await NetworkAPI.shared.revokeSession(tokenId: s.tokenId, token: token)
            if ok {
                if isCurrent {
                    // We just killed our own session — mirror remote sign-out.
                    NotificationCenter.default.post(name: .allineSignedOut, object: nil)
                } else {
                    Haptics.success()
                    sessions.removeAll { $0.tokenId == s.tokenId }
                }
            } else {
                errorText = "Couldn't sign that session out."
            }
        }
    }

    private func revokeAll() {
        guard let token = appState.authToken else { return }
        let password = revokeAllPassword
        Task {
            let ok = await NetworkAPI.shared.revokeAllSessions(password: password, token: token)
            if ok {
                Haptics.success()
                await refresh()
            } else {
                errorText = "Wrong password."
            }
        }
    }
}

/// Duration picker + (non-main) password → emits device:block over the socket.
private struct SessionBlockSheet: View {
    let session: SessionInfo
    @Environment(\.dismiss) private var dismiss

    @State private var minutes = 30
    @State private var password = ""
    @State private var sending = false
    @State private var error: String?

    /// The main device is capped at 1 h server-side; others go up to 24 h.
    private var durations: [(String, Int)] {
        session.isMain
            ? [("15 min", 15), ("30 min", 30), ("1 hour", 60)]
            : [("15 min", 15), ("30 min", 30), ("1 hour", 60), ("8 hours", 480), ("24 hours", 1440)]
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Duration", selection: $minutes) {
                        ForEach(durations, id: \.1) { d in Text(d.0).tag(d.1) }
                    }
                } header: {
                    Text("Block \(session.deviceLabel)")
                } footer: {
                    Text("The device's screen locks the moment you confirm and stays locked until the timer ends or someone unblocks it with the account password.")
                }
                if !session.isMain {
                    Section {
                        SecureField("Account password", text: $password)
                    } footer: {
                        Text("Blocking another device requires your account password.")
                    }
                }
                if let error {
                    Section { Text(error).foregroundStyle(.red) }
                }
                Section {
                    Button {
                        submit()
                    } label: {
                        HStack {
                            Spacer()
                            if sending { ProgressView() } else { Text("Block screen").fontWeight(.semibold) }
                            Spacer()
                        }
                    }
                    .disabled(sending || (!session.isMain && password.isEmpty))
                }
            }
            .navigationTitle("Block screen")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
    }

    private func submit() {
        sending = true
        error = nil
        SocketClient.shared.blockDevice(
            targetDeviceId: session.deviceId,
            minutes: minutes,
            password: session.isMain ? nil : password,
            byLabel: UIDevice.current.name
        ) { ok, message in
            sending = false
            if ok {
                Haptics.success()
                dismiss()
            } else {
                error = message ?? "Couldn't block the device."
            }
        }
    }
}

// MARK: - Blocked contacts

struct BlockedContactsView: View {
    @Environment(AppState.self) private var appState

    @State private var blocked: [String] = []
    @State private var loading = true
    @State private var newName = ""
    @State private var working = false

    var body: some View {
        List {
            Section {
                HStack {
                    TextField("Username to block", text: $newName)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button("Block") { block() }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .controlSize(.small)
                        .disabled(newName.trimmingCharacters(in: .whitespaces).isEmpty || working)
                }
            } footer: {
                Text("Blocked people can't message or call you, and they stop seeing your presence.")
            }
            Section {
                if loading && blocked.isEmpty {
                    HStack { Spacer(); ProgressView(); Spacer() }.listRowBackground(Color.clear)
                } else if blocked.isEmpty {
                    Text("No blocked contacts").foregroundStyle(.secondary)
                } else {
                    ForEach(blocked, id: \.self) { name in
                        HStack(spacing: 12) {
                            AvatarView(name: name, size: 36)
                            Text(name)
                            Spacer()
                            Button("Unblock") { unblock(name) }
                                .font(.system(size: 13, weight: .semibold))
                                .buttonStyle(.bordered)
                                .buttonBorderShape(.capsule)
                                .controlSize(.small)
                        }
                    }
                }
            }
        }
        .navigationTitle("Blocked Contacts")
        .navigationBarTitleDisplayMode(.inline)
        .task { await refresh() }
        .refreshable { await refresh() }
    }

    private func refresh() async {
        guard let token = appState.authToken else { return }
        blocked = await NetworkAPI.shared.getBlockedUsers(token: token)
        loading = false
    }

    private func block() {
        let name = newName.trimmingCharacters(in: .whitespaces).lowercased()
        guard !name.isEmpty, let token = appState.authToken else { return }
        working = true
        Task {
            let ok = await NetworkAPI.shared.setUserBlocked(name, blocked: true, token: token)
            if ok {
                newName = ""
                Haptics.light()
                await refresh()
            }
            working = false
        }
    }

    private func unblock(_ name: String) {
        guard let token = appState.authToken else { return }
        Task {
            if await NetworkAPI.shared.setUserBlocked(name, blocked: false, token: token) {
                Haptics.light()
                blocked.removeAll { $0 == name }
            }
        }
    }
}

// MARK: - Change password

struct ChangePasswordView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var current = ""
    @State private var newPass = ""
    @State private var confirm = ""
    @State private var working = false
    @State private var error: String?
    @State private var done = false

    private var valid: Bool {
        !current.isEmpty && newPass.count >= 8 && newPass == confirm
    }

    var body: some View {
        Form {
            Section("CURRENT") {
                SecureField("Current password", text: $current)
            }
            Section {
                SecureField("New password", text: $newPass)
                SecureField("Repeat new password", text: $confirm)
            } header: {
                Text("NEW")
            } footer: {
                if !newPass.isEmpty && newPass.count < 8 {
                    Text("At least 8 characters.").foregroundStyle(.red)
                } else if !confirm.isEmpty && confirm != newPass {
                    Text("Passwords don't match.").foregroundStyle(.red)
                } else {
                    Text("Changing your password signs out every other device.")
                }
            }
            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
            Section {
                Button {
                    submit()
                } label: {
                    HStack { Spacer(); if working { ProgressView() } else { Text("Change Password").fontWeight(.semibold) }; Spacer() }
                }
                .disabled(!valid || working)
            }
        }
        .navigationTitle("Change Password")
        .navigationBarTitleDisplayMode(.inline)
        .alert("Password changed", isPresented: $done) {
            Button("OK") { dismiss() }
        } message: {
            Text("All other devices were signed out.")
        }
    }

    private func submit() {
        guard let token = appState.authToken else { return }
        working = true
        error = nil
        Task {
            let err = await NetworkAPI.shared.changePassword(current: current, new: newPass, token: token)
            working = false
            if let err {
                error = err
            } else {
                Haptics.success()
                done = true
            }
        }
    }
}

// MARK: - Manage devices (E2E device trust)

struct ManageDevicesView: View {
    @Environment(AppState.self) private var appState

    @State private var devices: [MyDevice] = []
    @State private var loading = true
    /// Pending password prompt: (device, approve?).
    @State private var action: (device: MyDevice, approve: Bool)?
    @State private var password = ""
    @State private var errorText: String?

    private var showPrompt: Binding<Bool> {
        .init(get: { action != nil }, set: { if !$0 { action = nil } })
    }

    var body: some View {
        List {
            Section {
                ForEach(devices) { d in deviceRow(d) }
            } footer: {
                Text("Devices that can read your end-to-end encrypted chats. New devices stay pending until you approve them from a trusted one.")
            }
        }
        .navigationTitle("Devices")
        .navigationBarTitleDisplayMode(.inline)
        .task { await refresh() }
        .refreshable { await refresh() }
        .alert(action?.approve == true ? "Approve device?" : "Remove device?", isPresented: showPrompt) {
            SecureField("Account password", text: $password)
            Button(action?.approve == true ? "Approve" : "Remove",
                   role: action?.approve == true ? nil : .destructive) { confirm() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(action?.approve == true
                 ? "This device will be able to read your chats."
                 : "The device is signed out and loses access to your chats immediately.")
        }
        .alert("Devices", isPresented: .init(get: { errorText != nil },
                                             set: { if !$0 { errorText = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorText ?? "") }
    }

    @ViewBuilder
    private func deviceRow(_ d: MyDevice) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 8) {
                Image(systemName: icon(d.label))
                    .foregroundStyle(.secondary)
                    .frame(width: 22)
                Text(d.label).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                if d.isThisDevice {
                    Text("THIS DEVICE")
                        .font(.system(size: 9, weight: .heavy))
                        .foregroundStyle(.blue)
                        .padding(.horizontal, 5).padding(.vertical, 2)
                        .background(Capsule().fill(Color.blue.opacity(0.14)))
                }
                Spacer()
                statusBadge(d.status)
            }
            if !d.fingerprint.isEmpty {
                Text("Fingerprint \(d.fingerprint)")
                    .font(.system(size: 12, design: .monospaced))
                    .foregroundStyle(.secondary)
            }
            if d.addedAt > 0 {
                Text("Added \(Date(timeIntervalSince1970: d.addedAt / 1000).formatted(date: .abbreviated, time: .omitted))")
                    .font(.system(size: 12)).foregroundStyle(.tertiary)
            }
            HStack(spacing: 10) {
                if d.status == "pending" {
                    Button("Approve") { password = ""; action = (d, true) }
                        .font(.system(size: 13, weight: .semibold))
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .controlSize(.small)
                }
                // The server's /approve endpoint already handles revoked →
                // trusted (it's the same "unrevoke" flow, just password-
                // gated instead of fingerprint-gated) — this button was
                // just never wired up on the client, leaving a revoked
                // device with no way back short of a fresh reinstall.
                if d.status == "revoked" {
                    Button("Unrevoke") { password = ""; action = (d, true) }
                        .font(.system(size: 13, weight: .semibold))
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .controlSize(.small)
                }
                if d.status != "revoked" && !d.isThisDevice {
                    Button("Remove", role: .destructive) { password = ""; action = (d, false) }
                        .font(.system(size: 13, weight: .semibold))
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .controlSize(.small)
                }
            }
            .padding(.top, 2)
        }
        .padding(.vertical, 4)
    }

    private func icon(_ label: String) -> String {
        let l = label.lowercased()
        if l.contains("iphone") { return "iphone" }
        if l.contains("windows") || l.contains("desktop") || l.contains("mac") { return "desktopcomputer" }
        if l.contains("web") { return "globe" }
        return "iphone.gen3"
    }

    private func statusBadge(_ status: String) -> some View {
        let (label, color): (String, Color) = {
            switch status {
            case "trusted": return ("Trusted", .green)
            case "pending": return ("Pending", .orange)
            default: return ("Revoked", .red)
            }
        }()
        return Text(label)
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 8).padding(.vertical, 3)
            .background(Capsule().fill(color.opacity(0.12)))
    }

    private func refresh() async {
        guard let token = appState.authToken else { return }
        let fresh = await NetworkAPI.shared.getMyDevices(token: token)
        if !fresh.isEmpty { devices = fresh }
        loading = false
    }

    private func confirm() {
        guard let (device, approve) = action, let token = appState.authToken else { return }
        let pass = password
        Task {
            let err = await NetworkAPI.shared.deviceAction(
                deviceId: device.deviceId, approve: approve, password: pass, token: token)
            if let err {
                errorText = err
            } else {
                Haptics.success()
                await refresh()
            }
        }
    }
}

// MARK: - Quiet hours schedule

struct QuietHoursScheduleView: View {
    @AppStorage("set.notifications.quietStart") private var start = 22
    @AppStorage("set.notifications.quietEnd") private var end = 7

    var body: some View {
        Form {
            Section {
                Picker("From", selection: $start) {
                    ForEach(0..<24, id: \.self) { h in Text(hourLabel(h)).tag(h) }
                }
                Picker("Until", selection: $end) {
                    ForEach(0..<24, id: \.self) { h in Text(hourLabel(h)).tag(h) }
                }
            } footer: {
                Text("While Quiet hours is on, notifications are silenced from \(hourLabel(start)) to \(hourLabel(end)).")
            }
        }
        .navigationTitle("Quiet Hours")
        .navigationBarTitleDisplayMode(.inline)
    }
}

func hourLabel(_ h: Int) -> String {
    var comps = DateComponents(); comps.hour = h
    let date = Calendar.current.date(from: comps) ?? Date()
    return date.formatted(date: .omitted, time: .shortened)
}

// MARK: - Auto-lock delay

struct AutoLockPickerView: View {
    @AppStorage("applock.autolockMinutes") private var minutes = 1

    private let options: [(String, Int)] = [
        ("Immediately", 0), ("After 1 minute", 1), ("After 5 minutes", 5),
        ("After 15 minutes", 15), ("After 1 hour", 60),
    ]

    var body: some View {
        Form {
            Section {
                ForEach(options, id: \.1) { opt in
                    Button {
                        minutes = opt.1
                        Haptics.selection()
                    } label: {
                        HStack {
                            Text(opt.0).foregroundStyle(.primary)
                            Spacer()
                            if minutes == opt.1 { Image(systemName: "checkmark").fontWeight(.semibold) }
                        }
                    }
                }
            } footer: {
                Text("How long the app can stay in the background before it locks again.")
            }
        }
        .navigationTitle("Auto-Lock")
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Live "Auto-lock" row for the Privacy/Security pages.
struct AutoLockNavRow: View {
    @AppStorage("applock.autolockMinutes") private var minutes = 1
    var body: some View {
        NavigationLink { AutoLockPickerView() } label: {
            LabeledContent("Auto-lock") { Text(label) }
        }
    }
    private var label: String {
        switch minutes {
        case 0: return "Immediately"
        case 60: return "After 1 hour"
        default: return "After \(minutes) min"
        }
    }
}

/// Live "Quiet hours schedule" row for the Notifications page.
struct QuietHoursNavRow: View {
    @AppStorage("set.notifications.quietStart") private var start = 22
    @AppStorage("set.notifications.quietEnd") private var end = 7
    var body: some View {
        NavigationLink { QuietHoursScheduleView() } label: {
            LabeledContent("Quiet hours schedule") {
                Text("\(hourLabel(start)) – \(hourLabel(end))")
            }
        }
    }
}

// MARK: - Data & Storage (live)

struct StorageSettingsView: View {
    @State private var cacheBytes: Int64 = 0
    @State private var tmpBytes: Int64 = 0
    @State private var clearing = false

    var body: some View {
        Form {
            Section("STORAGE") {
                LabeledContent("Media & network cache") { Text(fmt(cacheBytes)).foregroundStyle(.secondary) }
                LabeledContent("Temporary files") { Text(fmt(tmpBytes)).foregroundStyle(.secondary) }
                Button {
                    clear()
                } label: {
                    HStack { Text("Clear Cache"); Spacer(); if clearing { ProgressView() } }
                }
                .disabled(clearing || cacheBytes + tmpBytes == 0)
            }
            Section {
                Text("Messages aren't stored here — clearing the cache only removes downloaded media, which re-downloads when needed.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Data & Storage")
        .navigationBarTitleDisplayMode(.inline)
        .task { measure() }
    }

    private func fmt(_ bytes: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }

    private func measure() {
        let fm = FileManager.default
        var cache: Int64 = Int64(URLCache.shared.currentDiskUsage)
        if let dir = fm.urls(for: .cachesDirectory, in: .userDomainMask).first {
            cache = max(cache, directorySize(dir))
        }
        cacheBytes = cache
        tmpBytes = directorySize(fm.temporaryDirectory)
    }

    private func directorySize(_ url: URL) -> Int64 {
        let fm = FileManager.default
        guard let e = fm.enumerator(at: url, includingPropertiesForKeys: [.fileSizeKey],
                                    options: [.skipsHiddenFiles]) else { return 0 }
        var total: Int64 = 0
        for case let f as URL in e {
            total += Int64((try? f.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0)
        }
        return total
    }

    private func clear() {
        clearing = true
        Task {
            await Self.wipeCaches()
            clearing = false
            Haptics.success()
            measure()
        }
    }

    private static func wipeCaches() async {
        await Task.detached(priority: .utility) {
            URLCache.shared.removeAllCachedResponses()
            let fm = FileManager.default
            if let items = try? fm.contentsOfDirectory(at: fm.temporaryDirectory,
                                                       includingPropertiesForKeys: nil) {
                for item in items { try? fm.removeItem(at: item) }
            }
            if let caches = fm.urls(for: .cachesDirectory, in: .userDomainMask).first,
               let items = try? fm.contentsOfDirectory(at: caches, includingPropertiesForKeys: nil) {
                for item in items { try? fm.removeItem(at: item) }
            }
        }.value
    }
}
