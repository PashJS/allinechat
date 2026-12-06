//
//  LiquidGlassStyles.swift
//  AllineChat
//
//  Apple-native Liquid Glass helpers for iOS 26+.
//
//  We do NOT fake glassmorphism with manual blurs / overlays / borders.
//  iOS 26 ships proper Liquid Glass via `.glassEffect(...)`, which the
//  system renders with the correct refraction, dynamic translucency,
//  adaptive highlights, and luminance handling. We just route through
//  it with a consistent API.
//

import SwiftUI

// MARK: - Public modifiers

extension View {
    /// Standard Liquid Glass capsule chrome — the recipe used by the
    /// login buttons, the toggle, the back-button. Matches the
    /// Android `LiquidButton` shape (a Capsule pill).
    func liquidGlassCapsule(tint: Color? = nil) -> some View {
        modifier(LiquidGlassCapsuleModifier(tint: tint))
    }

    /// Generic shape-based glass surface. Used for sheets / banners /
    /// non-pill surfaces that still want the same material.
    func liquidGlassSurface<S: Shape>(shape: S, tint: Color? = nil) -> some View {
        modifier(LiquidGlassSurfaceModifier(shape: shape, tint: tint))
    }
}

private struct LiquidGlassCapsuleModifier: ViewModifier {
    let tint: Color?
    func body(content: Content) -> some View {
        // `.glassEffect()` alone does not reliably extend the tappable area
        // to the full visual shape — its glass bleed can render larger than
        // its real hit-test frame, so a button can look like a big capsule
        // but only respond right at the un-bled content. `.contentShape()`
        // pins the actual hit region to the shape we drew, every time.
        if let tint {
            content.glassEffect(.regular.tint(tint).interactive(), in: Capsule()).contentShape(Capsule())
        } else {
            content.glassEffect(.regular.interactive(), in: Capsule()).contentShape(Capsule())
        }
    }
}

private struct LiquidGlassSurfaceModifier<S: Shape>: ViewModifier {
    let shape: S
    let tint: Color?
    func body(content: Content) -> some View {
        if let tint {
            content.glassEffect(.regular.tint(tint), in: shape).contentShape(shape)
        } else {
            content.glassEffect(.regular, in: shape).contentShape(shape)
        }
    }
}

// MARK: - Button styles

/// Liquid Glass primary action button — the equivalent of Android's
/// `LiquidButton` with `tint = Color(0xFF007AFF)`. Adopts the system's
/// `.buttonStyle(.glassProminent)` so spring scale / haptics / focus
/// rings all come from UIKit's button infrastructure.
struct LiquidPrimaryButtonStyle: ButtonStyle {
    var tint: Color = .accentColor
    var enabled: Bool = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(.body, design: .rounded, weight: .semibold))
            .foregroundStyle(.white)
            .frame(minHeight: 48)
            .padding(.horizontal, 22)
            .glassEffect(
                enabled
                    ? .regular.tint(tint).interactive()
                    : .regular.tint(.gray.opacity(0.4)).interactive(),
                in: Capsule()
            )
            .contentShape(Capsule())
            .scaleEffect(configuration.isPressed ? 0.97 : 1.0)
            .animation(.spring(response: 0.28, dampingFraction: 0.7), value: configuration.isPressed)
    }
}

/// Secondary glass button — white-tinted (matches the Android
/// `Create Account` button). Foreground is dark on a near-white glass
/// surface so it reads as "this is also clickable but not the primary
/// action".
struct LiquidSecondaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(.body, design: .rounded, weight: .medium))
            .foregroundStyle(.primary)
            .frame(minHeight: 48)
            .padding(.horizontal, 22)
            .glassEffect(.regular.interactive(), in: Capsule())
            .contentShape(Capsule())
            .scaleEffect(configuration.isPressed ? 0.97 : 1.0)
            .animation(.spring(response: 0.28, dampingFraction: 0.7), value: configuration.isPressed)
    }
}

