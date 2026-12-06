//
//  AgeVerificationState.swift
//  AllineChat
//
//  Port of Android's AgeVerification.kt — but only the tiers that are real on
//  iOS. From server/src/age.ts's own doc comment, the waterfall is:
//
//    1. platform  — Play Age Signals (Android) / Apple's Declared Age Range API
//    2. card      — an active Alline Plus subscription. Zero client work: the
//                   server's statusFor() already reports verified=true for any
//                   Plus subscriber, so this tier "just works" the moment
//                   PlusStore reports active.
//    3. facial    — not implemented on ANY platform yet.
//    4. declared  — self-declared age. The explicit last-resort tier for
//                   "surfaces with no better signal" — which iOS is, since
//                   there's no verified way to call Apple's Declared Age Range
//                   API from here without risking a wrong integration. Tier 4
//                   is real, server-verified (the same /age/v1/declare route
//                   Android and web use), and honestly labelled as declared.
//
//  Tier 1 is deliberately NOT implemented — see the note on `platformSignalNote`.
//

import SwiftUI
import Observation

@MainActor
@Observable
final class AgeVerificationState {
    static let shared = AgeVerificationState()

    private(set) var verified = false
    private(set) var band = ""
    private(set) var method = ""
    /// The user's own preference — only meaningful once `verified`.
    private(set) var show18 = false
    var lastError: String?

    private let defaults = UserDefaults.standard
    // The SAME key the Settings row writes (`set.<route>.<Title>`). It used
    // to be a private "age.show18", so the visible toggle and the state that
    // actually gates explicit media were two different values — flipping the
    // switch did nothing at all.
    private static let kShow18 = "set.age.Show 18+ content"

    private init() {
        show18 = defaults.bool(forKey: Self.kShow18)
    }

    /// Both halves are required: being an adult doesn't mean wanting explicit
    /// media unblurred by default.
    var canReveal: Bool { verified && show18 }

    func setShow18(_ value: Bool) {
        show18 = value
        defaults.set(value, forKey: Self.kShow18)
    }

    func refresh(appState: AppState) async {
        guard let token = appState.authToken else { return }
        if let record = await NetworkAPI.shared.getAgeStatus(token: token) {
            apply(record)
        }
    }

    private func apply(_ record: AgeRecord) {
        verified = record.verified
        band = record.band
        method = record.method
    }

    /// Tier 4: the client computes the age from a picked birth date and sends
    /// only the integer — never the date of birth itself.
    func declare(birthDate: Date, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let age = Calendar.current.dateComponents([.year], from: birthDate, to: .now).year ?? 0
        let (record, error) = await NetworkAPI.shared.declareAge(age, token: token)
        if let record { apply(record) }
        if let error {
            lastError = error == "under_18"
                ? "You must be 18 or older to unlock this."
                : "Couldn't verify your age right now."
            return false
        }
        return true
    }

    func reset(appState: AppState) async {
        guard let token = appState.authToken else { return }
        if let record = await NetworkAPI.shared.resetAge(token: token) {
            apply(record)
        } else {
            verified = false; band = ""; method = ""
        }
    }

    func clear() { verified = false; band = ""; method = ""; }

    /// Shown on the Age Restrictions page so "why can't I use my App Store
    /// age" has a real answer instead of the row silently not existing.
    static let platformSignalNote =
        "iOS doesn't yet offer a verified way to read your Apple ID's age range from a third-party app. " +
        "If you're on Alline Plus, your account is already treated as an adult automatically — otherwise, declare your birthday below."
}
