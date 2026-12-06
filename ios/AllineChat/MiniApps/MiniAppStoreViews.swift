//
//  MiniAppStoreViews.swift
//  AllineChat
//
//  The Mini App store surfaces: the Discover rail and the product page.
//  Port of Android's `MiniAppStore.kt` — modelled on the App Store's shape:
//  a big square artwork card with the action pill beneath it in a
//  horizontally scrolling rail, and a product page led by an identity row,
//  stats, screenshots and a description.
//

import SwiftUI

// MARK: - Section header

struct MiniAppSectionHeader: View {
    let title: String
    var onTap: (() -> Void)? = nil

    var body: some View {
        Button {
            onTap?()
        } label: {
            HStack(spacing: 6) {
                Text(title)
                    .font(.system(size: 22, weight: .bold, design: .rounded))
                    .foregroundStyle(.primary)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.secondary)
                Spacer()
            }
        }
        .buttonStyle(.plain)
        .disabled(onTap == nil)
        .padding(.horizontal, 20)
        .padding(.vertical, 10)
    }
}

// MARK: - Card

private let cardSize: CGFloat = 168

/// A big square artwork card with a title and an action pill beneath it —
/// the same shape a community card uses, so a Mini App reads as the same
/// kind of thing on the shelf, exactly as apps and games do in the App Store.
struct MiniAppStoreCard: View {
    let entry: MiniAppEntry
    let installed: Bool
    let onAction: () -> Void
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 28, style: .continuous)
                        .fill(Color(uiColor: .tertiarySystemGroupedBackground))
                    if let icon = entry.icon, let url = URL(string: icon) {
                        CachedAsyncImage(url: url, maxPixel: cardSize * 2) { phase in
                            if case .success(let image) = phase {
                                image.resizable().aspectRatio(contentMode: .fill)
                                    .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
                            } else {
                                Color.clear
                            }
                        }
                    } else {
                        AvatarView(name: entry.name, size: 84)
                    }
                }
                .frame(width: cardSize, height: cardSize)

                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(entry.name)
                            .font(.system(size: 15, weight: .bold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Text(entry.tagline.isEmpty ? entry.category : entry.tagline)
                            .font(.system(size: 13))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 8)
                    MiniAppStorePill(label: installed ? "Open" : "Get", action: onAction)
                }
            }
            .frame(width: cardSize)
        }
        .buttonStyle(.plain)
    }
}

/// The small grey capsule the App Store uses for GET / OPEN.
struct MiniAppStorePill: View {
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label.uppercased())
                .font(.system(size: 13, weight: .heavy, design: .rounded))
                .foregroundStyle(Color.accentColor)
                .padding(.horizontal, 18)
                .padding(.vertical, 7)
        }
        .buttonStyle(.plain)
        .background(Capsule().fill(Color(uiColor: .tertiarySystemGroupedBackground)))
    }
}

// MARK: - Store rail (for DiscoverView)

struct MiniAppStoreRail: View {
    let entries: [MiniAppEntry]
    let installed: Set<String>
    let onOpen: (MiniAppEntry) -> Void
    let onShow: (MiniAppEntry) -> Void
    let onGet: (MiniAppEntry) -> Void

    var body: some View {
        if !entries.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                MiniAppSectionHeader(title: "Mini Apps")
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 16) {
                        ForEach(entries) { entry in
                            MiniAppStoreCard(
                                entry: entry,
                                installed: installed.contains(entry.id),
                                onAction: {
                                    if installed.contains(entry.id) { onOpen(entry) } else { onGet(entry) }
                                },
                                onTap: { onShow(entry) }
                            )
                        }
                    }
                    .padding(.horizontal, 20)
                }
            }
        }
    }
}

// MARK: - Product page

