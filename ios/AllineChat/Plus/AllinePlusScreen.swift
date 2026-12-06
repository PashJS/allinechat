//
//  AllinePlusScreen.swift
//  AllineChat
//
//  Settings → Account → Alline Plus. Direct port of Android's AllinePlus.kt —
//  same copy, same 15 perks in the same order, same Phosphor glyphs, same
//  metrics (chip 38×38 @ r11, icon 20, title 15.5 / subtitle 12.5, dividers
//  inset 66, card r24, pill 58 @ r29, popup r28).
//
//  One deliberate difference: purchasing. Android goes through Play Billing or
//  a Paddle checkout in the browser; on iOS a digital subscription MUST use
//  StoreKit, so the pill drives PlusStore's StoreKit 2 flow. Everything the
//  user sees is the same; only the payment sheet behind it differs, because
//  App Review requires it.
//

import SwiftUI
import StoreKit

// MARK: - Perks (order and copy verbatim from AllinePlus.kt:66-82)

private struct PlusBenefit: Identifiable {
    let icon: String
    let title: String
    let subtitle: String
    var id: String { title }
}

private let plusBenefits: [PlusBenefit] = [
    .init(icon: PhosphorIconData.hardDrives, title: "Up to 1 TB of storage",
          subtitle: "100× more space for your photos, videos and files"),
    .init(icon: PhosphorIconData.sealCheck, title: "Exclusive Plus badge",
          subtitle: "A unique ✦ badge next to your name, everywhere"),
    .init(icon: PhosphorIconData.cloudArrowUp, title: "No upload limits",
          subtitle: "Send full-quality media with no size caps"),
    .init(icon: PhosphorIconData.lightning, title: "Turbo uploads",
          subtitle: "Push heavy files at the highest speed"),
    .init(icon: PhosphorIconData.videoCamera, title: "HD calls",
          subtitle: "Sharper video and crystal-clear voice"),
    .init(icon: PhosphorIconData.palette, title: "Deeper customization",
          subtitle: "Exclusive themes, app icons and wallpapers"),
    .init(icon: PhosphorIconData.usersThree, title: "Up to 1,000 channels & groups",
          subtitle: "Build and join ten times more communities"),
    .init(icon: PhosphorIconData.userSwitch, title: "Unlimited accounts",
          subtitle: "Add as many accounts as you want, switch instantly"),
    .init(icon: PhosphorIconData.smiley, title: "Animated emoji",
          subtitle: "Emoji that move, react and celebrate in chat"),
    .init(icon: PhosphorIconData.eyeSlash, title: "Incognito texting",
          subtitle: "Read and type with no receipts or typing indicators"),
    .init(icon: PhosphorIconData.currencyDollar, title: "Paid messages",
          subtitle: "Set a fee others pay to message you"),
    .init(icon: PhosphorIconData.waveform, title: "Voice message transcripts",
          subtitle: "Turn any voice message into readable text"),
    .init(icon: PhosphorIconData.headset, title: "Priority support",
          subtitle: "Skip the queue at Alline Advice"),
    .init(icon: PhosphorIconData.rocketLaunch, title: "Early access",
          subtitle: "Try new Alline features before anyone else"),
    .init(icon: PhosphorIconData.gift, title: "Gift Alline Plus",
          subtitle: "Give 5 friends a free week of Plus"),
]

// MARK: - Screen

