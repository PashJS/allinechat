//
//  MiniAppHost.swift
//  AllineChat
//
//  Hosts a Mini App's JavaScript inside a hidden WKWebView, exactly the way
//  Android hosts it inside a hidden WebView (MiniAppScreen.kt) — as a
//  hardened, opaque-origin JS sandbox with no network of its own, running
//  the SAME `alline-runtime.js` / `alline-sdk.js` bundles Android does. The
//  Mini App's JavaScript never sees any of Alline's real DOM or storage; it
//  reaches Alline only through the bridge below.
//
//  Layering, outermost first:
//
//    MiniAppHost (this)      iOS capabilities, real permissions
//      └ WKWebView           loads the runtime page from app resources
//         └ MiniAppHost (JS) validates the protocol, enforces permissions
//            └ iframe sandbox  the Mini App's own code
//
//  Android's `@JavascriptInterface` lets JS call into Kotlin synchronously
//  and get a return value directly — `manifest()`, `sdkBundle()`,
//  `appBundle()`, `context()`, `isGranted()` all work that way. WKWebView's
//  `WKScriptMessageHandler` has no synchronous equivalent: JS→native is
//  always a one-way `postMessage`, and native→JS is always a separate
//  `evaluateJavaScript` call. Since those five calls are pure, stateless
//  reads (the manifest/bundles/context are already known in Swift memory
//  before the page loads), they're satisfied by BAKING their values
//  directly into a `WKUserScript` injected at document-start — no round
//  trip needed at all. `isGranted` needs to reflect LIVE state (permissions
//  answered mid-session), so a JS-side `Set` mirrors it, kept in sync by a
//  one-way `evaluateJavaScript` push whenever grant state changes — the
//  same thing Android's `grant()` replay does, just expressed as a push
//  instead of an in-process map read.
//

import Foundation
import SwiftUI
@preconcurrency import WebKit
import CryptoKit

/// The approved, signed description of a Mini App. Comes from the server
/// (or a bundled example), never from the bundle's own claims about itself.
struct MiniAppManifest: Codable {
    var id: String
    var name: String
    var version: String = "1.0.0"
    var sdk: String = "0.1.0"
    var permissions: [String] = []
    var tagline: String = ""
    var description: String = ""
    var category: String = "Utilities"
    var screenshots: [String] = []
}

/// What the host needs to start a Mini App.
struct MiniAppPackage: Identifiable, Hashable {
    let manifest: MiniAppManifest
    /// The Mini App's built bundle (already fetched/verified by the caller).
    let bundle: String
    /// Fixed at init, NOT recomputed per access — a computed `id` that
    /// generates a fresh UUID every time it's read is a real bug for
    /// `.navigationDestination(item:)`/`.fullScreenCover(item:)`: SwiftUI
    /// reads `id` repeatedly to decide whether the presented item changed
    /// identity, and a value that answers differently each time it's asked
    /// breaks that comparison. One id, set once, for this launch.
    let id = UUID().uuidString

