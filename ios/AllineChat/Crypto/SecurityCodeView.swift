//
//  SecurityCodeView.swift
//  AllineChat
//
//  The 30-digit security code two people compare. It covers every trusted
//  device on both accounts (E2E3P.accountFingerprint — same algorithm and
//  same digits as Android and the web, checked against shared vectors), so a
//  device the server quietly adds to either account changes it.
//
//  Verification is remembered against the CONTACT's fingerprint only: your
//  own device clean-up doesn't undo it; a change on their side does, and
//  raises a notice in the chat.
//

import SwiftUI
import CoreImage.CIFilterBuiltins
import VisionKit

// MARK: - Loading

enum SecurityCode {
    struct Info {
        let code: String
        let myFp: String
        let peerFp: String
        let myDevices: Int
        let peerDevices: Int
    }

    /// Fresh from the server, both sides. Nil if either list is unavailable —
    /// never a code from a partial picture, or a blip would read as "changed".
    static func load(me: String, peer: String, token: String) async -> Info? {
        async let mineReq = NetworkAPI.shared.trustedDevices(username: me, token: token)
        async let theirsReq = NetworkAPI.shared.trustedDevices(username: peer, token: token)
        let (mine, theirs) = await (mineReq, theirsReq)
        guard !mine.isEmpty, !theirs.isEmpty else { return nil }
        func devices(_ l: [NetworkAPI.TrustedDeviceDTO]) -> [E2E3P.AccountDevice] {
            l.map { E2E3P.AccountDevice(deviceId: $0.deviceId, publicKey: $0.publicKey, ikSign: $0.ikSign, ikDh: $0.ikDh) }
        }
        let myFp = E2E3P.accountFingerprint(me, devices(mine))
        let peerFp = E2E3P.accountFingerprint(peer, devices(theirs))
        return Info(
            code: E2E3P.securityCode(myFp, peerFp), myFp: myFp, peerFp: peerFp,
            myDevices: mine.count, peerDevices: theirs.count
        )
    }

    /// "12345 67890 …" — six groups of five.
    static func groups(_ code: String) -> [String] {
        stride(from: 0, to: code.count, by: 5).map { i in
            let a = code.index(code.startIndex, offsetBy: i)
            let b = code.index(a, offsetBy: min(5, code.count - i))
            return String(code[a..<b])
        }
    }
}

// MARK: - What this account verified

enum SafetyStore {
    enum Status { case verified, changed, unverified }

    private static func key(_ me: String) -> String { "alline.safety." + me.lowercased() }

    private static func read(_ me: String, _ peer: String) -> [String: Any] {
        (UserDefaults.standard.dictionary(forKey: key(me))?[peer.lowercased()] as? [String: Any]) ?? [:]
    }

    private static func write(_ me: String, _ peer: String, _ rec: [String: Any]) {
        var all = UserDefaults.standard.dictionary(forKey: key(me)) ?? [:]
        all[peer.lowercased()] = rec
        UserDefaults.standard.set(all, forKey: key(me))
    }

    static func status(me: String, peer: String, peerFp: String) -> Status {
        guard let v = read(me, peer)["v"] as? String else { return .unverified }
        return v == peerFp ? .verified : .changed
    }

    /// First sighting is silent (trust on first use); a later difference
    /// leaves a notice until the code is looked at or re-verified.
    static func observe(me: String, peer: String, peerFp: String) {
        var r = read(me, peer)
        let seen = r["s"] as? String
        if seen == peerFp { return }
        if seen != nil {
            r["c"] = Date().timeIntervalSince1970
            r["wv"] = r["v"] != nil
        }
        r["s"] = peerFp
        write(me, peer, r)
    }

    /// Non-nil while a change is unacknowledged; true if it undid a verification.
    static func notice(me: String, peer: String) -> Bool? {
        let r = read(me, peer)
        guard r["c"] != nil else { return nil }
        return (r["wv"] as? Bool) ?? false
    }

    static func dismissNotice(me: String, peer: String) {
        var r = read(me, peer)
        r["c"] = nil
        r["wv"] = nil
        write(me, peer, r)
    }

    static func markVerified(me: String, peer: String, peerFp: String) {
        write(me, peer, ["v": peerFp, "s": peerFp])
    }

    static func clearVerified(me: String, peer: String) {
        var r = read(me, peer)
        r["v"] = nil
        write(me, peer, r)
    }
}

// MARK: - Screen

struct SecurityCodeView: View {
    let me: String
    let peer: String
    @Environment(AppState.self) private var appState

