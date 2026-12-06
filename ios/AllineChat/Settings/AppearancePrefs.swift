//
//  AppearancePrefs.swift
//  AllineChat
//
//  The Personalization page's TEXT and MOTION & EFFECTS switches, and the
//  one place the rest of the app reads them.
//
//  Every one of these used to be decorative: the rows wrote to
//  UserDefaults and nothing ever read the value back, so "Reduce motion"
//  and "Bold text" were switches that did nothing at all. They are applied
//  centrally — at the root, via `personalized()` — rather than being
//  threaded through every view, so a screen can't quietly opt out by
//  forgetting to check them.
//
//  Deliberately NOT here: the system's own Reduce Motion / Bold Text /
//  Increase Contrast accessibility settings. Those already apply globally
//  through SwiftUI's environment. These are the app's own switches, and
//  they turn the behaviour ON when the system's is off — never off when
//  the system's is on, which would override an accessibility need.
//

import SwiftUI

enum AppearancePrefs {
    static let textSizeKey       = "set.personalization.slider.Text size"
    static let cornerRadiusKey   = "set.personalization.slider.Corner radius"
    static let boldTextKey       = "set.personalization.Bold text"
    static let liquidGlassKey    = "set.personalization.Liquid glass effects"
    static let reduceMotionKey   = "set.personalization.Reduce motion"
    static let reduceTransKey    = "set.personalization.Reduce transparency"
    static let increaseContrastKey = "set.personalization.Increase contrast"

    private static func bool(_ key: String, _ def: Bool) -> Bool {
        UserDefaults.standard.object(forKey: key) as? Bool ?? def
    }
    private static func double(_ key: String, _ def: Double) -> Double {
        UserDefaults.standard.object(forKey: key) as? Double ?? def
    }

    static var textSize: Double        { double(textSizeKey, 16) }
    static var cornerRadius: Double    { double(cornerRadiusKey, 20) }
    static var boldText: Bool          { bool(boldTextKey, false) }
    static var liquidGlass: Bool       { bool(liquidGlassKey, true) }
    static var reduceMotion: Bool      { bool(reduceMotionKey, false) }
    static var reduceTransparency: Bool { bool(reduceTransKey, false) }
    static var increaseContrast: Bool  { bool(increaseContrastKey, false) }

    /// Glass is only drawn when BOTH switches allow it. "Reduce
    /// transparency" is the accessibility-shaped one and wins.
    static var glassAllowed: Bool { liquidGlass && !reduceTransparency }

    /// Slider is 12…24 against a 16pt baseline, so this scales the whole
    /// type ramp rather than any single label.
    static var textScale: CGFloat { CGFloat(textSize) / 16.0 }
}

// MARK: - Central application

private struct PersonalizedModifier: ViewModifier {
    // @AppStorage so a flipped switch redraws immediately instead of on the
    // next cold launch.
    @AppStorage(AppearancePrefs.boldTextKey) private var boldText = false
    @AppStorage(AppearancePrefs.reduceMotionKey) private var reduceMotion = false
    // Battery → "Reduce animations" is the same behaviour reached from a
    // different page; either switch alone is enough to turn it on.
    @AppStorage("set.battery.Reduce animations") private var batteryReduceMotion = false
    @AppStorage(AppearancePrefs.textSizeKey) private var textSize: Double = 16

    func body(content: Content) -> some View {
        content
            // Only ever ADDS boldness; never clears the system's own setting.
            .environment(\.legibilityWeight, boldText ? .bold : nil)
            // Scales the entire type ramp from the Text size slider.
            .environment(\.dynamicTypeSize, Self.dynamicSize(for: textSize))
            // Kills implicit animations app-wide, which is what "minimize
            // animations" has to mean to be worth having.
            .transaction { t in
                if reduceMotion || batteryReduceMotion { t.animation = nil }
            }
    }

    /// Map the 12…24 slider onto the nearest Dynamic Type step. Using the
    /// real type sizes (rather than a raw scaleEffect) keeps layout,
    /// truncation and accessibility behaviour correct.
    private static func dynamicSize(for pt: Double) -> DynamicTypeSize {
        switch pt {
        case ..<13: return .xSmall
        case ..<14.5: return .small
        case ..<15.5: return .medium
        case ..<17.5: return .large
        case ..<19: return .xLarge
        case ..<21: return .xxLarge
        default: return .xxxLarge
        }
    }
}

extension View {
    /// Applies the app's own Personalization settings. Put this at the root
    /// so nothing has to remember to honour them.
    func personalized() -> some View { modifier(PersonalizedModifier()) }

    /// Liquid Glass that respects "Liquid glass effects" and "Reduce
    /// transparency" — falls back to a solid fill when either is off.
    @ViewBuilder
    func adaptiveGlass<S: Shape>(_ shape: S, fallback: Color = Color(uiColor: .secondarySystemBackground)) -> some View {
        if AppearancePrefs.glassAllowed {
            self.glassEffect(.regular, in: shape)
        } else {
            self.background(shape.fill(fallback))
        }
    }
}
