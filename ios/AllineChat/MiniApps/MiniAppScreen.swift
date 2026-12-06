//
//  MiniAppScreen.swift
//  AllineChat
//
//  Hosts a running Mini App. Port of Android's `MiniAppScreen` composable:
//  no header, no chrome the Mini App didn't ask for — just its content and
//  one floating native back control, because system back is a gesture
//  people miss and a Mini App must never be a dead end.
//

import SwiftUI

struct MiniAppScreen: View {
    let pkg: MiniAppPackage
    let onClose: () -> Void

    @Environment(AppState.self) private var appState
    @Environment(\.colorScheme) private var colorScheme
    @State private var host: MiniAppHost?
    @State private var coordinator = Coordinator()

    var body: some View {
        ZStack {
            Color(uiColor: .systemGroupedBackground).ignoresSafeArea()

            if let host {
                ScrollView {
                    MiniAppContent(tree: host.tree) { nodeID, event, payload in
                        host.sendEvent(nodeID: nodeID, event: event, payload: payload)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 16)
                    .padding(.bottom, 32)
                }
            }

            // Zero-sized and invisible, same as Android's — kept ONLY as
            // the hardened JS engine (opaque origin, no network); it
            // draws nothing. It must still be a real subview: a
            // WKWebView that never joins a view hierarchy does not
            // reliably run its JS.
            if let host {
                MiniAppWebViewContainer(host: host)
                    .frame(width: 0, height: 0)
            }
        }
        // No `NavigationStack` of its own and no hand-drawn back button:
        // this screen is pushed onto the SAME stack Discover already lives
        // in (see DiscoverView's `.navigationDestination(item:)`), so the
        // back chevron is the real system one, with the real long-press
        // preview of "Discover" — a feature no custom button can imitate,
        // because it belongs to genuine push/pop, not to a button's look.
        .navigationTitle(pkg.manifest.name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .onAppear {
            guard host == nil else { return }
            let username = appState.currentUser?.username ?? "anon"
            let h = MiniAppHost(pkg: pkg, username: username, dark: colorScheme == .dark)
            h.delegate = coordinator
            coordinator.onClose = onClose
            host = h
        }
        .onDisappear { host?.stop() }
        .alert(
            coordinator.permissionAsk.map { permissionAlertTitle(for: $0) } ?? "",
            isPresented: Binding(
                get: { coordinator.permissionAsk != nil },
                set: { if !$0 { coordinator.permissionAsk = nil } }
            ),
            presenting: coordinator.permissionAsk
        ) { permission in
            Button("Don't Allow", role: .cancel) { host?.grant(permission, allowed: false); coordinator.permissionAsk = nil }
            Button("Allow") { host?.grant(permission, allowed: true); coordinator.permissionAsk = nil }
        } message: { permission in
            Text(MiniAppRegistry.permissions[permission]?.detail ?? "This Mini App is asking for the \"\(permission)\" permission.")
        }
        .alert(
            coordinator.prompt?.title ?? pkg.manifest.name,
            isPresented: Binding(
                get: { coordinator.prompt != nil },
                set: { if !$0 { coordinator.prompt = nil } }
            ),
            presenting: coordinator.prompt
        ) { prompt in
            if let cancelLabel = prompt.cancelLabel {
                Button(cancelLabel, role: .cancel) { host?.resolvePrompt(prompt, confirmed: false); coordinator.prompt = nil }
                Button(prompt.confirmLabel) { host?.resolvePrompt(prompt, confirmed: true); coordinator.prompt = nil }
            } else {
                Button(prompt.confirmLabel) { host?.resolvePrompt(prompt, confirmed: true); coordinator.prompt = nil }
            }
        } message: { prompt in
            Text(prompt.message)
        }
    }

    private func permissionAlertTitle(for permission: String) -> String {
        guard let info = MiniAppRegistry.permissions[permission] else {
            return "Allow \(pkg.manifest.name) to use \"\(permission)\"?"
        }
        return "Allow \(pkg.manifest.name) to \(info.prompt.prefix(1).lowercased() + String(info.prompt.dropFirst()))?"
    }

    /// A plain reference-type go-between: `MiniAppHostDelegate` calls arrive
    /// off whatever context the WKWebView message handler ran on, and this
    /// gives them somewhere to land that a SwiftUI `@State` view itself
    /// can't directly conform to a delegate protocol as.
    @Observable
    @MainActor
    final class Coordinator: MiniAppHostDelegate {
        var prompt: MiniAppPrompt?
        var permissionAsk: String?
        var onClose: (() -> Void)?

        func miniAppDidChangeTitle(_ title: String) {}
        func miniAppDidRequestPrompt(_ prompt: MiniAppPrompt) { self.prompt = prompt }
        func miniAppDidRequestPermission(_ permission: String) { permissionAsk = permission }
        func miniAppDidFault(_ reason: String) {
            #if DEBUG
            print("[MiniApp] protocol fault: \(reason)")
            #endif
            onClose?()
        }
        func miniAppDidClose() { onClose?() }
    }
}
