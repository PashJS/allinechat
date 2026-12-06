//
//  MuteStore.swift
//  AllineChat
//
//  On-device record of muted chats/groups (drives the Mute label instantly).
//  Real notification suppression happens server-side via /chats/mute.
//

import Foundation

enum MuteStore {
    private static let key = "alline_muted_chats"

    static func isMuted(_ id: String) -> Bool {
        guard !id.isEmpty else { return false }
        let arr = UserDefaults.standard.array(forKey: key) as? [String] ?? []
        return arr.contains(id)
    }

    static func setMuted(_ id: String, muted: Bool) {
        guard !id.isEmpty else { return }
        var set = Set(UserDefaults.standard.array(forKey: key) as? [String] ?? [])
        if muted { set.insert(id) } else { set.remove(id) }
        UserDefaults.standard.set(Array(set), forKey: key)
    }
}
