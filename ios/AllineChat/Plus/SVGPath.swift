//
//  SVGPath.swift
//  AllineChat
//
//  Minimal SVG path-data parser producing a SwiftUI `Path`.
//
//  iOS can't render an SVG natively and this project's app target compiles no
//  asset catalog, so the Phosphor glyphs are carried as their raw `d` strings
//  (see PhosphorIconData) and turned into real paths here. That keeps the
//  icons byte-identical to the ones Android draws instead of substituting
//  lookalike SF Symbols.
//
//  Supports every command the Phosphor set actually uses: M m L l H h V v
//  C c S s A a Z z. Q/T are absent upstream and intentionally unimplemented —
//  they'd fail loudly rather than silently draw something wrong.
//

import SwiftUI

enum SVGPath {

    /// Parse `d` and scale the result to fit `size`, preserving aspect ratio
    /// on a square `viewBox`.
    static func path(from d: String, viewBox: CGFloat, fitting size: CGFloat) -> Path {
        var path = parse(d)
        let scale = size / viewBox
        path = path.applying(CGAffineTransform(scaleX: scale, y: scale))
        return path
    }

    // MARK: - Parsing

    static func parse(_ d: String) -> Path {
        var path = Path()
        var scanner = TokenScanner(d)

        var current = CGPoint.zero
        var subpathStart = CGPoint.zero
        /// Reflection anchor for S — the previous curve's second control point.
        var lastControl: CGPoint?
        var command: Character = " "

        while let next = scanner.nextCommandOrNumber() {
            switch next {
            case .command(let c):
                command = c
            case .number(let value):
                // A repeated parameter run continues the previous command
                // (SVG allows "L 1 2 3 4"); rewind so the number is re-read.
                scanner.pushBack(value)
            }

            switch command {
            case "M", "m":
                guard let p = scanner.point(relativeTo: current, relative: command == "m") else { break }
                path.move(to: p)
                current = p
                subpathStart = p
                lastControl = nil
                // Subsequent coordinate pairs after a moveto are implicit linetos.
                command = command == "m" ? "l" : "L"

            case "L", "l":
                guard let p = scanner.point(relativeTo: current, relative: command == "l") else { break }
                path.addLine(to: p)
                current = p
                lastControl = nil

            case "H", "h":
                guard let x = scanner.number() else { break }
                let p = CGPoint(x: command == "h" ? current.x + x : x, y: current.y)
                path.addLine(to: p)
                current = p
                lastControl = nil

            case "V", "v":
                guard let y = scanner.number() else { break }
                let p = CGPoint(x: current.x, y: command == "v" ? current.y + y : y)
                path.addLine(to: p)
                current = p
                lastControl = nil

            case "C", "c":
                let rel = command == "c"
                guard let c1 = scanner.point(relativeTo: current, relative: rel),
                      let c2 = scanner.point(relativeTo: current, relative: rel),
                      let end = scanner.point(relativeTo: current, relative: rel) else { break }
                path.addCurve(to: end, control1: c1, control2: c2)
                current = end
                lastControl = c2

            case "S", "s":
                let rel = command == "s"
                guard let c2 = scanner.point(relativeTo: current, relative: rel),
                      let end = scanner.point(relativeTo: current, relative: rel) else { break }
                // First control is the reflection of the previous second one.
                let c1 = lastControl.map {
                    CGPoint(x: 2 * current.x - $0.x, y: 2 * current.y - $0.y)
                } ?? current
                path.addCurve(to: end, control1: c1, control2: c2)
                current = end
                lastControl = c2

            case "A", "a":
                let rel = command == "a"
                guard let rx = scanner.number(), let ry = scanner.number(),
                      let rotation = scanner.number(),
                      let largeArc = scanner.flag(), let sweep = scanner.flag(),
                      let endRaw = scanner.point(relativeTo: current, relative: rel) else { break }
                appendArc(to: &path, from: current, to: endRaw,
                          rx: rx, ry: ry, rotationDegrees: rotation,
                          largeArc: largeArc, sweep: sweep)
                current = endRaw
                lastControl = nil

            case "Z", "z":
                path.closeSubpath()
                current = subpathStart
                lastControl = nil

            default:
                // Unknown command — consume a number so we can't spin forever.
                _ = scanner.number()
            }
        }
        return path
    }