    static func == (l: MiniAppPackage, r: MiniAppPackage) -> Bool { l.id == r.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

/// A prompt the Mini App asked Alline to show. Alline draws it — never the
/// Mini App, precisely so a Mini App can never fake a system dialog.
struct MiniAppPrompt: Identifiable {
    let id = UUID()
    let requestID: Int
    let title: String?
    let message: String
    let confirmLabel: String
    let cancelLabel: String?
}

/// Failure carrying a protocol error code the Mini App can branch on.
struct MiniAppFailure: Error {
    let code: String
    let message: String
}

@MainActor
protocol MiniAppHostDelegate: AnyObject {
    func miniAppDidChangeTitle(_ title: String)
    func miniAppDidRequestPrompt(_ prompt: MiniAppPrompt)
    func miniAppDidRequestPermission(_ permission: String)
    func miniAppDidFault(_ reason: String)
    func miniAppDidClose()
}

/// Runs one Mini App: owns the hidden WKWebView, the JS bridge, the UI tree,
/// and every permission/storage/API decision. THE SECURITY BOUNDARY — every
/// call is re-checked here regardless of what the guest JS claims.
@MainActor
@Observable
final class MiniAppHost: NSObject {
    let pkg: MiniAppPackage
    let tree = MiniAppTree()
    weak var delegate: MiniAppHostDelegate?

    private(set) var title: String
    private var webView: WKWebView?
    private let username: String
    private let dark: Bool

    /// Permissions the user has granted THIS session. Not persisted —
    /// matches Android, which re-asks each time the Mini App is opened.
    private var granted: [String: Bool] = [:]
    /// Calls parked while the user answers a permission prompt, replayed
    /// once they do.
    private var awaitingPermission: [String: [(requestID: Int, api: String, args: [Any])]] = [:]
    private var askedFor: Set<String> = []

    /// Per-Mini-App, per-user storage. A Mini App can never see another's keys.
    private var storeDefaults: UserDefaults? {
        UserDefaults(suiteName: "alline_miniapp_\(pkg.manifest.id)_\(username)")
    }

    init(pkg: MiniAppPackage, username: String, dark: Bool) {
        self.pkg = pkg
        self.username = username
        self.dark = dark
        self.title = pkg.manifest.name
        super.init()
    }

    // MARK: - Lifecycle

    /// Builds the sandbox WKWebView and starts loading it. Called from
    /// `MiniAppWebViewContainer.makeUIView`, NOT from `.task` — a `WKWebView`
    /// that is never actually inserted into a view hierarchy does not
    /// reliably run its JavaScript at all (unlike Android's `WebView`, which
    /// is fine fully detached). Android's screen mounts its WebView at zero
    /// size inside the Compose tree for exactly this reason; this is the
    /// same thing, expressed as a `UIViewRepresentable`.
    func makeWebView() -> WKWebView {
        let controller = WKUserContentController()
        controller.add(WeakScriptMessageHandler(self), name: "allineNative")
        controller.add(WeakScriptMessageHandler(self), name: "allineRender")
        controller.addUserScript(WKUserScript(
            source: bridgeShim(),
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        ))

        let config = WKWebViewConfiguration()
        config.userContentController = controller
        // No persistent storage, no cookies shared with anything real.
        config.websiteDataStore = .nonPersistent()
        config.mediaTypesRequiringUserActionForPlayback = .all

        let view = WKWebView(frame: .zero, configuration: config)
        view.isOpaque = false
        view.backgroundColor = .clear
        webView = view

        guard let runtimeJS = MiniAppAssets.runtimeJS else {
            delegate?.miniAppDidFault("Mini App runtime is missing from this build.")
            return view
        }
        let html = """
        <!doctype html><html><head><meta charset="utf-8"></head><body>
        <script>\(runtimeJS.replacingOccurrences(of: "</script", with: "<\\/script"))</script>
        <script>AllineRuntime.startHeadless();</script>
        </body></html>
        """
        view.loadHTMLString(html, baseURL: nil)
        return view
    }

    func stop() {
        webView?.evaluateJavaScript("window.__allineStop && window.__allineStop()")
        webView?.configuration.userContentController.removeAllScriptMessageHandlers()
        webView = nil
    }

    // MARK: - The JS-facing shim
    //
    // Defines `window.AllineNative` and `window.AllineRender` as plain JS
    // objects whose methods either return a value already known at inject
    // time, or forward to native via `postMessage`. This is the ENTIRE
    // adaptation needed to run the shared runtime/SDK on iOS — nothing in
    // `miniapps/runtime` or `miniapps/sdk` had to change.

    private func bridgeShim() -> String {
        let manifestJSON = (try? String(data: JSONEncoder().encode(pkg.manifest), encoding: .utf8)) ?? "{}"
        let contextJSON = """
        {"platform":"ios","theme":"\(dark ? "dark" : "light")","language":"\(Locale.current.language.languageCode?.identifier ?? "en")","insets":{"top":0,"bottom":0,"left":0,"right":0}}
        """
        let sdkBundle = MiniAppAssets.sdkJS ?? ""
        let appBundle = pkg.bundle

        func jsString(_ s: String) -> String {
            let data = try? JSONSerialization.data(withJSONObject: [s])
            let arr = data.flatMap { String(data: $0, encoding: .utf8) } ?? "[\"\"]"
            return String(arr.dropFirst().dropLast())
        }

        return """
        window.__allineGranted = new Set();
        window.__allineGrant = function(permission, allowed) {
          if (allowed) window.__allineGranted.add(permission);
          else window.__allineGranted.delete(permission);
        };
        window.AllineNative = {
          manifest: function() { return \(jsString(manifestJSON)); },
          sdkBundle: function() { return \(jsString(sdkBundle)); },
          appBundle: function() { return \(jsString(appBundle)); },
          context: function() { return \(jsString(contextJSON)); },
          isGranted: function(permission) { return window.__allineGranted.has(permission); },
          invoke: function(id, api, argsJson) {
            window.webkit.messageHandlers.allineNative.postMessage({ t: 'invoke', id: id, api: api, args: argsJson });
          },
          requestPermission: function(id, permission) {
            window.webkit.messageHandlers.allineNative.postMessage({ t: 'requestPermission', id: id, permission: permission });
          },
          close: function() {
            window.webkit.messageHandlers.allineNative.postMessage({ t: 'close' });
          }
        };
        window.AllineRender = {
          patch: function(json) {
            window.webkit.messageHandlers.allineRender.postMessage({ t: 'patch', json: json });
          },
          call: function(id, api, argsJson) {
            window.webkit.messageHandlers.allineRender.postMessage({ t: 'call', id: id, api: api, args: argsJson });
          },
          ready: function(sdk) {
            window.webkit.messageHandlers.allineRender.postMessage({ t: 'ready', sdk: sdk });
          },
          fault: function(reason) {
            window.webkit.messageHandlers.allineRender.postMessage({ t: 'fault', reason: reason });
          }
        };
        """
    }

    private func evaluate(_ js: String) {
        webView?.evaluateJavaScript(js)
    }

    // MARK: - Message dispatch (from `allineNative` / `allineRender` handlers)

    fileprivate func handleNative(_ body: [String: Any]) {
        guard let type = body["t"] as? String else { return }
        switch type {
        case "invoke":
            guard let id = (body["id"] as? NSNumber)?.intValue,
                  let api = body["api"] as? String,
                  let argsJSON = body["args"] as? String
            else { return }
            invoke(requestID: id, api: api, argsJSON: argsJSON)
        case "requestPermission":
            guard let id = (body["id"] as? NSNumber)?.intValue, let permission = body["permission"] as? String
            else { return }
            requestPermission(requestID: id, permission: permission)
        case "close":
            delegate?.miniAppDidClose()
        default:
            break
        }
    }

    fileprivate func handleRender(_ body: [String: Any]) {
        guard let type = body["t"] as? String else { return }
        switch type {
        case "ready":
            let sdk = body["sdk"] as? String ?? ""
            onReady(sdk)
        case "patch":
            guard let json = body["json"] as? String else { return }
            onPatch(json)
        case "call":
            guard let id = (body["id"] as? NSNumber)?.intValue,
                  let api = body["api"] as? String,
                  let argsJSON = body["args"] as? String
            else { return }
            invoke(requestID: id, api: api, argsJSON: argsJSON)
        case "fault":
            let reason = body["reason"] as? String ?? "unknown fault"
            delegate?.miniAppDidFault(reason)
        default:
            break
        }
    }

    private func onReady(_ sdk: String) {
        // Refuse a bundle built for an SDK this build cannot render, loudly,
        // rather than drawing three quarters of an interface.
        guard sdk.split(separator: ".").first == MiniAppRegistry.sdkVersion.split(separator: ".").first else {
            delegate?.miniAppDidFault("Mini App targets Alline SDK \(sdk), this Alline supports \(MiniAppRegistry.sdkVersion)")
            return
        }
        let grantedNow = pkg.manifest.permissions.filter { granted[$0] == true }
        let grantedJSON = (try? String(data: JSONEncoder().encode(grantedNow), encoding: .utf8)) ?? "[]"
        let initJSON = """
        {"granted":\(grantedJSON),"context":{"platform":"ios","theme":"\(dark ? "dark" : "light")","language":"\(Locale.current.language.languageCode?.identifier ?? "en")","insets":{"top":0,"bottom":0,"left":0,"right":0}}}
        """
        evaluate("window.__allineInit && window.__allineInit(\(jsQuote(initJSON)))")
    }

    private func onPatch(_ json: String) {
        guard let data = json.data(using: .utf8),
              let array = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]]
        else {
            delegate?.miniAppDidFault("malformed patch batch")
            return
        }
        do {
            try tree.apply(array)
        } catch {
            // A rejected batch means the guest and the host no longer agree
            // on the tree. Tearing down beats rendering against a model
            // neither believes in.
            delegate?.miniAppDidFault("\(error)")
        }
    }

