//
//  PlusStore.swift
//  AllineChat
//
//  Alline Plus subscriptions on iOS — Apple In-App Purchase via StoreKit 2.
//
//  Purchase path:
//    Product.purchase(options: [.appAccountToken(accountUuid)]) → verified
//    Transaction → send its `jwsRepresentation` to POST /billing/v1/apple/verify
//    → the SERVER verifies the JWS (full x5c chain to the pinned Apple root,
//    bundle + product + account checks) and flips entitlement → every signed-in
//    device unlocks instantly via the 'plus:status' socket event.
//
//  The client NEVER decides entitlement. StoreKit's local verification only
//  gates whether a transaction is worth sending to the backend. Renewals,
//  billing-retry, grace periods, cancellations and refunds reach the backend
//  directly through App Store Server Notifications V2.
//
//  Store setup (App Store Connect): auto-renewable subscription with product
//  id `chat.alline.plus.monthly` at $6.99/month (see BILLING.md).
//

import Foundation
import StoreKit
import CryptoKit

// MARK: - Backend models (tolerant decoding, like ChatModels)

/// GET /billing/v1/subscription — the server-verified subscription state.
struct PlusStatus: Codable {
    let plus: Bool
    let state: String
    let provider: String?
    let until: Double
    let willRenew: Bool

    init(plus: Bool = false, state: String = "none", provider: String? = nil,
         until: Double = 0, willRenew: Bool = false) {
        self.plus = plus; self.state = state; self.provider = provider
        self.until = until; self.willRenew = willRenew
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        plus = (try? c.decode(Bool.self, forKey: .plus)) ?? false
        state = (try? c.decode(String.self, forKey: .state)) ?? "none"
        provider = (try? c.decodeIfPresent(String.self, forKey: .provider)) ?? nil
        until = (try? c.decode(Double.self, forKey: .until)) ?? 0
        willRenew = (try? c.decode(Bool.self, forKey: .willRenew)) ?? false
    }
}

// MARK: - Billing endpoints

extension NetworkAPI {

    func getPlusStatus(token: String) async -> PlusStatus {
        await getJSON(path: "/billing/v1/subscription", query: [], token: token,
                      defaultValue: PlusStatus())
    }

    /// Server-side verification of a StoreKit 2 signed transaction.
    /// Returns (status, errorCode) — errorCode is e.g. "wrong_account",
    /// "invalid_receipt", "billing_unavailable", "network".
    func verifyAppleTransaction(jws: String, token: String) async -> (PlusStatus?, String?) {
        await postBilling(path: "/billing/v1/apple/verify",
                          body: ["signedTransaction": jws], token: token)
    }

    /// Restore: re-verify a signed transaction, or (nil) provider-agnostic re-sync.
    func restorePlus(jws: String?, token: String) async -> PlusStatus? {
        var body: [String: Any] = [:]
        if let jws { body["signedTransaction"] = jws }
        let (st, _) = await postBilling(path: "/billing/v1/restore", body: body, token: token)
        return st
    }

    private func postBilling(path: String, body: [String: Any], token: String) async -> (PlusStatus?, String?) {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (data, resp) = try await session.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? -1
            if (200...299).contains(code), let st = try? decoder.decode(PlusStatus.self, from: data) {
                return (st, nil)
            }
            let err = ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["error"] as? String
            return (nil, err ?? "http_\(code)")
        } catch {
            return (nil, "network")
        }
    }
}

// MARK: - Store

@MainActor
@Observable
final class PlusStore {
    static let shared = PlusStore()
    static let productId = "chat.alline.plus.monthly"

    var product: Product?
    var status = PlusStatus()
    var busy = false
    /// Last user-presentable result ("Subscription restored ✦", errors, …).
    var message: String?

    private let api = NetworkAPI()
    private var updatesTask: Task<Void, Never>?
    private var token = ""
    private var username = ""