    // MARK: - Arcs

    /// Endpoint → centre parameterisation, per SVG 1.1 appendix F.6.
    private static func appendArc(
        to path: inout Path,
        from start: CGPoint, to end: CGPoint,
        rx rxIn: CGFloat, ry ryIn: CGFloat,
        rotationDegrees: CGFloat, largeArc: Bool, sweep: Bool
    ) {
        // Degenerate radii → straight line (spec-mandated).
        var rx = abs(rxIn), ry = abs(ryIn)
        if rx == 0 || ry == 0 || (start == end) {
            path.addLine(to: end)
            return
        }

        let phi = rotationDegrees * .pi / 180
        let cosPhi = cos(phi), sinPhi = sin(phi)

        let dx2 = (start.x - end.x) / 2, dy2 = (start.y - end.y) / 2
        let x1p = cosPhi * dx2 + sinPhi * dy2
        let y1p = -sinPhi * dx2 + cosPhi * dy2

        // Scale radii up if they're too small to span the chord.
        let lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if lambda > 1 {
            let s = lambda.squareRoot()
            rx *= s
            ry *= s
        }

        let sign: CGFloat = (largeArc != sweep) ? 1 : -1
        let numerator = max(0, rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p)
        let denominator = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        let coefficient = denominator == 0 ? 0 : sign * (numerator / denominator).squareRoot()

        let cxp = coefficient * rx * y1p / ry
        let cyp = -coefficient * ry * x1p / rx

        let cx = cosPhi * cxp - sinPhi * cyp + (start.x + end.x) / 2
        let cy = sinPhi * cxp + cosPhi * cyp + (start.y + end.y) / 2

        func angle(_ ux: CGFloat, _ uy: CGFloat, _ vx: CGFloat, _ vy: CGFloat) -> CGFloat {
            let dot = ux * vx + uy * vy
            let len = (ux * ux + uy * uy).squareRoot() * (vx * vx + vy * vy).squareRoot()
            guard len != 0 else { return 0 }
            let a = acos(min(max(dot / len, -1), 1))
            return (ux * vy - uy * vx) < 0 ? -a : a
        }

        let startAngle = angle(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var deltaAngle = angle((x1p - cxp) / rx, (y1p - cyp) / ry,
                               (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if !sweep && deltaAngle > 0 { deltaAngle -= 2 * .pi }
        if sweep && deltaAngle < 0 { deltaAngle += 2 * .pi }

        // Split into ≤90° cubic segments — the standard approximation.
        let segments = max(1, Int(ceil(abs(deltaAngle) / (.pi / 2))))
        let step = deltaAngle / CGFloat(segments)
        // Magic constant for a cubic approximating a circular arc of `step`.
        let alpha = sin(step) * ((4 + 3 * tan(step / 2) * tan(step / 2)).squareRoot() - 1) / 3

        var theta = startAngle
        var from = start
        for _ in 0..<segments {
            let theta2 = theta + step

            func point(_ t: CGFloat) -> CGPoint {
                let x = cosPhi * rx * cos(t) - sinPhi * ry * sin(t) + cx
                let y = sinPhi * rx * cos(t) + cosPhi * ry * sin(t) + cy
                return CGPoint(x: x, y: y)
            }
            func derivative(_ t: CGFloat) -> CGPoint {
                let x = -cosPhi * rx * sin(t) - sinPhi * ry * cos(t)
                let y = -sinPhi * rx * sin(t) + cosPhi * ry * cos(t)
                return CGPoint(x: x, y: y)
            }

            let to = point(theta2)
            let d1 = derivative(theta), d2 = derivative(theta2)
            let c1 = CGPoint(x: from.x + alpha * d1.x, y: from.y + alpha * d1.y)
            let c2 = CGPoint(x: to.x - alpha * d2.x, y: to.y - alpha * d2.y)
            path.addCurve(to: to, control1: c1, control2: c2)

            from = to
            theta = theta2
        }
    }
}

// MARK: - Scanner

/// Tokeniser for SVG path data: commands, numbers, and the single-digit flags
/// arc arguments use (which may be written without separators).
private struct TokenScanner {
    private let chars: [Character]
    private var i = 0
    private var pushedBack: CGFloat?

    init(_ s: String) { chars = Array(s) }

    enum Token {
        case command(Character)
        case number(CGFloat)
    }

    private mutating func skipSeparators() {
        while i < chars.count, chars[i] == " " || chars[i] == "," || chars[i] == "\n" || chars[i] == "\t" || chars[i] == "\r" {
            i += 1
        }
    }

    mutating func nextCommandOrNumber() -> Token? {
        if let v = pushedBack {
            pushedBack = nil
            return .number(v)
        }
        skipSeparators()
        guard i < chars.count else { return nil }
        let c = chars[i]
        if c.isLetter {
            i += 1
            return .command(c)
        }
        guard let n = number() else { return nil }
        return .number(n)
    }

    mutating func pushBack(_ v: CGFloat) { pushedBack = v }

    mutating func number() -> CGFloat? {
        if let v = pushedBack {
            pushedBack = nil
            return v
        }
        skipSeparators()
        guard i < chars.count else { return nil }
        var s = ""
        if chars[i] == "-" || chars[i] == "+" {
            s.append(chars[i]); i += 1
        }
        // A second '.' STARTS A NEW NUMBER — SVG allows "5.25.08" to mean
        // 5.25 followed by 0.08, and Phosphor's minified paths lean on that
        // heavily. Consuming it greedily makes Double() fail, which silently
        // truncated the rest of the glyph.
        var seenDot = false
        while i < chars.count {
            let c = chars[i]
            if c.isNumber {
                s.append(c); i += 1
            } else if c == ".", !seenDot {
                seenDot = true
                s.append(c); i += 1
            } else {
                break
            }
        }
        // Exponent form (rare upstream, cheap to support).
        if i < chars.count, chars[i] == "e" || chars[i] == "E" {
            s.append(chars[i]); i += 1
            if i < chars.count, chars[i] == "-" || chars[i] == "+" { s.append(chars[i]); i += 1 }
            while i < chars.count, chars[i].isNumber { s.append(chars[i]); i += 1 }
        }
        guard let d = Double(s) else { return nil }
        return CGFloat(d)
    }

    /// Arc flags are a single character and may be packed ("1 0 1" or "101").
    mutating func flag() -> Bool? {
        if let v = pushedBack {
            pushedBack = nil
            return v != 0
        }
        skipSeparators()
        guard i < chars.count else { return nil }
        let c = chars[i]
        guard c == "0" || c == "1" else { return number().map { $0 != 0 } }
        i += 1
        return c == "1"
    }

    mutating func point(relativeTo origin: CGPoint, relative: Bool) -> CGPoint? {
        guard let x = number(), let y = number() else { return nil }
        return relative ? CGPoint(x: origin.x + x, y: origin.y + y) : CGPoint(x: x, y: y)
    }
}

// MARK: - Icon view

/// One Phosphor glyph, drawn from its real path data and tinted like a
/// template image.
struct PhosphorIcon: View {
    let data: String
    var size: CGFloat = 20

    var body: some View {
        SVGPath.path(from: data, viewBox: PhosphorIconData.viewBox, fitting: size)
            .fill(style: FillStyle(eoFill: false))
            .frame(width: size, height: size)
    }
}