    /// Send a UI event (button tap, field change, ...) back into the guest.
    func sendEvent(nodeID: Int, event: String, payload: [String: Any?]) {
        let cleaned = payload.mapValues { $0 ?? NSNull() }
        let json = (try? JSONSerialization.data(withJSONObject: cleaned)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        evaluate("window.__allineEvent && window.__allineEvent(\(nodeID), \(jsQuote(event)), \(jsQuote(json)))")
    }

    // MARK: - Permissions

    private func requestPermission(requestID: Int, permission: String) {
        guard pkg.manifest.permissions.contains(permission) else {
            resolve(requestID, ok: true, value: "false")
            return
        }
        if let already = granted[permission] {
            resolve(requestID, ok: true, value: already ? "true" : "false")
            return
        }
        delegate?.miniAppDidRequestPermission(permission)
    }

    /// The user answered a permission prompt shown from `MiniAppScreen`.
    func grant(_ permission: String, allowed: Bool) {
        granted[permission] = allowed
        evaluate("window.__allineGrant && window.__allineGrant(\(jsQuote(permission)), \(allowed))")
        let queued = awaitingPermission.removeValue(forKey: permission) ?? []
        for call in queued { dispatchChecked(requestID: call.requestID, api: call.api, args: call.args) }
    }

    // MARK: - API dispatch — THE SECURITY BOUNDARY
    //
    // Three independent checks, re-evaluated every single call and never
    // cached in the guest: the API exists in this SDK, the approved
    // manifest declared the permission, and the user grants it right now.

    private func invoke(requestID: Int, api: String, argsJSON: String) {
        let args = (try? JSONSerialization.jsonObject(with: Data(argsJSON.utf8)) as? [Any]) ?? []

        guard MiniAppRegistry.exists(api) else {
            fail(requestID, code: "unknown_api", message: "Alline.\(api) does not exist in SDK \(MiniAppRegistry.sdkVersion).")
            return
        }
        dispatchChecked(requestID: requestID, api: api, args: args)
    }

    private func dispatchChecked(requestID: Int, api: String, args: [Any]) {
        if let needed = MiniAppRegistry.permission(for: api) {
            guard pkg.manifest.permissions.contains(needed) else {
                fail(requestID, code: "permission_not_declared",
                     message: "Alline.\(api) needs the \"\(needed)\" permission, which this Mini App did not declare.")
                return
            }
            switch granted[needed] {
            case .some(true):
                break
            case .some(false):
                fail(requestID, code: "permission_denied", message: "The user did not allow \"\(needed)\".")
                return
            case .none:
                // Queue the call and ask. Replayed once the user answers, so
                // the Mini App never sees a spurious failure just for asking.
                awaitingPermission[needed, default: []].append((requestID, api, args))
                if askedFor.insert(needed).inserted { delegate?.miniAppDidRequestPermission(needed) }
                return
            }
        }

        // UI.alert / UI.confirm resolve only once the user answers, so they
        // go to the delegate rather than completing inline — Alline draws
        // them, which is why they're APIs and not components a Mini App
        // could imitate.
        if api == "UI.alert" || api == "UI.confirm" {
            promptFor(requestID: requestID, api: api, args: args)
            return
        }

        do {
            let value = try dispatch(api: api, args: args)
            resolve(requestID, ok: true, value: value)
        } catch let failure as MiniAppFailure {
            fail(requestID, code: failure.code, message: failure.message)
        } catch {
            fail(requestID, code: "failed", message: "Alline.\(api) failed.")
        }
    }

    private func promptFor(requestID: Int, api: String, args: [Any]) {
        let options = args.count > 1 ? args[1] as? [String: Any] : nil
        let confirming = api == "UI.confirm"
        let title = (options?["title"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let confirmLabel = (options?[confirming ? "confirm" : "button"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "OK"
        let cancelLabel: String? = confirming
            ? ((options?["cancel"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "Cancel")
            : nil
        delegate?.miniAppDidRequestPrompt(MiniAppPrompt(
            requestID: requestID,
            title: title,
            message: (args.first as? String) ?? "",
            confirmLabel: confirmLabel,
            cancelLabel: cancelLabel
        ))
    }

    /// The user answered a `UI.alert`/`UI.confirm` dialog.
    func resolvePrompt(_ prompt: MiniAppPrompt, confirmed: Bool) {
        // alert resolves to null; confirm resolves to the answer.
        let value = prompt.cancelLabel == nil ? "null" : (confirmed ? "true" : "false")
        resolve(prompt.requestID, ok: true, value: value)
    }

    /// Returns the result already encoded as a JSON string fragment.
    private func dispatch(api: String, args: [Any]) throws -> String {
        switch api {
        case "User.getUserId": return jsQuote(scopedUserID())
        case "User.getUsername": return jsQuote(username)
        case "User.getDisplayName": return jsQuote(MyProfileState.shared.nameOr(username))
        case "User.getAvatar":
            let avatar = MyProfileState.shared.avatarOr(nil)
            return avatar.map(jsQuote) ?? "null"
        case "User.getLanguage": return jsQuote(Locale.current.language.languageCode?.identifier ?? "en")
        case "User.getTheme": return jsQuote(dark ? "dark" : "light")

        case "Storage.get":
            let key = storageKey(args)
            guard let raw = storeDefaults?.string(forKey: key) else { return "null" }
            return raw
        case "Storage.set":
            let key = storageKey(args)
            let value = args.count > 1 ? args[1] : nil
            let encoded = jsonValue(value)
            guard encoded.utf8.count <= Self.maxValueBytes else {
                throw MiniAppFailure(code: "failed", message: "That value is too large to store.")
            }
            storeDefaults?.set(encoded, forKey: key)
            return "null"
        case "Storage.remove":
            storeDefaults?.removeObject(forKey: storageKey(args))
            return "null"
        case "Storage.keys":
            let keys = storeDefaults?.dictionaryRepresentation().keys.map { $0 } ?? []
            let data = (try? JSONSerialization.data(withJSONObject: keys)).flatMap { String(data: $0, encoding: .utf8) }
            return data ?? "[]"

        case "UI.setTitle":
            let newTitle = (args.first as? String) ?? ""
            title = newTitle
            delegate?.miniAppDidChangeTitle(newTitle)
            return "null"
        case "UI.close":
            delegate?.miniAppDidClose()
            return "null"

        default:
            throw MiniAppFailure(code: "failed", message: "Alline.\(api) is not available on iOS yet.")
        }
    }

    private func storageKey(_ args: [Any]) -> String {
        String(((args.first as? String) ?? "").prefix(256))
    }

    /// Per-Mini-App scoped id: the same person is a different id in a
    /// different Mini App, so two developers cannot correlate their users.
    private func scopedUserID() -> String {
        let raw = "\(pkg.manifest.id)|\(username)"
        let digest = SHA256.hash(data: Data(raw.utf8))
        return digest.prefix(16).map { String(format: "%02x", $0) }.joined()
    }

    private func jsonValue(_ v: Any?) -> String {
        switch v {
        case nil, is NSNull: return "null"
        case let s as String: return jsQuote(s)
        default:
            guard let v, let data = try? JSONSerialization.data(withJSONObject: v) else { return "null" }
            return String(data: data, encoding: .utf8) ?? "null"
        }
    }

    private func fail(_ requestID: Int, code: String, message: String) {
        let payload = "{\"code\":\(jsQuote(code)),\"message\":\(jsQuote(message))}"
        resolve(requestID, ok: false, value: payload)
    }

    /// Send a result back into the guest. `value` is a JSON string fragment.
    private func resolve(_ requestID: Int, ok: Bool, value: String) {
        evaluate("window.__allineResolve && window.__allineResolve(\(requestID), \(ok), \(jsQuote(value)))")
    }

    private func jsQuote(_ s: String) -> String {
        let data = (try? JSONSerialization.data(withJSONObject: [s])) ?? Data()
        let arr = String(data: data, encoding: .utf8) ?? "[\"\"]"
        return String(arr.dropFirst().dropLast())
    }

    private static let maxValueBytes = 256 * 1024
}

/// `WKScriptMessageHandler` retains its target strongly by default, which
/// would keep `MiniAppHost` (and its WKWebView) alive forever since the
/// content controller belongs to the very WKWebView the host owns. This
/// breaks the cycle the same way Android's WebView teardown does.
private final class WeakScriptMessageHandler: NSObject, WKScriptMessageHandler {
    private weak var target: MiniAppHost?
    init(_ target: MiniAppHost) { self.target = target }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? [String: Any] else { return }
        Task { @MainActor in
            switch message.name {
            case "allineNative": self.target?.handleNative(body)
            case "allineRender": self.target?.handleRender(body)
            default: break
            }
        }
    }
}

/// Mounts the sandbox WKWebView at zero size inside the real view hierarchy
/// — required for it to actually run its JavaScript, not just cosmetic.
/// `MiniAppScreen` places this in its body; nothing about it is ever shown.
struct MiniAppWebViewContainer: UIViewRepresentable {
    let host: MiniAppHost

    func makeUIView(context: Context) -> WKWebView { host.makeWebView() }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
