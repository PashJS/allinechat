//
//  AppState.swift
//  AllineChat
//
//  Observable app-wide state. Holds the current session (signed-in user
//  + token) and is the single source of truth that drives RootView's
//  signed-in / signed-out branch.
//

import Foundation
import Observation

@Observable
final class AppState {
    enum Session: Equatable {
        case signedOut
        case signedIn(User, token: String)
    }

    var session: Session = .signedOut

    init() {
        // Restore a saved session synchronously at construction so a
        // returning user lands straight on Home — no login flash. Doing
        // this here (rather than in the App's init mutating a @State)
        // avoids SwiftUI discarding the write before the view installs.
        AuthStorage.restore(into: self)
    }

    var currentUser: User? {
        if case .signedIn(let user, _) = session { return user }
        return nil
    }

    var authToken: String? {
        if case .signedIn(_, let token) = session { return token }
        return nil
    }

    /// Called by NetworkAPI after a successful /login or /register.
    /// Stores the token in the Keychain so the next launch can restore.
    func signIn(user: User, token: String) {
        session = .signedIn(user, token: token)
        AuthStorage.save(user: user, token: token)
    }

    /// Drops the session. Used by sign-out and by the /401-invalidates
    /// path inside NetworkAPI.
    func signOut() {
        session = .signedOut
        AuthStorage.clear()
    }
}
