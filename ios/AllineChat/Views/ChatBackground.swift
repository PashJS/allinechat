//
//  ChatBackground.swift
//  AllineChat
//
//  Chat-screen background: Alline's own doodle pattern. Direct counterpart to
//  the Android `ChatDoodleBackground` (ChatDoodle.kt) — same tile, same
//  colours, same maths.
//
//  Built the way a pattern wallpaper is built everywhere it is done well:
//
//    1. a FILL — a soft four-colour "freeform" gradient (each colour is a blob
//       that fades with distance, not a straight sweep);
//    2. a PATTERN — a transparent tile whose only ink is line art
//       (Resources/alline_doodle@3x.png), used purely as a mask;
//    3. the two combined at an INTENSITY. In light mode the lines are a deeper
//       tone of whatever fill colour sits under them, so they read as a
//       watermark rather than as grey ink. In dark mode it inverts: the page is
//       black and the gradient shows only THROUGH the lines.
//
//  Every sent message steps the four colours one place round a ring
//  (`ChatDoodleMotion.shared.nudge()`), so the background drifts a little as
//  the conversation moves.
//
//  The artwork is original — drawn for Alline in tools/doodle/, where the tile
//  is generated. The Telegram patterns this screen once tiled were removed for
//  copyright reasons and are not coming back. See docs/DOODLE_BACKGROUND.md.
//

import SwiftUI
import UIKit

struct ChatBackground: View {
    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject private var motion = ChatDoodleMotion.shared

    var body: some View {
        let palette = colorScheme == .dark ? DoodlePalette.dark : DoodlePalette.light
        ZStack {
            if let fill = palette.fill {
                FreeformGradient(colors: fill, phase: motion.phase)
            } else {
                // True black, so OLED panels switch the pixels off.
                Color.black
            }
            if let tile = DoodleTile.image {
                FreeformGradient(colors: palette.line, phase: motion.phase)
                    .mask {
                        // Tiles at the image's point size (432 x 864), which is
                        // about one phone screen — the repeat only shows on iPad.
                        Image(uiImage: tile).resizable(resizingMode: .tile)
                    }
                    .opacity(palette.intensity)
            }
        }
        .ignoresSafeArea()
    }
}

/// Where the gradient is on its ring. One shared value, so every open chat
/// drifts together.
@MainActor
final class ChatDoodleMotion: ObservableObject {
    static let shared = ChatDoodleMotion()

    @Published private(set) var phase: Double = 0

    /// Call when the user sends a message: the gradient drifts one step.
    func nudge() {
        withAnimation(.easeInOut(duration: 0.7)) { phase += 1 }
    }
}

// MARK: - Palette

private struct DoodlePalette {
    /// The four fill colours, or nil for a flat black page.
    let fill: [SIMD3<Float>]?
    /// The four colours the pattern lines take.
    let line: [SIMD3<Float>]
    /// How strongly the lines show, 0...1.
    let intensity: Double

    private static func rgb(_ hex: UInt32) -> SIMD3<Float> {
        SIMD3(Float((hex >> 16) & 0xFF), Float((hex >> 8) & 0xFF), Float(hex & 0xFF)) / 255
    }

    // Cotton-candy pastels. Each line colour is its fill colour run through a
    // soft-light blend with black (per channel, c -> c²), which is what keeps
    // the lines tinted instead of grey.
    static let light = DoodlePalette(
        fill: [rgb(0xC9DBFF), rgb(0xE2D4FF), rgb(0xCFEFF5), rgb(0xFBD9EA)],
        line: [rgb(0x9EBCFF), rgb(0xC5AEFF), rgb(0xA8E0EC), rgb(0xF7B5D4)],
        intensity: 0.9
    )

    static let dark = DoodlePalette(
        fill: nil,
        line: [rgb(0x5B8DEF), rgb(0x9B7BFF), rgb(0x4FD1C5), rgb(0xF58FBF)],
        intensity: 0.38
    )
}

// MARK: - Tile

private enum DoodleTile {
    /// Loaded once. Nil if the PNG is missing from the bundle, in which case
    /// the gradient alone is shown — still a fine background.
    static let image: UIImage? = UIImage(named: "alline_doodle")
}

// MARK: - Freeform gradient

/// Four colours as blobs: each pixel is the average of the four, weighted by
/// how close it is to each colour's point (falling off as the fourth power,
/// which gives broad cores and soft seams). Rendered tiny and stretched with
/// interpolation — a gradient has no detail to lose.
///
/// `Animatable`, so a `withAnimation` change to `phase` redraws it every frame
/// with the in-between value.
private struct FreeformGradient: View, Animatable {
    let colors: [SIMD3<Float>]
    var phase: Double

    var animatableData: Double {
        get { phase }
        set { phase = newValue }
    }

    var body: some View {
        if let image = Self.render(colors: colors, phase: phase) {
            Image(decorative: image, scale: 1)
                .resizable()
                .interpolation(.medium)
        } else {
            Color.clear
        }
    }

    /// Eight stops round a loop. Colour i rests on stop 2i; each sent message
    /// moves all four on by one, so they chase each other round the screen.
    private static let ring: [SIMD2<Float>] = [
        SIMD2(0.82, 0.12), SIMD2(0.58, 0.18), SIMD2(0.30, 0.22), SIMD2(0.22, 0.55),
        SIMD2(0.18, 0.88), SIMD2(0.42, 0.82), SIMD2(0.70, 0.78), SIMD2(0.78, 0.45),
    ]
    private static let width = 48
    private static let height = 96

    private static func render(colors: [SIMD3<Float>], phase: Double) -> CGImage? {
        guard colors.count == 4 else { return nil }
        let base = phase.rounded(.down)
        let t = Float(phase - base)
        let step = Int(base)
        var points = [SIMD2<Float>](repeating: .zero, count: 4)
        for i in 0..<4 {
            let a = (((step + i * 2) % 8) + 8) % 8
            let b = (a + 1) % 8
            points[i] = ring[a] + (ring[b] - ring[a]) * t
        }

        var pixels = [UInt8](repeating: 255, count: width * height * 4)
        for y in 0..<height {
            let v = (Float(y) + 0.5) / Float(height)
            for x in 0..<width {
                let u = (Float(x) + 0.5) / Float(width)
                var sum: Float = 0
                var mix = SIMD3<Float>(repeating: 0)
                for i in 0..<4 {
                    let d = SIMD2(u, v) - points[i]
                    var w = max(0, 0.95 - (d.x * d.x + d.y * d.y).squareRoot())
                    w *= w
                    w *= w
                    sum += w
                    mix += colors[i] * w
                }
                mix /= max(sum, 1e-6)
                let o = (y * width + x) * 4
                pixels[o] = UInt8(max(0, min(255, mix.x * 255 + 0.5)))
                pixels[o + 1] = UInt8(max(0, min(255, mix.y * 255 + 0.5)))
                pixels[o + 2] = UInt8(max(0, min(255, mix.z * 255 + 0.5)))
            }
        }

        guard let provider = CGDataProvider(data: Data(pixels) as CFData) else { return nil }
        return CGImage(
            width: width,
            height: height,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: width * 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }
}

#Preview {
    ZStack {
        ChatBackground()
        Text("Chat content sits on top of this.")
            .padding()
    }
}