    /// Deterministic per-account UUID sent as `appAccountToken`, so the server
    /// can prove which Alline account a purchase belongs to. MUST match the
    /// server's accountUuid(): sha256("alline:"+usernameLc) → first 16 bytes,
    /// with UUID version/variant bits stamped.
    static func accountUuid(for username: String) -> UUID {
        let digest = SHA256.hash(data: Data("alline:\(username.trimmingCharacters(in: .whitespaces).lowercased())".utf8))
        var b = [UInt8](digest.prefix(16))
        b[6] = (b[6] & 0x0f) | 0x50
        b[8] = (b[8] & 0x3f) | 0x80
        return UUID(uuid: (b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
                           b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]))
    }

    /// Call once per signed-in session: loads product + status and installs the
    /// Transaction.updates listener (renewals, Ask-to-Buy completions, revokes
    /// delivered while the app runs).
    func start(username: String, token: String) {
        self.username = username
        self.token = token
        Task { await refresh() }
        Task { self.product = try? await Product.products(for: [Self.productId]).first }
        updatesTask?.cancel()
        updatesTask = Task { [weak self] in
            for await update in Transaction.updates {
                await self?.handle(update: update)
            }
        }
    }

    func refresh() async {
        status = await api.getPlusStatus(token: token)
    }

    /// The socket pushed 'plus:status' — apply without a round-trip.
    func apply(json: [String: Any]) {
        status = PlusStatus(
            plus: json["plus"] as? Bool ?? false,
            state: json["state"] as? String ?? "none",
            provider: json["provider"] as? String,
            until: (json["until"] as? NSNumber)?.doubleValue ?? 0,
            willRenew: json["willRenew"] as? Bool ?? false
        )
    }

    func purchase() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        var product = self.product
        if product == nil { product = try? await Product.products(for: [Self.productId]).first }
        guard let product else {
            message = "Subscriptions aren't available right now — try again later."
            return
        }
        self.product = product
        do {
            let result = try await product.purchase(options: [.appAccountToken(Self.accountUuid(for: username))])
            switch result {
            case .success(let verification):
                await deliver(verification)
            case .pending:
                // Ask to Buy / SCA — the transaction lands in Transaction.updates.
                message = "Purchase pending approval — Plus unlocks automatically once it completes."
            case .userCancelled:
                break
            @unknown default:
                break
            }
        } catch {
            message = "Purchase failed: \(error.localizedDescription)"
        }
    }

    /// Restore purchases: sync with the App Store, re-send every current
    /// entitlement to the backend, then fall through to a provider-agnostic
    /// server re-sync (covers Paddle subscriptions bought on other platforms).
    func restore() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        try? await AppStore.sync()
        var restored = false
        for await entitlement in Transaction.currentEntitlements {
            guard case .verified(let txn) = entitlement, txn.productID == Self.productId else { continue }
            let (st, _) = await api.verifyAppleTransaction(jws: entitlement.jwsRepresentation, token: token)
            if let st, st.plus { status = st; restored = true }
        }
        if !restored, let st = await api.restorePlus(jws: nil, token: token) {
            status = st
            restored = st.plus
        }
        message = restored ? "Subscription restored ✦" : "No previous purchases found for this account."
    }

    /// A transaction arrived outside an explicit purchase() call — renewal,
    /// approved Ask-to-Buy, resubscribe, or revocation.
    private func handle(update: VerificationResult<StoreKit.Transaction>) async {
        await deliver(update)
    }

    /// Send a verified transaction to the backend; finish it only once the
    /// server gave a DEFINITIVE answer (success or permanent rejection).
    /// Network/server failures leave it unfinished so StoreKit re-delivers it
    /// on next launch and no paid purchase is ever lost.
    private func deliver(_ verification: VerificationResult<StoreKit.Transaction>) async {
        guard case .verified(let txn) = verification else {
            message = "Purchase could not be verified."
            return
        }
        guard txn.productID == Self.productId else { await txn.finish(); return }
        let (st, err) = await api.verifyAppleTransaction(jws: verification.jwsRepresentation, token: token)
        if let st {
            status = st
            if st.plus { message = "You're all set ✦ Alline Plus is active." }
            await txn.finish()
        } else if let err, err != "network", !err.hasPrefix("http_5"), err != "billing_unavailable" {
            // Permanent rejection (wrong_account / invalid_receipt) — stop retrying.
            message = err == "wrong_account"
                ? "This purchase belongs to a different Alline account."
                : "Purchase verification failed (\(err))."
            await txn.finish()
        }
    }
}

