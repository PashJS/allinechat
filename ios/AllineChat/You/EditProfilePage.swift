//
//  EditProfilePage.swift
//  AllineChat
//
//  Pushed from the You tab's Edit button. Cancel top-left, Done top-right,
//  the profile picture with a photo button under it, then the editable
//  fields: display name, username, phone number, birthday.
//
//  Every write here is `requireDeviceProof` server-side, so each save signs a
//  fresh challenge — see NetworkAPI.postProven.
//

import SwiftUI
import PhotosUI

struct EditProfilePage: View {
    let me: MeProfile?
    let fallbackUsername: String
    /// Called after a successful save so the tab can refresh.
    let onSaved: () -> Void

    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @State private var profile = MyProfileState.shared

    @State private var displayName = ""
    @State private var username = ""
    @State private var phone = ""
    @State private var birthday: Date = .now
    @State private var hasBirthday = false

    @State private var pickerItem: PhotosPickerItem?
    @State private var showPicker = false
    @State private var localAvatar: UIImage?
    @State private var uploadingAvatar = false
    @State private var saving = false
    @State private var error: String?

    private var avatarURL: String? { profile.avatarOr(me?.avatar) }

    var body: some View {
        NavigationStack {
            Form {
                photoSection

                Section("PROFILE") {
                    LabeledField(label: "Display name", text: $displayName,
                                 placeholder: fallbackUsername)
                    LabeledField(label: "Username", text: $username,
                                 placeholder: fallbackUsername, prefix: "@",
                                 autocapitalization: .never)
                }

                Section("CONTACT") {
                    LabeledField(label: "Phone number", text: $phone,
                                 placeholder: "Not set", keyboard: .phonePad)
                }

                Section {
                    if hasBirthday {
                        DatePicker("Birthday", selection: $birthday, in: ...Date(),
                                   displayedComponents: .date)
                        Button("Remove birthday", role: .destructive) {
                            hasBirthday = false
                        }
                    } else {
                        Button {
                            // Default to a plausible year rather than today,
                            // which is nobody's birthday.
                            birthday = Calendar.current.date(byAdding: .year, value: -20, to: .now) ?? .now
                            hasBirthday = true
                        } label: {
                            Label("Add birthday", systemImage: "gift")
                        }
                    }
                } header: {
                    Text("BIRTHDAY")
                } footer: {
                    Text("Your birthday is stored on this device only — it never leaves your phone.")
                }
            }
            .navigationTitle("Edit Profile")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if saving {
                        ProgressView()
                    } else {
                        Button("Done") { Task { await save() } }
                            .fontWeight(.semibold)
                    }
                }
            }
            .photosPicker(isPresented: $showPicker, selection: $pickerItem,
                          matching: .images, photoLibrary: .shared())
            .onChange(of: pickerItem) { _, item in
                guard let item else { return }
                Task { await uploadAvatar(item) }
            }
            .alert("Couldn't save", isPresented: Binding(
                get: { error != nil }, set: { if !$0 { error = nil } }
            )) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(error ?? "")
            }
            .onAppear(perform: seed)
        }
    }

    // MARK: photo

    private var photoSection: some View {
        Section {
            VStack(spacing: 12) {
                ZStack {
                    if let localAvatar {
                        Image(uiImage: localAvatar)
                            .resizable().scaledToFill()
                    } else if let url = AvatarView.resolve(avatarURL) {
                        CachedAsyncImage(url: url, maxPixel: 400) { phase in
                            if case .success(let image) = phase {
                                image.resizable().scaledToFill()
                            } else {
                                avatarFallback
                            }
                        }
                    } else {
                        avatarFallback
                    }
                    if uploadingAvatar {
                        Color.black.opacity(0.4)
                        ProgressView().tint(.white)
                    }
                }
                .frame(width: 104, height: 104)
                .clipShape(Circle())

                Button {
                    showPicker = true
                } label: {
                    Label(avatarURL == nil ? "Add Photo" : "Change Photo",
                          systemImage: "camera.fill")
                        .font(.system(size: 15, weight: .semibold, design: .rounded))
                }
                .buttonStyle(.plain)
                .foregroundStyle(Color.accentColor)
                .disabled(uploadingAvatar)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
            .listRowBackground(Color.clear)
        }
    }

    private var avatarFallback: some View {
        ZStack {
            LinearGradient(colors: [.blue, .purple],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            Text((displayName.isEmpty ? fallbackUsername : displayName).prefix(1).uppercased())
                .font(.system(size: 40, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
        }
    }

    // MARK: data

    private func seed() {
        displayName = me?.name ?? profile.nameOr("")
        username = me?.username ?? fallbackUsername
        phone = me?.phoneNumber ?? ""
        if let existing = BirthdayStore.date {
            birthday = existing
            hasBirthday = true
        }
    }

    private func uploadAvatar(_ item: PhotosPickerItem) async {
        defer { pickerItem = nil }
        guard let token = appState.authToken,
              let data = try? await item.loadTransferable(type: Data.self) else { return }
        uploadingAvatar = true
        defer { uploadingAvatar = false }

        // Downsample before upload, same as the chat composer.
        let encodeTask = Task.detached(priority: .userInitiated) {
            ImageDownsampler.jpegForUpload(data: data, maxPixel: 1024, quality: 0.9)
        }
        guard let encoded = await encodeTask.value else { return }

        localAvatar = UIImage(data: encoded.data)
        guard let hosted = await NetworkAPI.shared.uploadImageData(
            encoded.data, mimeType: "image/jpeg", token: token
        ) else {
            error = "The photo couldn't be uploaded."
            localAvatar = nil
            return
        }
        guard await NetworkAPI.shared.updateProfile(avatar: hosted, token: token) else {
            error = "The server rejected the photo change. This device may need approving from your main device."
            localAvatar = nil
            return
        }
        // Everything that draws "my photo" reads MyProfileState, so they all
        // change over at once instead of keeping the old face until relaunch.
        profile.set(avatar: hosted)
        ImageMemoryCache.shared.removeAll()
    }

    private func save() async {
        guard let token = appState.authToken else { return }
        saving = true
        defer { saving = false }

        let name = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        let handle = username.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let number = phone.trimmingCharacters(in: .whitespacesAndNewlines)

        var failures: [String] = []

        if name != (me?.name ?? ""), !name.isEmpty {
            if await NetworkAPI.shared.updateDisplayName(name, token: token) {
                profile.set(name: name)
            } else {
                failures.append("display name")
            }
        }
        if handle != (me?.username ?? fallbackUsername).lowercased(), !handle.isEmpty {
            if !(await NetworkAPI.shared.updateUsername(handle, token: token)) {
                failures.append("username")
            }
        }
        if number != (me?.phoneNumber ?? "") {
            if !(await NetworkAPI.shared.updatePhone(number, token: token)) {
                failures.append("phone number")
            }
        }

        // Local-only, always succeeds.
        if hasBirthday { BirthdayStore.set(birthday) } else { BirthdayStore.dob = nil }

        if failures.isEmpty {
            Haptics.success()
            onSaved()
            dismiss()
        } else {
            error = "Couldn't update your \(failures.joined(separator: ", ")). "
                  + "Name and username changes are rate-limited, and every change needs this device to be approved."
        }
    }
}

// MARK: - Field row

private struct LabeledField: View {
    let label: String
    @Binding var text: String
    var placeholder: String = ""
    var prefix: String? = nil
    var keyboard: UIKeyboardType = .default
    var autocapitalization: TextInputAutocapitalization = .sentences

    var body: some View {
        HStack {
            Text(label)
                .foregroundStyle(.primary)
            Spacer()
            if let prefix {
                Text(prefix).foregroundStyle(.secondary)
            }
            TextField(placeholder, text: $text)
                .multilineTextAlignment(.trailing)
                .keyboardType(keyboard)
                .textInputAutocapitalization(autocapitalization)
                .autocorrectionDisabled(prefix != nil)
        }
    }
}
