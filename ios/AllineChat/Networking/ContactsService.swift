//
//  ContactsService.swift
//  AllineChat
//
//  Two concerns in one place:
//
//    1) Locally-saved Alline contacts (stored in UserDefaults) —
//       the equivalent of "@username added to my address book inside
//       Alline". These survive launches; the chat list reads them so
//       it can show the user's friendly display name instead of just
//       the username.
//
//    2) iOS Contacts integration — read the device's address book
//       (with permission), and offer to push a saved Alline contact
//       OUT to the device's Contacts app so it shows up in the
//       Phone / Messages app alongside everything else.
//

import Foundation
import Contacts
import Observation

@MainActor
@Observable
final class ContactsService {

    static let shared = ContactsService()

    private let defaultsKey = "alline_saved_contacts_v1"

    /// Locally-saved Alline contacts. Persisted to UserDefaults on
    /// every mutation; read once on init.
    private(set) var saved: [SavedContact] = []

    init() {
        load()
    }

    // MARK: - Local persistence

    func save(_ contact: SavedContact) {
        if let idx = saved.firstIndex(where: { $0.id == contact.id }) {
            saved[idx] = contact
        } else {
            saved.append(contact)
        }
        saved.sort { $0.displayName.localizedCaseInsensitiveCompare($1.displayName) == .orderedAscending }
        persist()
    }

    func remove(username: String) {
        saved.removeAll { $0.username.caseInsensitiveCompare(username) == .orderedSame }
        persist()
    }

    func savedContact(forUsername username: String) -> SavedContact? {
        saved.first { $0.username.caseInsensitiveCompare(username) == .orderedSame }
    }

    func toggleFavorite(username: String) {
        guard let idx = saved.firstIndex(where: { $0.username.caseInsensitiveCompare(username) == .orderedSame }) else { return }
        saved[idx].favorite.toggle()
        persist()
    }

    private func load() {
        guard let data = UserDefaults.standard.data(forKey: defaultsKey) else { return }
        saved = (try? JSONDecoder().decode([SavedContact].self, from: data)) ?? []
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(saved) {
            UserDefaults.standard.set(data, forKey: defaultsKey)
        }
    }

    // MARK: - Device Contacts framework

    enum ContactsPermission { case authorized, denied, notDetermined }

    func currentPermission() -> ContactsPermission {
        switch CNContactStore.authorizationStatus(for: .contacts) {
        case .authorized, .limited: return .authorized
        case .denied, .restricted:  return .denied
        case .notDetermined:        return .notDetermined
        @unknown default:           return .notDetermined
        }
    }

    /// Prompts for permission if it hasn't been decided yet. Returns
    /// true if access is allowed by the time the call returns.
    func ensureAccess() async -> Bool {
        let status = CNContactStore.authorizationStatus(for: .contacts)
        if status == .authorized || status == .limited { return true }
        if status == .denied || status == .restricted { return false }
        return await withCheckedContinuation { cont in
            CNContactStore().requestAccess(for: .contacts) { granted, _ in
                cont.resume(returning: granted)
            }
        }
    }

    /// Pushes a saved Alline contact to the device's Contacts app.
    /// The contact gets the Alline username as a custom URL entry so
    /// future versions can recognise it as "this iOS contact is also
    /// on Alline" without a second prompt.
    func pushToDeviceContacts(_ contact: SavedContact) async throws {
        guard await ensureAccess() else {
            throw NSError(
                domain: "AllineChat",
                code: 1,
                userInfo: [NSLocalizedDescriptionKey: "Contacts access denied"]
            )
        }

        let store = CNContactStore()
        let mutable = CNMutableContact()
        mutable.givenName = contact.displayName

        if let phone = contact.phone, !phone.isEmpty {
            mutable.phoneNumbers = [
                CNLabeledValue(
                    label: CNLabelPhoneNumberMobile,
                    value: CNPhoneNumber(stringValue: phone)
                )
            ]
        }

        // Stash the Alline handle in a URL field. CN doesn't have a
        // first-party "social profile" type for arbitrary services
        // that round-trips cleanly, but URL fields do.
        mutable.urlAddresses = [
            CNLabeledValue(
                label: "Alline",
                value: NSString(string: "alline://user/\(contact.username)")
            )
        ]

        let request = CNSaveRequest()
        request.add(mutable, toContainerWithIdentifier: nil)
        try store.execute(request)
    }

    /// Read the device's address book. Used by ContactsView to show
    /// "here's everyone in your phone — tap to save them as an Alline
    /// contact".
    func fetchDeviceContacts() async -> [CNContact] {
        guard await ensureAccess() else { return [] }
        let store = CNContactStore()
        let keys: [CNKeyDescriptor] = [
            CNContactGivenNameKey as CNKeyDescriptor,
            CNContactFamilyNameKey as CNKeyDescriptor,
            CNContactPhoneNumbersKey as CNKeyDescriptor,
            CNContactImageDataKey as CNKeyDescriptor,
            CNContactImageDataAvailableKey as CNKeyDescriptor,
        ]
        let request = CNContactFetchRequest(keysToFetch: keys)
        request.sortOrder = .givenName
        var results: [CNContact] = []
        do {
            try store.enumerateContacts(with: request) { contact, _ in
                results.append(contact)
            }
        } catch {
            return []
        }
        return results
    }
}
