//
//  SettingsBoundViews.swift
//  AllineChat
//
//  Screens that back the Privacy / Security / Devices routes with real state
//  (SettingsScreens.swift's data-driven form dispatches to these instead of
//  drawing an inert row): the audience picker for the four server-side
//  visibility prefs, a Security checkup summary, and the Devices page with
//  QR sign-in + the multi-account switcher.
//

import SwiftUI

// MARK: - Audience picker (Last Seen / Profile Photo / About / Read Receipts)

struct AudiencePickerView: View {
    let field: PrivacySettings.AudienceField
    @Environment(AppState.self) private var appState
    @State private var privacy = PrivacySettings.shared
    @State private var saving = false

    var body: some View {
        Form {
            Section {
                ForEach(PrivacySettings.audiences, id: \.self) { option in
                    Button {
                        choose(option)
                    } label: {
                        HStack {
                            Text(option).foregroundStyle(.primary)
                            Spacer()
                            if privacy.audience(for: field) == option {
                                Image(systemName: "checkmark").fontWeight(.semibold)
                            }
                        }
                    }
                }
            } footer: {
                Text("This is enforced by the server — Alline never sends what you've hidden in the first place, so a peer running a different client can't see around it.")
            }
        }
        .navigationTitle(field.rawValue)
        .navigationBarTitleDisplayMode(.inline)
        .overlay { if saving { ProgressView() } }
    }

    private func choose(_ option: String) {
        guard !saving else { return }
        Haptics.selection()
        saving = true
        Task {
            let ok = await privacy.chooseAudience(field, value: option, appState: appState)
            saving = false
            if !ok { privacy.saveFailed = true }
        }
    }
}

// MARK: - Security checkup

struct SecurityCheckupView: View {
    @State private var security = SecuritySettings.shared
    @State private var privacy = PrivacySettings.shared

    private var items: [(String, Bool, String)] {
        [
            ("App Lock", AppLockManager.shared.enabled, "Require Face ID or a passcode to open Alline"),
            ("Maximum encryption", security.maxEncryption, "An extra cipher layer over end-to-end encryption"),
            ("Key change alerts", privacy.keyChangeAlerts, "Warns you when a contact's encryption keys change"),
            ("Login alerts", NotificationPrefs.allowNotifications, "Notified of new sign-ins on your account"),
        ]
    }

    private var score: Int { items.filter(\.1).count }

    var body: some View {
        Form {
            Section {
                HStack {
                    Spacer()
                    VStack(spacing: 4) {
                        Text("\(score)/\(items.count)")
                            .font(.system(size: 34, weight: .heavy, design: .rounded))
                        Text(score == items.count ? "Fully protected" : "Some protections are off")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                }
                .padding(.vertical, 8)
                .listRowBackground(Color.clear)
            }
            Section("PROTECTIONS") {
                ForEach(items, id: \.0) { item in
                    HStack {
                        Image(systemName: item.1 ? "checkmark.circle.fill" : "exclamationmark.circle.fill")
                            .foregroundStyle(item.1 ? .green : .orange)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.0)
                            Text(item.2).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .navigationTitle("Security Checkup")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Devices (real screen: this device, linked devices, QR sign-in, multi-account)

struct DevicesSettingsView: View {
    @State private var showQRScanner = false
    @State private var showAccountSwitcher = false

    var body: some View {
        Form {
            Section("THIS DEVICE") {
                LabeledContent("Status", value: "Trusted")
                LabeledContent("Encryption", value: "End-to-end")
            }
            Section {
                NavigationLink { ManageDevicesView() } label: {
                    Label("Manage devices", systemImage: "laptopcomputer.and.iphone")
                }
            } header: {
                Text("LINKED DEVICES")
            } footer: {
                Text("Approve or remove devices that can read your chats.")
            }
            Section {
                Button {
                    showQRScanner = true
                } label: {
                    Label("Scan QR to Sign In Another Device", systemImage: "qrcode.viewfinder")
                }
            } header: {
                Text("QR SIGN-IN")
            } footer: {
                Text("Scan the code shown on a browser or another device to sign it in as you — no password typed there.")
            }
            Section {
                Button {
                    showAccountSwitcher = true
                } label: {
                    Label("Switch Account", systemImage: "person.2.circle")
                }
            } header: {
                Text("THIS PHONE")
            } footer: {
                Text("Keep up to \(MultiAccountStore.maxAccounts) Alline accounts signed in and switch between them instantly.")
            }
        }
        .navigationTitle("Devices")
        .navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(isPresented: $showQRScanner) { QRLinkScannerView() }
        .sheet(isPresented: $showAccountSwitcher) { AccountSwitcherView() }
    }
}