// MARK: - View

import SwiftUI

/// Settings → Account → Alline Plus. Payment-focused screen: price from the
/// App Store product, subscribe / restore / manage, live verified status.
struct AllinePlusView: View {
    @Environment(AppState.self) private var appState
    @State private var store = PlusStore.shared
    @State private var showManageSheet = false

    private var priceLine: String {
        if let p = store.product { return "\(p.displayPrice)/month" }
        return "$6.99/month"
    }

    var body: some View {
        Form {
            Section {
                VStack(spacing: 8) {
                    Text("✦")
                        .font(.system(size: 52))
                        .foregroundStyle(
                            LinearGradient(colors: [Color(red: 0, green: 0.24, blue: 1), Color(red: 0.87, green: 0, blue: 1)],
                                           startPoint: .bottomLeading, endPoint: .topTrailing)
                        )
                    Text("Alline Plus")
                        .font(.title.weight(.heavy))
                        .foregroundStyle(
                            LinearGradient(colors: [Color(red: 0, green: 0.24, blue: 1), Color(red: 0.87, green: 0, blue: 1)],
                                           startPoint: .leading, endPoint: .trailing)
                        )
                    Text("1 TB storage, HD calls & exclusive perks.\n\(priceLine), cancel anytime.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
                .listRowBackground(Color.clear)
            }

            if store.status.plus {
                Section("SUBSCRIPTION") {
                    LabeledContent("Status") {
                        Text(store.status.state == "trialing" ? "Free trial"
                             : store.status.state == "grace" ? "Payment issue (grace period)"
                             : "Active ✦")
                        .foregroundStyle(.secondary)
                    }
                    LabeledContent(store.status.willRenew ? "Renews" : "Ends") {
                        Text(Date(timeIntervalSince1970: store.status.until / 1000),
                             style: .date)
                        .foregroundStyle(.secondary)
                    }
                    if let provider = store.status.provider {
                        LabeledContent("Billed via") {
                            Text(provider == "apple" ? "App Store"
                                 : provider == "paddle" ? "Card (Paddle)"
                                 : provider == "google" ? "Google Play" : provider)
                            .foregroundStyle(.secondary)
                        }
                    }
                    if store.status.provider == "apple" {
                        Button("Manage Subscription") { showManageSheet = true }
                    }
                }
            } else {
                Section {
                    Button {
                        Task { await store.purchase() }
                    } label: {
                        HStack {
                            Spacer()
                            if store.busy { ProgressView().padding(.trailing, 6) }
                            Text("Subscribe for \(priceLine)").bold()
                            Spacer()
                        }
                    }
                    .disabled(store.busy)
                }
            }

            Section {
                Button("Restore Purchases") {
                    Task { await store.restore() }
                }
                .disabled(store.busy)
            } footer: {
                Text("Payment is charged to your Apple Account. The subscription renews automatically unless cancelled at least 24 hours before the end of the period. Manage or cancel in Settings → Apple Account → Subscriptions.")
            }
        }
        .navigationTitle("Alline Plus")
        .navigationBarTitleDisplayMode(.inline)
        .manageSubscriptionsSheet(isPresented: $showManageSheet)
        .task {
            if let user = appState.currentUser, let token = appState.authToken {
                store.start(username: user.username, token: token)
            }
        }
        .alert("Alline Plus", isPresented: .init(
            get: { store.message != nil },
            set: { if !$0 { store.message = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(store.message ?? "")
        }
    }
}
