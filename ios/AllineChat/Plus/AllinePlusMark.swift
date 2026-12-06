//
//  AllinePlusMark.swift
//  AllineChat
//
//  The Alline Plus brand mark, transcribed 1:1 from Android's
//  res/drawable/ic_alline_plus.xml (itself a 1:1 conversion of the brand SVG):
//  a gradient disc on a 222×225 viewBox with a white four-petal plus drawn as
//  six round-capped strokes of width 30.
//
//  The gradient is the vector's linear gradient verbatim — start (4.93,
//  234.14) → end (203.37, 47.18), stops #0062FF @0, #003CFF @0.02,
//  #DD00FF @1 — expressed as unit points so SwiftUI places it identically at
//  any size.
//

import SwiftUI

struct AllinePlusMark: View {
    var size: CGFloat = 96

    /// The vector's authoring box.
    private static let boxW: CGFloat = 222
    private static let boxH: CGFloat = 225

    /// Stroke geometry, straight from the drawable.
    private static let strokeWidth: CGFloat = 30

    /// The six white strokes, in the drawable's order.
    private static let petals: [String] = [
        "M54.16,112.3 L167.84,112.3",
        "M110.93,51.45 L110.93,173.31",
        "M54.16,112.11 L62.92,112.11 C73.33,112.11 83.46,108.73 91.78,102.48 C103.88,93.4 111,79.16 111,64.03 L111,61.74",
        "M54.16,112.11 L62.92,112.11 C73.33,112.11 83.46,115.49 91.78,121.74 C103.88,130.82 111,145.07 111,160.19 L111,162.48",
        "M167.84,112.65 L159.08,112.65 C148.67,112.65 138.54,116.03 130.22,122.28 C118.12,131.36 111,145.61 111,160.73 L111,163.02",
        "M167.84,112.11 L159.08,112.11 C148.67,112.11 138.54,108.73 130.22,102.48 C118.12,93.4 111,79.16 111,64.03 L111,61.74",
    ]

    /// The disc outline (an ellipse expressed as cubics in the drawable).
    private static let disc =
        "M222,112.11 C222,174.03 172.31,224.22 111,224.22 C49.69,224.22 0,174.03 0,112.11 C0,50.19 49.69,0 111,0 C172.31,0 222,50.19 222,112.11 Z"

    var body: some View {
        let scale = size / Self.boxW
        let height = Self.boxH * scale

        ZStack {
            SVGPath.parse(Self.disc)
                .applying(CGAffineTransform(scaleX: scale, y: scale))
                .fill(Self.gradient)

            ForEach(Array(Self.petals.enumerated()), id: \.offset) { _, d in
                SVGPath.parse(d)
                    .applying(CGAffineTransform(scaleX: scale, y: scale))
                    .stroke(
                        Color.white,
                        style: StrokeStyle(
                            lineWidth: Self.strokeWidth * scale,
                            lineCap: .round,
                            lineJoin: .round
                        )
                    )
            }
        }
        .frame(width: size, height: height)
    }

    /// The drawable's linear gradient, normalised to unit space.
    private static var gradient: LinearGradient {
        LinearGradient(
            stops: [
                .init(color: Color(hex: 0x0062FF), location: 0),
                .init(color: Color(hex: 0x003CFF), location: 0.02),
                .init(color: Color(hex: 0xDD00FF), location: 1),
            ],
            startPoint: UnitPoint(x: 4.93 / boxW, y: 234.14 / boxH),
            endPoint: UnitPoint(x: 203.37 / boxW, y: 47.18 / boxH)
        )
    }
}

// MARK: - Brand palette

/// Same stops the Android page uses for the wordmark, chips and pill
/// (AllinePlus.kt:60-62).
enum PlusBrand {
    static let gradient: [Color] = [
        Color(hex: 0x0062FF), Color(hex: 0x2751FF), Color(hex: 0xDD00FF),
    ]
    static let start = Color(hex: 0x0062FF)
    static let end = Color(hex: 0xDD00FF)

    /// Linear interpolation in sRGB, matching Compose's `lerp(Color, Color, t)`
    /// closely enough for the chip ramp.
    static func lerp(_ a: Color, _ b: Color, _ t: Double) -> Color {
        let ca = UIColor(a).rgba, cb = UIColor(b).rgba
        return Color(
            red: ca.r + (cb.r - ca.r) * t,
            green: ca.g + (cb.g - ca.g) * t,
            blue: ca.b + (cb.b - ca.b) * t
        )
    }
}

private extension UIColor {
    var rgba: (r: Double, g: Double, b: Double, a: Double) {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        getRed(&r, green: &g, blue: &b, alpha: &a)
        return (Double(r), Double(g), Double(b), Double(a))
    }
}