// MARK: - Text field

/// Liquid-glass text field used across the login flow. Mirrors the
/// Android `MiniLiquidTextField` look-and-feel: a wide, centered pill
/// with placeholder + cursor, glass background, and a subtle inner
/// content padding.
struct LiquidTextField: View {
    let placeholder: String
    @Binding var text: String
    var isSecure: Bool = false
    var keyboard: UIKeyboardType = .default
    var autocapitalization: TextInputAutocapitalization = .never
    var submitLabel: SubmitLabel = .next
    var onSubmit: (() -> Void)? = nil

    @FocusState private var isFocused: Bool

    var body: some View {
        HStack(spacing: 0) {
            Group {
                if isSecure {
                    SecureField(placeholder, text: $text)
                } else {
                    TextField(placeholder, text: $text)
                }
            }
            .textInputAutocapitalization(autocapitalization)
            .keyboardType(keyboard)
            .submitLabel(submitLabel)
            .focused($isFocused)
            .onSubmit { onSubmit?() }
            .font(.system(.body, design: .rounded))
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
        }
        .padding(.vertical, 14)
        .padding(.horizontal, 20)
        .frame(maxWidth: 360)
        .glassEffect(.regular.interactive(), in: Capsule())
        .contentShape(Capsule())
        .onTapGesture { isFocused = true }
        .animation(.smooth(duration: 0.25), value: isFocused)
    }
}

// MARK: - Background

/// Soft animated background used behind the login screen. Provides
/// real spatial frequency for the glass surfaces above to refract,
/// without being so busy it competes for attention.
struct LiquidLoginBackground: View {
    @State private var animate = false

    var body: some View {
        GeometryReader { geo in
            ZStack {
                LinearGradient(
                    colors: [
                        Color(red: 0.96, green: 0.97, blue: 1.00),
                        Color(red: 0.92, green: 0.95, blue: 1.00),
                        Color(red: 0.98, green: 0.94, blue: 1.00),
                    ],
                    startPoint: animate ? .topLeading : .bottomTrailing,
                    endPoint: animate ? .bottomTrailing : .topLeading
                )
                .ignoresSafeArea()

                // Two soft orbs that drift around — give the glass
                // something interesting to bend.
                Circle()
                    .fill(Color(red: 0.45, green: 0.55, blue: 1.00).opacity(0.35))
                    .frame(width: geo.size.width * 0.7)
                    .blur(radius: 80)
                    .offset(
                        x: animate ? -geo.size.width * 0.25 : geo.size.width * 0.20,
                        y: animate ? -geo.size.height * 0.30 : -geo.size.height * 0.15
                    )

                Circle()
                    .fill(Color(red: 1.00, green: 0.55, blue: 0.80).opacity(0.30))
                    .frame(width: geo.size.width * 0.6)
                    .blur(radius: 90)
                    .offset(
                        x: animate ? geo.size.width * 0.30 : -geo.size.width * 0.15,
                        y: animate ? geo.size.height * 0.30 : geo.size.height * 0.20
                    )
            }
            .onAppear {
                withAnimation(.easeInOut(duration: 12).repeatForever(autoreverses: true)) {
                    animate = true
                }
            }
        }
        .ignoresSafeArea()
    }
}

// MARK: - Haptics

enum Haptics {
    @MainActor
    static func light() {
        let g = UIImpactFeedbackGenerator(style: .light)
        g.prepare()
        g.impactOccurred()
    }

    @MainActor
    static func selection() {
        let g = UISelectionFeedbackGenerator()
        g.prepare()
        g.selectionChanged()
    }

    @MainActor
    static func success() {
        let g = UINotificationFeedbackGenerator()
        g.prepare()
        g.notificationOccurred(.success)
    }

    @MainActor
    static func error() {
        let g = UINotificationFeedbackGenerator()
        g.prepare()
        g.notificationOccurred(.error)
    }
}
