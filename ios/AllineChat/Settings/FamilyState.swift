//
//  FamilyState.swift
//  AllineChat
//
//  Port of the client half of server/src/family.ts — a guardian link between
//  two accounts (link an existing one, requiring the child's accept, or create
//  a brand-new child account outright) plus per-account screen-time rules.
//  Models and endpoints match the server exactly; see SettingsAPI.swift for
//  the wire layer.
//

import SwiftUI
import Observation

@MainActor
@Observable
final class FamilyState {
    static let shared = FamilyState()

    private(set) var summary = FamilySummary()
    private(set) var myScreenTime = ScreenTimePolicy()
    var lastError: String?

    private init() {}

    var isSupervised: Bool { !summary.guardians.isEmpty }
    var hasChildren: Bool { !summary.children.isEmpty }

    func refresh(appState: AppState) async {
        guard let token = appState.authToken else { return }
        if let fetched = await NetworkAPI.shared.getFamilyLinks(token: token) {
            summary = fetched
        }
        if let policy = await NetworkAPI.shared.getScreenTime(token: token) {
            myScreenTime = policy
        }
    }

    // MARK: linking

    func requestLink(username: String, email: String, password: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let (fetched, error) = await NetworkAPI.shared.requestFamilyLink(
            username: username, email: email, password: password, token: token
        )
        if let fetched { summary = fetched }
        lastError = error
        return error == nil
    }

    func acceptIncoming(parent: String, password: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let (fetched, error) = await NetworkAPI.shared.acceptFamilyLink(parent: parent, password: password, token: token)
        if let fetched { summary = fetched }
        lastError = error
        return error == nil
    }

    func declineIncoming(parent: String, appState: AppState) async {
        guard let token = appState.authToken else { return }
        _ = await NetworkAPI.shared.declineFamilyLink(parent: parent, token: token)
        await refresh(appState: appState)
    }

    func createChild(username: String, email: String, password: String, appState: AppState) async -> (String?, String?) {
        guard let token = appState.authToken else { return (nil, "network") }
        let result = await NetworkAPI.shared.createChildAccount(username: username, email: email, password: password, token: token)
        if result.0 != nil { await refresh(appState: appState) }
        return result
    }

    func unlink(username: String, appState: AppState) async {
        guard let token = appState.authToken else { return }
        _ = await NetworkAPI.shared.unlinkFamily(username: username, token: token)
        await refresh(appState: appState)
    }

    // MARK: screen time

    func screenTime(for child: String, appState: AppState) async -> ScreenTimePolicy? {
        guard let token = appState.authToken else { return nil }
        return await NetworkAPI.shared.getScreenTime(for: child, token: token)
    }

    func setSchedule(target: String, startMin: Int, endMin: Int, appState: AppState) async -> ScreenTimePolicy? {
        guard let token = appState.authToken else { return nil }
        let policy = await NetworkAPI.shared.setScreenTimeSchedule(target: target, startMin: startMin, endMin: endMin, token: token)
        if target == appState.currentUser?.username, let policy { myScreenTime = policy }
        return policy
    }

    func setBudget(target: String, durationMin: Int, appState: AppState) async -> ScreenTimePolicy? {
        guard let token = appState.authToken else { return nil }
        let policy = await NetworkAPI.shared.setScreenTimeBudget(target: target, durationMin: durationMin, token: token)
        if target == appState.currentUser?.username, let policy { myScreenTime = policy }
        return policy
    }

    func removeRule(target: String, id: String, appState: AppState) async -> ScreenTimePolicy? {
        guard let token = appState.authToken else { return nil }
        let policy = await NetworkAPI.shared.removeScreenTimeRule(target: target, id: id, token: token)
        if target == appState.currentUser?.username, let policy { myScreenTime = policy }
        return policy
    }

    func clear() { summary = FamilySummary(); myScreenTime = ScreenTimePolicy() }
}

/// "9:15 AM" from a minutes-since-midnight int.
func minutesOfDayLabel(_ minutes: Int) -> String {
    let h = minutes / 60, m = minutes % 60
    var comps = DateComponents()
    comps.hour = h; comps.minute = m
    let date = Calendar.current.date(from: comps) ?? .now
    return date.formatted(date: .omitted, time: .shortened)
}
