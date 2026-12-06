//
//  ProfileHeader.swift
//  AllineChat
//
//  Port of Android's pull-to-expand profile header (YouPage.kt:571-982).
//
//  Every constant is taken from `rememberProfileHeaderState`, not invented:
//
//    max avatar        112      collapse range   112 (= max avatar)
//    max stretch       150      viewer trigger    70
//    drag factor      0.55      settle threshold  50% of max stretch
//    nudge ramp    pull/0.35    expand ramp   (pull-0.35)/0.35
//    circle        112 - collapse + 28×nudge
//    expanded height   62% of screen height
//    collapsed top gap safe-area top + 20      bottom gap 66
//
//  One element simply grows: the circle nudges larger over the first part of
//  the pull, then opens into a rectangle of the SAME picture, corner radius
//  running from half-width (a circle by definition) to 0. There is no second
//  layout to cross-fade to — that's what makes it read as one movement.
//

import SwiftUI

// MARK: - State

@MainActor
@Observable
final class ProfileHeaderState {
    // Geometry constants, verbatim from the Android original.
    static let maxAvatar: CGFloat = 112
    static let maxStretch: CGFloat = 150
    static let collapseRange: CGFloat = 112
    static let viewerTrigger: CGFloat = 70
    static let dragFactor: CGFloat = 0.55

    /// How far the photo has been pulled open, 0…maxStretch.
    var stretch: CGFloat = 0
    /// How far the page has scrolled the circle away, 0…collapseRange.
    var collapse: CGFloat = 0
    /// Pull accumulated AFTER the photo latched open — opens the viewer.
    var extraPull: CGFloat = 0
    var viewerOpen = false

    /// Armed only once the photo has latched open and the finger has lifted, so
    /// one long pull opens the header and stops there.
    private var viewerArmed = false
    /// Fires the light tick exactly once per pull.
    private var hapticArmed = true

    var collapsible = true
    var topGap: CGFloat = 20
    var bottomGap: CGFloat = 66

    // MARK: derived

    var collapseFraction: CGFloat { min(max(collapse / Self.collapseRange, 0), 1) }
    private var pull: CGFloat { min(max(stretch / Self.maxStretch, 0), 1) }
    private var nudge: CGFloat { min(max(pull / 0.35, 0), 1) }
    /// 0 until the pull passes 35%, then ramps to 1 by 70%.
    var expandFraction: CGFloat { min(max((pull - 0.35) / 0.35, 0), 1) }

    var circle: CGFloat { max(Self.maxAvatar - collapse, 0) + 28 * nudge }

    func expandedHeight(screen: CGSize) -> CGFloat { screen.height * 0.62 }

    func photoWidth(screen: CGSize) -> CGFloat {
        lerp(circle, screen.width, expandFraction)
    }
    func photoHeight(screen: CGSize) -> CGFloat {
        lerp(circle, expandedHeight(screen: screen), expandFraction)
    }
    var photoCorner: CGFloat { lerp(circle / 2, 0, expandFraction) }

    func headerHeight(screen: CGSize, safeTop: CGFloat) -> CGFloat {
        lerp(safeTop + topGap + circle + bottomGap, expandedHeight(screen: screen), expandFraction)
    }
    func photoTopOffset(safeTop: CGFloat) -> CGFloat {
        // Collapsed, `safeTop + topGap` below wherever this header's own
        // container origin is. Fully expanded, exactly at that origin (0) —
        // reaching the container's true top edge, which is the physical
        // screen top (behind the Dynamic Island) precisely when the caller
        // has made ITS container ignore the top safe area too (the peer
        // profile page does; the You tab's own ScrollView does not, so its
        // "origin" is already the safe-area line and this still behaves
        // exactly as it always did there).
        lerp(safeTop + topGap, 0, expandFraction)
    }

    private func lerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat { a + (b - a) * t }

    // MARK: gesture

    /// Feed the live drag translation while the scroll view sits at the top.
    /// Mirrors Android's `onPreScroll`: downward drag grows the photo (damped
    /// by 0.55), upward drag gives it back before the page scrolls.
    func drag(_ dy: CGFloat, atTop: Bool) {
        if dy < 0 {
            extraPull = 0
            if stretch > 0 {
                stretch = max(0, stretch + dy)
                if stretch == 0 { hapticArmed = true }
            } else if collapsible {
                collapse = min(Self.collapseRange, collapse - dy)
            }
            return
        }
        guard dy > 0 else { return }
        if collapse > 0 {
            collapse = max(0, collapse - dy)
            return
        }
        guard atTop else { return }
        if stretch >= Self.maxStretch {
            guard viewerArmed else { return }
            extraPull += dy
            if !viewerOpen, extraPull >= Self.viewerTrigger {
                viewerOpen = true
                Haptics.success()
            }
        } else {
            if stretch == 0, hapticArmed {
                Haptics.selection()
                hapticArmed = false
            }
            stretch = min(Self.maxStretch, stretch + dy * Self.dragFactor)
        }
    }

