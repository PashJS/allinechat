//
//  DisappearingMessages.swift
//  AllineChat
//
//  Port of Android's `Disappearing` (DisappearingMessages.kt) plus the
//  picker the profile menu opens. The unit table and the ceiling are
//  deliberately identical to Android's and to the server's own clamp
//  (`DISAPPEARING_MAX_MS`) — a timer this client can express but the
//  server would silently truncate is worse than one it can't offer.
//

import SwiftUI

enum Disappearing {

    /// One row of the unit wheel. Plural is decided at render time.
    struct Unit: Hashable {
        let singular: String
        let ms: Int
    }

    /// Ordered smallest-first so the wheel reads the way a duration is
    /// spoken. Days sits between hours and weeks: the feature's own default
    /// is a day and the system notice says "for 1 day", so leaving it out
    /// would make the most ordinary setting the one you cannot pick.
    static let units: [Unit] = [
        Unit(singular: "second", ms: 1_000),
        Unit(singular: "minute", ms: 60_000),
        Unit(singular: "hour", ms: 3_600_000),
        Unit(singular: "day", ms: 86_400_000),
        Unit(singular: "week", ms: 604_800_000),
        Unit(singular: "month", ms: 2_592_000_000),   // 30 days, matching the server
    ]

    /// The wheel offers 1…60 of whichever unit is chosen.
    static let maxCount = 60
    static let defaultTtlMs = 86_400_000             // one day

    /// "1 day" / "30 minutes" — the phrasing used in notices and settings.
    static func label(_ ttlMs: Int) -> String {
        if ttlMs <= 0 { return "Off" }
        for u in units.reversed() where ttlMs >= u.ms && ttlMs % u.ms == 0 {
            let n = ttlMs / u.ms
            return "\(n) \(u.singular)\(n == 1 ? "" : "s")"
        }
        let secs = max(1, ttlMs / 1000)
        return "\(secs) second\(secs == 1 ? "" : "s")"
    }

    /// Split a duration back into (count, unitIndex) so the wheel can seed.
    static func split(_ ttlMs: Int) -> (count: Int, unitIndex: Int) {
        if ttlMs <= 0 { return (1, 3) }              // 1 day
        for i in units.indices.reversed() {
            let u = units[i]
            if ttlMs >= u.ms && ttlMs % u.ms == 0 {
                return (min(max(ttlMs / u.ms, 1), maxCount), i)
            }
        }
        return (1, 3)
    }
}

/// Last timer we set for a chat, so the picker and the menu row can show it
/// without a round trip. Deliberately the same shape as `MuteStore` — a
/// device-local mirror of a server-authoritative fact. The SERVER decides
/// what actually expires; this only decides what the wheel opens on.
enum DisappearingStore {
    private static let key = "alline_disappearing_ttl"

    static func ttlMs(_ chatId: String) -> Int {
        guard !chatId.isEmpty else { return 0 }
        let map = UserDefaults.standard.dictionary(forKey: key) as? [String: Int] ?? [:]
        return map[chatId] ?? 0
    }

    static func setTtlMs(_ chatId: String, _ ttlMs: Int) {
        guard !chatId.isEmpty else { return }
        var map = UserDefaults.standard.dictionary(forKey: key) as? [String: Int] ?? [:]
        if ttlMs > 0 { map[chatId] = ttlMs } else { map.removeValue(forKey: chatId) }
        UserDefaults.standard.set(map, forKey: key)
    }
}

// MARK: - Picker

/// Native two-wheel picker (count × unit) with an "off" switch above it —
/// the same expressive range as Android's wheel, in the iOS idiom.
struct DisappearingPickerSheet: View {
    /// Current timer, so the wheels open on what's already set.
    let currentTtlMs: Int
    let onSave: (Int) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var isOn: Bool
    @State private var count: Int
    @State private var unitIndex: Int

    init(currentTtlMs: Int, onSave: @escaping (Int) -> Void) {
        self.currentTtlMs = currentTtlMs
        self.onSave = onSave
        let split = Disappearing.split(currentTtlMs)
        _isOn = State(initialValue: currentTtlMs > 0)
        _count = State(initialValue: split.count)
        _unitIndex = State(initialValue: split.unitIndex)
    }

    private var ttlMs: Int {
        isOn ? count * Disappearing.units[unitIndex].ms : 0
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Disappearing messages", isOn: $isOn.animation(.snappy))
                } footer: {
                    Text(isOn
                         ? "New messages in this chat disappear \(Disappearing.label(ttlMs)) after they're sent. Messages already sent aren't affected."
                         : "Messages in this chat stay until they're deleted.")
                }

                if isOn {
                    Section {
                        HStack(spacing: 0) {
                            Picker("Amount", selection: $count) {
                                ForEach(1...Disappearing.maxCount, id: \.self) { n in
                                    Text("\(n)").tag(n)
                                }
                            }
                            .pickerStyle(.wheel)
                            .frame(maxWidth: .infinity)

                            Picker("Unit", selection: $unitIndex) {
                                ForEach(Disappearing.units.indices, id: \.self) { i in
                                    let u = Disappearing.units[i]
                                    Text(count == 1 ? u.singular : u.singular + "s").tag(i)
                                }
                            }
                            .pickerStyle(.wheel)
                            .frame(maxWidth: .infinity)
                        }
                        .labelsHidden()
                    }
                }
            }
            .navigationTitle("Disappearing Messages")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { pickerToolbar }
        }
        .presentationSizing(.form)
        .presentationCornerRadius(28)
    }

    /// Separately-typed `ToolbarContent` — inlining items in `.toolbar { }`
    /// can leave the compiler unable to pick between its `ViewBuilder` and
    /// `ToolbarContentBuilder` overloads. `Button(_:systemImage:)` /
    /// `Button(_:)` so the system builds and hit-tests real buttons rather
    /// than a bare `Image` whose tap area is only the glyph.
    @ToolbarContentBuilder
    private var pickerToolbar: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("Close", systemImage: "xmark") { dismiss() }
        }
        ToolbarItem(placement: .topBarTrailing) {
            Button("Save") {
                onSave(ttlMs)
                dismiss()
            }
            .fontWeight(.semibold)
        }
    }
}