    @State private var info: SecurityCode.Info?
    @State private var failed = false
    @State private var status: SafetyStore.Status = .unverified
    @State private var scanning = false
    @State private var scanResult: String?

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                if let info {
                    content(info)
                } else {
                    Text(failed ? "Couldn't load the device lists. Check your connection." : "Loading…")
                        .foregroundStyle(.secondary)
                        .padding(.top, 120)
                }
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 16)
            .frame(maxWidth: .infinity)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle("Security code")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .sheet(isPresented: $scanning) {
            SecurityQRScanner { raw in
                scanning = false
                handleScan(raw)
            }
            .ignoresSafeArea()
        }
        .alert(scanResult ?? "", isPresented: Binding(
            get: { scanResult != nil }, set: { if !$0 { scanResult = nil } }
        )) {
            Button("OK", role: .cancel) {}
        }
    }

    @ViewBuilder
    private func content(_ info: SecurityCode.Info) -> some View {
        statusChip
        if let qr = Self.qrImage(E2E3P.securityQr(from: me, to: peer, code: info.code)) {
            Image(uiImage: qr)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
                .frame(width: 200, height: 200)
                .padding(14)
                .background(Color.white, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        let g = SecurityCode.groups(info.code)
        VStack(spacing: 6) {
            Text(g.prefix(3).joined(separator: "  "))
            Text(g.dropFirst(3).joined(separator: "  "))
        }
        .font(.system(size: 24, weight: .semibold, design: .monospaced))
        .textSelection(.enabled)

        Text("If @\(peer.lowercased()) sees the same numbers, nobody — Alline's servers included — has added a device to this conversation. Compare them in person or on a call, or scan their code.")
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
        Text("Covers your \(info.myDevices) and their \(info.peerDevices) devices.")
            .font(.caption)
            .foregroundStyle(.tertiary)

        VStack(spacing: 10) {
            Button {
                scanning = true
            } label: {
                Label("Scan their code", systemImage: "qrcode.viewfinder")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(!SecurityQRScanner.isAvailable)

            if status == .verified {
                Button("Clear verification") {
                    SafetyStore.clearVerified(me: me, peer: peer)
                    status = .unverified
                }
                .controlSize(.large)
            } else {
                Button("Numbers match — mark verified") {
                    SafetyStore.markVerified(me: me, peer: peer, peerFp: info.peerFp)
                    status = .verified
                }
                .controlSize(.large)
            }
        }
        .padding(.top, 8)
    }

    private var statusChip: some View {
        let (text, fg, bg): (String, Color, Color) = switch status {
        case .verified: ("Verified", .green, .green.opacity(0.15))
        case .changed: ("Changed since you verified", .red, .red.opacity(0.15))
        case .unverified: ("Not verified", .secondary, Color(uiColor: .tertiarySystemFill))
        }
        return Text(text)
            .font(.footnote.weight(.bold))
            .foregroundStyle(fg)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(bg, in: Capsule())
    }

    private func load() async {
        guard let token = appState.authToken else { failed = true; return }
        let loaded = await SecurityCode.load(me: me, peer: peer, token: token)
        info = loaded
        failed = loaded == nil
        if let loaded {
            SafetyStore.observe(me: me, peer: peer, peerFp: loaded.peerFp)
            // Opening the code acknowledges a pending change notice.
            SafetyStore.dismissNotice(me: me, peer: peer)
            status = SafetyStore.status(me: me, peer: peer, peerFp: loaded.peerFp)
        }
    }

    private func handleScan(_ raw: String) {
        guard let info else { return }
        guard let s = E2E3P.parseSecurityQr(raw) else {
            scanResult = "That isn't an Alline security code."
            return
        }
        if s.from != peer.lowercased() || s.to != me.lowercased() {
            scanResult = "That isn't @\(peer.lowercased())'s code for you."
        } else if s.code != info.code {
            scanResult = "The codes DON'T match. Don't send anything private until you know why."
        } else {
            SafetyStore.markVerified(me: me, peer: peer, peerFp: info.peerFp)
            status = .verified
            scanResult = "Verified."
        }
    }

    static func qrImage(_ text: String) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8)
        f.correctionLevel = "M"
        guard let out = f.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)),
              let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

// MARK: - Scanner

/// VisionKit's live scanner, QR only. Fires once.
struct SecurityQRScanner: UIViewControllerRepresentable {
    let onScan: (String) -> Void

    @MainActor static var isAvailable: Bool {
        DataScannerViewController.isSupported && DataScannerViewController.isAvailable
    }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let vc = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])],
            qualityLevel: .balanced,
            isHighlightingEnabled: true
        )
        vc.delegate = context.coordinator
        try? vc.startScanning()
        return vc
    }

    func updateUIViewController(_ vc: DataScannerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onScan: onScan) }

    @MainActor
    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let onScan: (String) -> Void
        private var done = false
        init(onScan: @escaping (String) -> Void) { self.onScan = onScan }

        func dataScanner(_ scanner: DataScannerViewController, didAdd addedItems: [RecognizedItem], allItems: [RecognizedItem]) {
            guard !done else { return }
            for item in addedItems {
                if case .barcode(let code) = item, let value = code.payloadStringValue {
                    done = true
                    scanner.stopScanning()
                    onScan(value)
                    return
                }
            }
        }
    }
}