    /// Finger lifted: settle to whichever end is nearer, and arm the viewer only
    /// if we settled open.
    func settle() {
        extraPull = 0
        guard stretch > 0 else { return }
        let target: CGFloat = stretch >= Self.maxStretch * 0.5 ? Self.maxStretch : 0
        withAnimation(.spring(response: 0.42, dampingFraction: 0.82)) {
            stretch = target
        }
        if target == 0 { hapticArmed = true }
        viewerArmed = target == Self.maxStretch
    }

    /// Collapse the photo back down (closing the viewer, leaving the tab).
    func reset() {
        withAnimation(.spring(response: 0.4, dampingFraction: 0.85)) {
            stretch = 0
        }
        extraPull = 0
        viewerArmed = false
        hapticArmed = true
    }
}

// MARK: - Header

struct ProfileExpandingHeader<MusicLine: View, Placeholder: View>: View {
    @Bindable var header: ProfileHeaderState
    let avatarURL: String?
    let name: String
    let handle: String
    let bio: String
    let onPhotoTap: () -> Void
    var onNameTap: (() -> Void)?
    /// Circle-only decoration: the story ring.
    var showRing: Bool = false
    /// Optional line under the @handle — the peer's presence on someone
    /// else's profile (Android passes `PeerPresenceLine` here). Composed
    /// twice, same as `musicLine`: under the collapsed handle on a plain
    /// background, and again in the expanded photo's overlay. Costs nothing
    /// when absent; widen `header.bottomGap` when you use it.
    var subtitle: ((Bool) -> AnyView)?
    /// Safe-area top to lay out against.
    ///
    /// The block's outer height has to be known before the `GeometryReader`
    /// runs, so it falls back to the window's inset — but inside a ScrollView
    /// that has already consumed the safe area the proxy reports 0, and the
    /// frame then reserves ~50pt the content never draws into. That phantom
    /// gap lands under the song pill. Pass 0 when this header sits in a
    /// safe-area-respecting scroll view; leave nil to keep the old behaviour.
    var safeTopOverride: CGFloat?
    @ViewBuilder let placeholder: () -> Placeholder
    /// Composed twice — once over the open photo (white on glass) and once
    /// below it collapsed. Only ever one is visible.
    @ViewBuilder let musicLine: (Bool) -> MusicLine

    /// Derived straight from the header's own state rather than tracked as
    /// separate `@State` flipped by `.onChange` — `onChange` only fires on a
    /// TRANSITION, never for the value a view already has the first time it
    /// appears. A header that mounts (or remounts, e.g. after a sheet dismiss
    /// recreates this subview) already fully expanded would then never flip
    /// its tracked flag, and the name/handle/song overlay would silently
    /// never draw — leaving a bare photo with nothing on it.
    private func overlayVisible(_ expand: CGFloat) -> Bool { expand >= 0.985 }

    var body: some View {
        GeometryReader { proxy in
            // WIDTH has to be the real container width, not the device's:
            // on iPad this header sits in a NavigationSplitView content
            // column that's much narrower than the full screen, and sizing
            // the photo off `UIScreen.main.bounds.width` made it balloon
            // out to the FULL IPAD WIDTH and bleed past the column's own
            // bounds when pulled open. HEIGHT still comes from the device,
            // not the proxy — `expandedHeight` wants "62% of the screen",
            // which should track the real screen even though this column
            // is narrower than it, not shrink because the column is.
            let screen = CGSize(width: proxy.size.width, height: UIScreen.main.bounds.height)
            let safeTop = safeTopOverride ?? proxy.safeAreaInsets.top
            content(screen: screen, safeTop: safeTop)
        }
        .frame(height: headerBlockHeight)
    }

    private var headerBlockHeight: CGFloat {
        let screen = UIScreen.main.bounds.size
        let safeTop = safeTopOverride ?? UIApplication.shared.safeAreaTop
        let e = header.expandFraction
        // Photo + the collapsed song pill.
        return header.headerHeight(screen: screen, safeTop: safeTop)
            + (14 * (1 - e))                 // gap under the photo
            + (38 * (1 - e))                 // song pill
            + (10 + 28 * e)                  // margin before the info list
    }

