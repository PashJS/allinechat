//
//  SensitiveMedia.swift
//  AllineChat
//
//  Port of Android's SensitiveMedia.kt. Classification happens server-side on
//  upload; this is the client half — a batched cache over POST /media/flags
//  (coalescing scroll-triggered lookups the same 120 ms window Android uses)
//  plus the cover drawn over anything flagged.
//
//  Two rules carried over verbatim:
//    - your own uploads are never covered — you already saw what you sent
//    - a cover cannot be tapped through; the only way past it is a verified
//      adult account with Show 18+ content on
//

import SwiftUI

@MainActor
final class SensitiveMediaGate {
    static let shared = SensitiveMediaGate()

    // url -> flagged. Absent means "not asked yet".
    private var verdicts: [String: Bool] = [:]
    private var pending: Set<String> = []
    private var flushing = false
    private var flushTask: Task<Void, Never>?
    private weak var appState: AppState?

    private static let flushDelay: Duration = .milliseconds(120)
    private static let maxBatch = 200

    func attach(_ appState: AppState) { self.appState = appState }

    /// Unknown URLs read as uncovered for the one frame before the answer
    /// lands — covering everything optimistically would flash a censor bar
    /// over every ordinary photo on every scroll, for a guaranteed false
    /// positive against a fraction-of-a-second exposure otherwise.
    func isCovered(_ url: String?, isFromMe: Bool, onResolved: @escaping () -> Void) -> Bool {
        guard let url, !url.isEmpty, !isFromMe else { return false }
        if AgeVerificationState.shared.canReveal { return false }
        if let known = verdicts[url] { return known }
        queue(url, onResolved: onResolved)
        return false
    }

    private var resolveCallbacks: [String: [() -> Void]] = [:]

    private func queue(_ url: String, onResolved: @escaping () -> Void) {
        guard verdicts[url] == nil else { return }
        resolveCallbacks[url, default: []].append(onResolved)
        guard !pending.contains(url) else { return }
        pending.insert(url)
        guard !flushing else { return }
        flushing = true
        flushTask?.cancel()
        flushTask = Task {
            try? await Task.sleep(for: Self.flushDelay)
            await flush()
        }
    }

    private func flush() async {
        let batch = Array(pending.prefix(Self.maxBatch))
        pending.subtract(batch)
        flushing = false
        guard !batch.isEmpty, let token = appState?.authToken else { return }

        guard let result = await NetworkAPI.shared.mediaFlags(urls: batch, token: token) else {
            // Fail open — a network blip must not censor the whole chat.
            for url in batch { verdicts[url] = false }
            notify(batch)
            return
        }
        for url in batch { verdicts[url] = result.sensitive.contains(url) }
        notify(batch)

        // The verdict rides along with the flags, so stale local age state
        // gets corrected here rather than staying uncovered.
        if result.ageVerified != AgeVerificationState.shared.verified {
            await AgeVerificationState.shared.refresh(appState: appState!)
        }

        if !pending.isEmpty {
            flushing = true
            try? await Task.sleep(for: Self.flushDelay)
            await flush()
        }
    }

    private func notify(_ urls: [String]) {
        for url in urls {
            resolveCallbacks[url]?.forEach { $0() }
            resolveCallbacks[url] = nil
        }
    }
}

extension NetworkAPI {
    func mediaFlags(urls: [String], token: String) async -> (sensitive: [String], ageVerified: Bool)? {
        var req = URLRequest(url: baseURL.appendingPathComponent("media/flags"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["urls": urls])
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else { return nil }
        let sensitive = (obj["sensitive"] as? [String]) ?? []
        let ageVerified = (obj["ageVerified"] as? Bool) ?? false
        return (sensitive, ageVerified)
    }
}

/// The cover drawn over 18+ media — fills the slot the image would have taken
/// so the bubble doesn't jump when the verdict lands.
struct SensitiveMediaCover: View {
    var compact: Bool = false

    var body: some View {
        ZStack {
            Color(hex: 0x1C1C1E)
            VStack(spacing: compact ? 6 : 10) {
                Image(systemName: "eye.slash.fill")
                    .font(.system(size: compact ? 22 : 30))
                    .foregroundStyle(.white.opacity(0.75))
                Text("18+")
                    .font(.system(size: compact ? 13 : 15, weight: .bold))
                    .foregroundStyle(.white)
                if !compact {
                    Text("Verify your age in Settings to view")
                        .font(.system(size: 11))
                        .foregroundStyle(.white.opacity(0.6))
                        .multilineTextAlignment(.center)
                        .lineSpacing(2)
                        .padding(.horizontal, 14)
                }
            }
        }
    }
}

/// Wraps any media view: covers it while `SensitiveMediaGate` says so, in the
/// same slot, at the same size.
struct SensitiveMediaGuard<Content: View>: View {
    let url: String?
    let isFromMe: Bool
    @ViewBuilder let content: () -> Content

    @State private var covered = false
    @State private var tick = 0

    var body: some View {
        ZStack {
            content()
            if covered {
                SensitiveMediaCover()
            }
        }
        .onAppear { evaluate() }
        .onChange(of: tick) { _, _ in evaluate() }
    }

    private func evaluate() {
        // Age → "Blur sensitive media" is the switch that turns this whole
        // mechanism on. With it off nothing is ever covered, which is what
        // the row has always claimed and never did.
        guard AgePrefs.blurSensitiveMedia else { covered = false; return }
        covered = SensitiveMediaGate.shared.isCovered(url, isFromMe: isFromMe) {
            Task { @MainActor in tick += 1 }
        }
    }
}
