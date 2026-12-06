//
//  QRLinkScanner.swift
//  AllineChat
//
//  QR sign-in — the phone's half of the pairing Android added: "Devices: ...
//  QR scanner for linking" + server /link/start + /link/poll. A browser/other
//  client shows a QR carrying a nonce it just registered with POST /link/start;
//  this device (already signed in) scans it and calls POST /link/claim, which
//  mints a token for the scanning user. The browser's poll picks that up.
//
//  This is the ONLY half that needs building here — iOS is always the already-
//  signed-in phone doing the scanning, never the thing being displayed and
//  polled for, so /link/start and /link/poll have no iOS-side caller.
//

import SwiftUI
import AVFoundation

struct QRLinkScannerView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var result: ScanResult?
    @State private var busy = false

    private enum ScanResult: Equatable { case success, failure(String) }

    var body: some View {
        NavigationStack {
            ZStack {
                QRScannerRepresentable { code in handle(code) }
                    .ignoresSafeArea()

                VStack {
                    Spacer()
                    if busy {
                        ProgressView("Signing in that device…")
                            .padding(16)
                            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
                    } else if let result {
                        banner(for: result)
                    } else {
                        Text("Point your camera at the QR code shown on the other device")
                            .font(.system(size: 13, weight: .semibold, design: .rounded))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 16).padding(.vertical, 10)
                            .background(.black.opacity(0.55), in: Capsule())
                    }
                    Spacer().frame(height: 40)
                }
            }
            .navigationTitle("Scan to Sign In")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
            }
        }
    }

    @ViewBuilder
    private func banner(for result: ScanResult) -> some View {
        switch result {
        case .success:
            Label("Device signed in", systemImage: "checkmark.circle.fill")
                .font(.system(size: 14, weight: .semibold, design: .rounded))
                .foregroundStyle(.white)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(.green.opacity(0.85), in: Capsule())
        case .failure(let message):
            Label(message, systemImage: "xmark.circle.fill")
                .font(.system(size: 14, weight: .semibold, design: .rounded))
                .foregroundStyle(.white)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(.red.opacity(0.85), in: Capsule())
        }
    }

    private func handle(_ code: String) {
        guard !busy, result == nil, let token = appState.authToken else { return }
        // The QR encodes the bare nonce the browser registered with /link/start.
        let nonce = extractNonce(from: code)
        busy = true
        Task {
            let (ok, error) = await NetworkAPI.shared.claimLinkNonce(nonce, token: token)
            busy = false
            Haptics.success()
            result = ok ? .success : .failure(error ?? "Couldn't sign that device in")
            if ok {
                try? await Task.sleep(for: .seconds(1.2))
                dismiss()
            } else {
                try? await Task.sleep(for: .seconds(2))
                result = nil
            }
        }
    }

    /// Accepts either a bare nonce or a `https://…/link?nonce=...`-style URL,
    /// so the scanner works whether the other side encodes a link or the code.
    private func extractNonce(from raw: String) -> String {
        if let url = URL(string: raw),
           let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
           let nonce = items.first(where: { $0.name == "nonce" })?.value {
            return nonce
        }
        return raw
    }
}

// MARK: - Camera capture

private struct QRScannerRepresentable: UIViewControllerRepresentable {
    let onCode: (String) -> Void

    func makeUIViewController(context: Context) -> ScannerViewController {
        let vc = ScannerViewController()
        vc.onCode = onCode
        return vc
    }

    func updateUIViewController(_ uiViewController: ScannerViewController, context: Context) {}
}

private final class ScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: ((String) -> Void)?
    private let session = AVCaptureSession()
    private var lastEmit = Date.distantPast

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input)
        else { return }
        session.addInput(input)

        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        preview.frame = view.bounds
        view.layer.addSublayer(preview)
        self.previewLayer = preview
    }

    private var previewLayer: AVCaptureVideoPreviewLayer?

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        Task.detached { [session] in session.startRunning() }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        Task.detached { [session] in session.stopRunning() }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput,
                        didOutput metadataObjects: [AVMetadataObject],
                        from connection: AVCaptureConnection) {
        guard let code = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              code.type == .qr, let value = code.stringValue,
              Date().timeIntervalSince(lastEmit) > 1
        else { return }
        lastEmit = Date()
        onCode?(value)
    }
}