    @ViewBuilder
    private func content(screen: CGSize, safeTop: CGFloat) -> some View {
        let expand = header.expandFraction
        let w = header.photoWidth(screen: screen)
        let h = header.photoHeight(screen: screen)

        VStack(spacing: 0) {
            ZStack(alignment: .top) {
                // The photo — one element that grows.
                photo(width: w, height: h, expand: expand)
                    .offset(y: header.photoTopOffset(safeTop: safeTop))

                // Collapsed name + handle under the circle.
                VStack(spacing: 0) {
                    Spacer()
                    collapsedName
                }
                .frame(height: header.headerHeight(screen: screen, safeTop: safeTop))
                .opacity(Double((1 - header.collapseFraction) * (1 - min(expand * 3, 1))))
            }
            .frame(maxWidth: .infinity)
            .frame(height: header.headerHeight(screen: screen, safeTop: safeTop))

            Spacer().frame(height: 14 * (1 - expand))

            // Hidden while expanded — the copy over the photo takes over. The
            // HEIGHT collapses too, not just the alpha, or an invisible pill
            // still occupies its full row.
            musicLine(false)
                .frame(height: 38 * (1 - expand))
                .clipped()
                .opacity(Double(1 - expand))

            // Grows as the photo opens: collapsed the song pill already
            // separates them, expanded there is nothing in between.
            Spacer().frame(height: 10 + 28 * expand)
        }
    }

    private func photo(width: CGFloat, height: CGFloat, expand: CGFloat) -> some View {
        ZStack {
            if let url = AvatarView.resolve(avatarURL) {
                CachedAsyncImage(url: url, maxPixel: 1600) { phase in
                    if case .success(let image) = phase {
                        image.resizable().scaledToFill()
                    } else {
                        placeholder()
                    }
                }
            } else {
                placeholder()
            }

            // Circular only, so it goes as the shape squares off.
            if showRing, expand < 0.999 {
                Circle()
                    .strokeBorder(
                        AngularGradient(
                            colors: [.accentColor, Color(hex: 0x34C759), Color(hex: 0xFF9500), .accentColor],
                            center: .center
                        ),
                        lineWidth: 3
                    )
                    .opacity(Double(1 - expand))
            }

            // Everything laid over the photo is composed only once it's fully
            // open, so none of it can be seen mid-drag.
            if overlayVisible(expand) {
                expandedOverlay(width: width)
            }
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: header.photoCorner, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: header.photoCorner, style: .continuous))
        .onTapGesture { onPhotoTap() }
    }

    /// The scrim the name sits on: a plain black gradient, not
    /// `.ultraThinMaterial` — a system material adapts to light/dark mode
    /// and in light mode renders as a LIGHT frosted blur, not a dark tint,
    /// which made the white text below silently invisible against it.
    ///
    /// `width` is passed in and used as a CONCRETE `.frame(width:)` for the
    /// text column rather than the more natural `.frame(maxWidth: .infinity,
    /// alignment: .leading)` / `ZStack(alignment: .bottomLeading)`. Both of
    /// those are the standard way to left-align content in a full-width
    /// overlay, and both are silently broken in this exact nested context —
    /// confirmed by bisection (a plain `Color`/`LinearGradient` fill always
    /// rendered; a `Text` positioned via ANY flexible/infinite horizontal
    /// sizing — `.frame(maxWidth: .infinity, alignment: .leading/.trailing)`,
    /// `ZStack(alignment: .leading/.bottomLeading)`, even an `HStack` with a
    /// trailing `Spacer()` — rendered nothing at all, while the identical
    /// `Text` given a concrete numeric `.frame(width:)` rendered correctly).
    /// A `width - 40` box centered in `width` (ZStack's default horizontal
    /// centering) lands its left edge at exactly the 20pt inset the design
    /// wants, with left-aligned content inside — so no `.infinity` or
    /// `Spacer` is needed anywhere in this view.
    private func expandedOverlay(width: CGFloat) -> some View {
        ZStack(alignment: .bottom) {
            LinearGradient(
                stops: [
                    .init(color: .black.opacity(0), location: 0),
                    .init(color: .black.opacity(0.05), location: 0.28),
                    .init(color: .black.opacity(0.20), location: 0.48),
                    .init(color: .black.opacity(0.42), location: 0.64),
                    .init(color: .black.opacity(0.62), location: 0.78),
                    .init(color: .black.opacity(0.80), location: 0.90),
                    .init(color: .black.opacity(0.88), location: 1),
                ],
                startPoint: .top, endPoint: .bottom
            )
            .allowsHitTesting(false)

            // Bottom-LEFT, like Android: name, username, presence, then the
            // song pill.
            VStack(alignment: .leading, spacing: 0) {
                Text(name)
                    .font(.system(size: 28, weight: .heavy))
                    .kerning(-0.5)
                    .foregroundStyle(.white)
                    .shadow(color: .black.opacity(0.25), radius: 8, y: 1)
                Text(handle)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(.white.opacity(0.7))
                    .padding(.top, 1)
                if let subtitle {
                    subtitle(true).padding(.top, 4)
                }
                if !bio.isEmpty {
                    Text(bio)
                        .font(.system(size: 15))
                        .foregroundStyle(.white.opacity(0.88))
                        .lineLimit(2)
                        .padding(.top, 5)
                }
                musicLine(true)
                    .padding(.top, 12)
            }
            .frame(width: width - 40, alignment: .leading)
            // Bio and the song pill are both optional — without them the
            // VStack is simply shorter. Since this whole block hangs from
            // the BOTTOM (the ZStack's alignment), a shorter block's TOP
            // (where name/handle/presence sit) lands further down, closer
            // to the bottom edge, than it does for a user who has both —
            // exactly the "name sinks when there's no bio/song" symptom.
            // A height floor pins name/handle/presence to the same spot
            // for everyone; bio/song simply have less reserved room to
            // grow into when they're absent, instead of moving the anchor.
            .frame(minHeight: 160, alignment: .top)
            .padding(.bottom, 22)
        }
    }

    private var collapsedName: some View {
        VStack(spacing: 0) {
            Text(name)
                .font(.system(size: 26, weight: .heavy))
                .kerning(-0.5)
                .foregroundStyle(.primary)
                .contentShape(Rectangle())
                .onTapGesture { onNameTap?() }
            Text(handle)
                .font(.system(size: 15))
                .foregroundStyle(.primary.opacity(0.45))
                .padding(.top, 2)
            if let subtitle {
                subtitle(false).padding(.top, 3)
            }
        }
        .frame(maxWidth: .infinity)
    }
}