/// A Mini App's product page: identity, action, stats, previews, description.
///
/// Ratings render from real data only. Where the server has none yet, the
/// page says so rather than inventing stars — a store that shows fabricated
/// ratings is worse than one that admits it has none.
struct MiniAppDetailScreen: View {
    let entry: MiniAppEntry
    let installed: Bool
    let onGet: () -> Void
    let onOpen: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                identityRow
                statsStrip
                if !entry.screenshots.isEmpty {
                    screenshotsRail
                } else {
                    noScreenshots
                }
                aboutSection
                reviewsSection
            }
            .padding(.top, 20)
            .padding(.bottom, 40)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle("")
        .navigationBarTitleDisplayMode(.inline)
        // This page is a real `NavigationStack` push destination, so it
        // already gets the system's own native back button for free — no
        // custom one needed, and adding one just duplicated it.
    }

    private var identityRow: some View {
        HStack(alignment: .top, spacing: 16) {
            ZStack {
                RoundedRectangle(cornerRadius: 26, style: .continuous)
                    .fill(Color(uiColor: .tertiarySystemGroupedBackground))
                if let icon = entry.icon, let url = URL(string: icon) {
                    CachedAsyncImage(url: url, maxPixel: 220) { phase in
                        if case .success(let image) = phase {
                            image.resizable().aspectRatio(contentMode: .fill)
                                .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                        } else {
                            Color.clear
                        }
                    }
                } else {
                    AvatarView(name: entry.name, size: 64)
                }
            }
            .frame(width: 110, height: 110)

            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name)
                    .font(.system(size: 22, weight: .heavy, design: .rounded))
                Text(entry.tagline.isEmpty ? entry.category : entry.tagline)
                    .font(.system(size: 14))
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
                Spacer(minLength: 12)
                HStack(spacing: 10) {
                    MiniAppStorePill(label: installed ? "Open" : "Get") { installed ? onOpen() : onGet() }
                    Text(installed ? "Added to Chats" : "Free")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
            }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 22)
    }

    private var statsStrip: some View {
        HStack(spacing: 0) {
            statColumn(
                label: "RATINGS",
                value: entry.rating.map { String(format: "%.1f", $0) } ?? "—",
                caption: entry.rating != nil ? "out of 5" : "Not yet rated"
            )
            Spacer()
            statColumn(label: "VERSION", value: entry.version, caption: "Alline SDK")
            Spacer()
            statColumn(
                label: "PERMISSIONS",
                value: "\(entry.permissions.count)",
                caption: entry.permissions.isEmpty ? "None" : entry.permissions.sorted().joined(separator: ", ")
            )
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 24)
    }

    private func statColumn(label: String, value: String, caption: String) -> some View {
        VStack(spacing: 4) {
            Text(label)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Text(value)
                .font(.system(size: 20, weight: .heavy, design: .rounded))
                .lineLimit(1)
            Text(caption)
                .font(.system(size: 10))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .lineLimit(2)
        }
        .frame(width: 104)
    }

    private var screenshotsRail: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 12) {
                ForEach(entry.screenshots, id: \.self) { shot in
                    RoundedRectangle(cornerRadius: 22, style: .continuous)
                        .fill(Color(uiColor: .tertiarySystemGroupedBackground))
                        .frame(width: 240, height: 500)
                        .overlay {
                            if let url = URL(string: shot) {
                                CachedAsyncImage(url: url, maxPixel: 700) { phase in
                                    if case .success(let image) = phase {
                                        image.resizable().aspectRatio(contentMode: .fill)
                                    } else {
                                        Color.clear
                                    }
                                }
                                .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                            }
                        }
                }
            }
            .padding(.horizontal, 20)
        }
        .padding(.bottom, 26)
    }

    private var noScreenshots: some View {
        RoundedRectangle(cornerRadius: 22, style: .continuous)
            .fill(
                LinearGradient(
                    colors: [Color(uiColor: .tertiarySystemGroupedBackground), Color(uiColor: .secondarySystemGroupedBackground)],
                    startPoint: .top, endPoint: .bottom
                )
            )
            .frame(height: 160)
            .overlay {
                Text("No previews yet")
                    .font(.system(size: 14))
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 26)
    }

    private var aboutSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("About")
                .font(.system(size: 20, weight: .bold, design: .rounded))
            Text(entry.description.isEmpty ? "The developer hasn't written a description yet." : entry.description)
                .font(.system(size: 15))
                .lineSpacing(4)
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 26)
    }

    private var reviewsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Ratings & Reviews")
                .font(.system(size: 20, weight: .bold, design: .rounded))
            Text(entry.ratingCount > 0 ? "\(entry.ratingCount) people rated \(entry.name)." : "Be the first to rate \(entry.name).")
                .font(.system(size: 14))
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .center)
                .multilineTextAlignment(.center)
                .padding(20)
                .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
        }
        .padding(.horizontal, 20)
    }
}