struct AllinePlusScreen: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @State private var store = PlusStore.shared
    @State private var showManageSheet = false
    @State private var popup: PlusPopup?

    private var plusActive: Bool { store.status.plus }

    private var priceLabel: String {
        if let p = store.product { return "Subscribe for \(p.displayPrice)/mo" }
        return "Subscribe for $6.99/mo"
    }

    var body: some View {
        ZStack {
            Color(uiColor: .systemGroupedBackground).ignoresSafeArea()

            ScrollView {
                VStack(spacing: 0) {
                    hero
                    sectionLabel
                    benefitsCard
                    footnote
                }
                .padding(.horizontal, 20)
                .padding(.top, 8)
                .padding(.bottom, 170)
            }

            VStack { Spacer(); pinnedFooter }
        }
        .navigationTitle("Alline Plus")
        .navigationBarTitleDisplayMode(.inline)
        .manageSubscriptionsSheet(isPresented: $showManageSheet)
        .task {
            if let user = appState.currentUser, let token = appState.authToken {
                store.start(username: user.username, token: token)
            }
        }
        .onChange(of: store.message) { _, msg in
            guard let msg, !msg.isEmpty else { return }
            popup = PlusPopup(title: plusActive ? "You're all set ✦" : "Alline Plus", message: msg)
            store.message = nil
        }
        .overlay { if let popup { popupOverlay(popup) } }
    }

    // MARK: hero

    private var hero: some View {
        VStack(spacing: 0) {
            AllinePlusMark(size: 96)
            Spacer().frame(height: 14)
            Text("Alline Plus")
                .font(.system(size: 32, weight: .heavy))
                .kerning(-0.8)
                .foregroundStyle(
                    LinearGradient(colors: PlusBrand.gradient, startPoint: .leading, endPoint: .trailing)
                )
            Spacer().frame(height: 6)
            Text("More space, more style, more power —\neverything Alline, turned up.")
                .font(.system(size: 13.5))
                .foregroundStyle(.primary.opacity(0.5))
                .multilineTextAlignment(.center)
                .lineSpacing(19 - 13.5)
        }
        .frame(maxWidth: .infinity)
    }

    private var sectionLabel: some View {
        HStack {
            Text("WHAT'S INCLUDED")
                .font(.system(size: 12, weight: .semibold))
                .kerning(0.6)
                .foregroundStyle(.primary.opacity(0.4))
            Spacer()
        }
        .padding(.leading, 8)
        .padding(.top, 26)
        .padding(.bottom, 8)
    }

    private var benefitsCard: some View {
        VStack(spacing: 0) {
            ForEach(Array(plusBenefits.enumerated()), id: \.element.id) { index, benefit in
                PlusBenefitRow(
                    benefit: benefit,
                    index: index,
                    lastIndex: plusBenefits.count - 1
                )
                if index < plusBenefits.count - 1 {
                    Divider()
                        .frame(height: 0.5)
                        .padding(.leading, 66)
                }
            }
        }
        .padding(.vertical, 4)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(Color(uiColor: .secondarySystemGroupedBackground))
        )
    }

    private var footnote: some View {
        Text("Renews automatically at $6.99/month until cancelled. Cancel anytime in Settings. Prices may vary by region; taxes may apply.")
            .font(.system(size: 11.5))
            .foregroundStyle(.primary.opacity(0.35))
            .multilineTextAlignment(.center)
            .lineSpacing(16 - 11.5)
            .padding(.top, 14)
            .padding(.horizontal, 12)
    }

    // MARK: pinned footer

    private var pinnedFooter: some View {
        VStack(spacing: 0) {
            if let line = statusLine {
                Text(line)
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(Color.accentColor)
                    .multilineTextAlignment(.center)
                    .padding(.bottom, 8)
            }
            SubscribePill(label: store.busy ? "Working…"
                          : plusActive ? "Manage subscription" : priceLabel) {
                if plusActive { openManage() } else { Task { await store.purchase() } }
            }
            Button {
                Task { await store.restore() }
            } label: {
                Text("Restore purchases")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.primary.opacity(0.45))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 4)
            }
            .buttonStyle(.plain)
            .padding(.top, 10)
        }
        .padding(.horizontal, 20)
        .padding(.top, 26)
        .padding(.bottom, 10)
        .background(
            LinearGradient(
                stops: [
                    .init(color: Color(uiColor: .systemGroupedBackground).opacity(0), location: 0),
                    .init(color: Color(uiColor: .systemGroupedBackground).opacity(0.9), location: 0.5),
                    .init(color: Color(uiColor: .systemGroupedBackground), location: 1),
                ],
                startPoint: .top, endPoint: .bottom
            )
            .ignoresSafeArea(edges: .bottom)
        )
    }

    /// Same three states the Android footer shows.
    private var statusLine: String? {
        guard plusActive else { return nil }
        let date = Date(timeIntervalSince1970: store.status.until / 1000)
        let text = date.formatted(.dateTime.month(.abbreviated).day().year())
        if store.status.state == "grace" {
            return "✦ Plus active — payment issue, update it before \(text)"
        }
        return "✦ Plus active — " + (store.status.willRenew ? "renews \(text)" : "ends \(text)")
    }

    private func openManage() {
        switch store.status.provider {
        case "apple": showManageSheet = true
        case "google":
            popup = PlusPopup(title: "Managed on Android",
                              message: "This subscription is billed through Google Play. Manage it from the Play Store on your Android device.")
        case "paddle":
            popup = PlusPopup(title: "Managed by card",
                              message: "This subscription is billed by card through Paddle. Manage it from the billing portal on the web.")
        case "promo":
            popup = PlusPopup(title: "Promo access",
                              message: "Promo access — it simply runs out, nothing to manage.")
        default:
            showManageSheet = true
        }
    }

    // MARK: popup

    private func popupOverlay(_ content: PlusPopup) -> some View {
        ZStack {
            Color.black.opacity(0.45)
                .ignoresSafeArea()
                .onTapGesture { popup = nil }

            VStack(spacing: 0) {
                AllinePlusMark(size: 54)
                Spacer().frame(height: 14)
                Text(content.title)
                    .font(.system(size: 20, weight: .heavy))
                    .kerning(-0.4)
                Spacer().frame(height: 6)
                Text(content.message)
                    .font(.system(size: 13.5))
                    .foregroundStyle(.primary.opacity(0.55))
                    .multilineTextAlignment(.center)
                    .lineSpacing(19 - 13.5)
                Spacer().frame(height: 18)
                Button { popup = nil } label: {
                    Text("Got it")
                        .font(.system(size: 15.5, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background(
                            Capsule().fill(
                                LinearGradient(colors: PlusBrand.gradient,
                                               startPoint: .leading, endPoint: .trailing)
                            )
                        )
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 24)
            .background(
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(Color(uiColor: .secondarySystemGroupedBackground))
            )
            .padding(.horizontal, 36)
            .transition(.scale(scale: 0.86).combined(with: .opacity))
        }
        .animation(.spring(response: 0.34, dampingFraction: 0.65), value: popup != nil)
    }
}

private struct PlusPopup: Equatable {
    let title: String
    let message: String
}

// MARK: - Perk row

private struct PlusBenefitRow: View {
    let benefit: PlusBenefit
    let index: Int
    let lastIndex: Int

    /// Chip colour drifts blue→magenta down the list, echoing the logo.
    private var base: Color {
        PlusBrand.lerp(PlusBrand.start, PlusBrand.end,
                       lastIndex == 0 ? 0 : Double(index) / Double(lastIndex))
    }

    var body: some View {
        HStack(spacing: 0) {
            PhosphorIcon(data: benefit.icon, size: 20)
                .foregroundStyle(.white)
                .frame(width: 38, height: 38)
                .background(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .fill(LinearGradient(
                            colors: [PlusBrand.lerp(base, .white, 0.14), base],
                            startPoint: .top, endPoint: .bottom
                        ))
                )
            Spacer().frame(width: 14)
            VStack(alignment: .leading, spacing: 1) {
                Text(benefit.title)
                    .font(.system(size: 15.5, weight: .semibold))
                    .kerning(-0.2)
                    .fixedSize(horizontal: false, vertical: true)
                Text(benefit.subtitle)
                    .font(.system(size: 12.5))
                    .foregroundStyle(.primary.opacity(0.45))
                    .lineSpacing(16 - 12.5)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .padding(.leading, 14)
        .padding(.trailing, 16)
        .padding(.vertical, 11)
    }
}

// MARK: - Subscribe pill

private struct SubscribePill: View {
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                Capsule().fill(
                    LinearGradient(colors: PlusBrand.gradient,
                                   startPoint: .leading, endPoint: .trailing)
                )
                // A soft light streak sweeps across every few seconds.
                TimelineView(.animation) { timeline in
                    let t = timeline.date.timeIntervalSinceReferenceDate
                    // 3.5 s cycle (Android: 3 s tween + 500 ms delay).
                    let phase = (t.truncatingRemainder(dividingBy: 3.5)) / 3.0
                    let x = min(max(phase, 0), 1)
                    GeometryReader { geo in
                        Capsule()
                            .fill(
                                LinearGradient(
                                    stops: [
                                        .init(color: .white.opacity(0), location: 0),
                                        .init(color: .white.opacity(0.22), location: 0.5),
                                        .init(color: .white.opacity(0), location: 1),
                                    ],
                                    startPoint: .leading, endPoint: .trailing
                                )
                            )
                            .frame(width: geo.size.width * 0.34)
                            .offset(x: -geo.size.width * 0.34 + x * (geo.size.width * 1.34))
                    }
                }
                .clipShape(Capsule())
                .allowsHitTesting(false)

                Text(label)
                    .font(.system(size: 17, weight: .bold))
                    .kerning(-0.2)
                    .foregroundStyle(.white)
            }
            .frame(height: 58)
        }
        .buttonStyle(.plain)
    }
}