// MARK: - Full-screen photo viewer

/// Drag to dismiss; the image follows the finger and the backdrop lightens
/// with it (YouPage.kt:989).
struct ProfilePhotoViewer: View {
    let avatarURL: String?
    let title: String
    let onClose: () -> Void

    @State private var offset: CGFloat = 0

    private var progress: CGFloat { min(abs(offset) / 300, 1) }

    var body: some View {
        ZStack {
            Color.black.opacity(Double(1 - progress * 0.7)).ignoresSafeArea()

            VStack(spacing: 0) {
                if let url = AvatarView.resolve(avatarURL) {
                    CachedAsyncImage(url: url, maxPixel: 2400) { phase in
                        if case .success(let image) = phase {
                            image.resizable().scaledToFit()
                        } else {
                            ProgressView().tint(.white)
                        }
                    }
                }
            }
            .offset(y: offset)
            .scaleEffect(1 - progress * 0.12)

            VStack {
                HStack {
                    Button(action: onClose) {
                        Image(systemName: "xmark")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(.black.opacity(0.4)))
                    }
                    .buttonStyle(.plain)
                    Spacer()
                    Text(title)
                        .font(.system(size: 15, weight: .semibold, design: .rounded))
                        .foregroundStyle(.white)
                    Spacer()
                    Color.clear.frame(width: 34, height: 34)
                }
                .padding(.horizontal, 14)
                .padding(.top, 8)
                Spacer()
            }
            .opacity(Double(1 - progress))
        }
        .gesture(
            DragGesture()
                .onChanged { offset = $0.translation.height }
                .onEnded { value in
                    if abs(value.translation.height) > 130 {
                        onClose()
                    } else {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.85)) { offset = 0 }
                    }
                }
        )
    }
}

// MARK: - Helpers

extension UIApplication {
    /// Safe-area top of the active window, for header maths outside a
    /// GeometryReader.
    var safeAreaTop: CGFloat {
        (connectedScenes.first as? UIWindowScene)?
            .windows.first(where: \.isKeyWindow)?
            .safeAreaInsets.top ?? 47
    }
}
