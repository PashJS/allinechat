//
//  MiniAppRender.swift
//  AllineChat
//
//  The iOS renderer for Alline Mini Apps — real SwiftUI, real Liquid Glass.
//  Port of Android's `MiniAppRender.kt`.
//
//  A Mini App names a registry tag; this file decides what that means on
//  iOS. The app never supplies markup, never gets a view handle, and never
//  chooses a colour, radius or font — so an Alline redesign lands here once
//  and reaches every published Mini App for free.
//
//  Buttons and the back control use `.glassEffect(.regular.interactive())`,
//  the same native iOS 26 Liquid Glass every other button in this app uses
//  — real refraction and press feedback, not a WebView pretending to have
//  them.
//

import SwiftUI

typealias MiniAppEvent = (_ nodeID: Int, _ event: String, _ payload: [String: Any?]) -> Void

/// One Alline spacing unit. Every gap a Mini App asks for is a multiple of
/// this, so rhythm stays Alline's decision rather than each developer's.
private let unit: CGFloat = 4
/// Clamped so a Mini App cannot push content off-screen with an absurd gap.
private func spacing(_ units: Int?) -> CGFloat { unit * CGFloat(min(max(units ?? 2, 0), 24)) }

struct MiniAppContent: View {
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        ZStack {
            VStack(spacing: spacing(2)) {
                ForEach(tree.root.children.filter { $0.tag != "modal" }) { child in
                    MiniAppNodeView(node: child, tree: tree, onEvent: onEvent)
                }
            }
            ForEach(collectModals(tree.root)) { modal in
                MiniAppModalView(node: modal, tree: tree, onEvent: onEvent)
            }
        }
    }

    /// Modals anywhere in the tree, hoisted so a sheet declared deep down
    /// still covers the whole Mini App like a real sheet.
    private func collectModals(_ node: MiniAppNode) -> [MiniAppNode] {
        var out: [MiniAppNode] = []
        func walk(_ n: MiniAppNode) {
            for c in n.children {
                if c.tag == "modal" { out.append(c) } else { walk(c) }
            }
        }
        walk(node)
        return out
    }
}

private struct MiniAppNodeView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        switch node.tag {
        case "text": MiniAppTextView(node: node)
        case "button": MiniAppButtonView(node: node, onEvent: onEvent)
        case "field": MiniAppFieldView(node: node, tree: tree, onEvent: onEvent)
        case "image": MiniAppImageView(node: node)
        case "dropdown": MiniAppDropdownView(node: node, tree: tree, onEvent: onEvent)
        case "card": MiniAppCardView(node: node, tree: tree, onEvent: onEvent)
        case "list": MiniAppListView(node: node, tree: tree, onEvent: onEvent)
        case "row": MiniAppRowView(node: node, tree: tree, onEvent: onEvent)
        case "column": MiniAppColumnView(node: node, tree: tree, onEvent: onEvent)
        case "back": MiniAppBackView(node: node, onEvent: onEvent)
        case "spacer": MiniAppSpacerView(node: node)
        case "chart": MiniAppChartView(node: node)
        default: EmptyView() // "modal" is hoisted; see MiniAppContent
        }
    }
}

private struct MiniAppChildrenView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        ForEach(node.children.filter { $0.tag != "modal" }) { child in
            MiniAppNodeView(node: child, tree: tree, onEvent: onEvent)
        }
    }
}

// MARK: - Text

private let textStyles: Set<String> = ["title", "heading", "body", "caption"]
private let aligns: Set<String> = ["start", "center", "end", "stretch"]

private struct MiniAppTextView: View {
    let node: MiniAppNode

    var body: some View {
        let style = node.oneOf("style", textStyles, "body")
        Text(node.str("text"))
            .font(font(for: style))
            .foregroundStyle(node.bool("muted") || style == "caption" ? .secondary : .primary)
            .multilineTextAlignment(alignment(node.oneOf("align", aligns, "start")))
            .frame(maxWidth: .infinity, alignment: frameAlignment(node.oneOf("align", aligns, "start")))
    }

    private func font(for style: String) -> Font {
        switch style {
        case "title": return .system(size: 28, weight: .heavy, design: .rounded)
        case "heading": return .system(size: 20, weight: .bold, design: .rounded)
        case "caption": return .system(size: 13, weight: .medium)
        default: return .system(size: 16, weight: .regular)
        }
    }

    private func alignment(_ align: String) -> TextAlignment {
        switch align {
        case "center": return .center
        case "end": return .trailing
        default: return .leading
        }
    }

    private func frameAlignment(_ align: String) -> Alignment {
        switch align {
        case "center": return .center
        case "end": return .trailing
        default: return .leading
        }
    }
}

// MARK: - Button

private let buttonStyles: Set<String> = ["primary", "secondary", "destructive"]

/// Real Liquid Glass, matching every other button in this app — a Mini
/// App's buttons refract and respond to touch exactly like Alline's own,
/// with no work from the developer and no drift from a second reimplementation.
private struct MiniAppButtonView: View {
    let node: MiniAppNode
    let onEvent: MiniAppEvent

    var body: some View {
        let style = node.oneOf("style", buttonStyles, "primary")
        let loading = node.bool("loading")
        let disabled = node.bool("disabled") || loading
        let tint: Color = style == "destructive" ? .red : (style == "secondary" ? Color(uiColor: .tertiarySystemFill) : .accentColor)
        let fg: Color = style == "secondary" ? .primary : .white

        Button {
            if !disabled { onEvent(node.id, "click", [:]) }
        } label: {
            ZStack {
                Text(node.str("text"))
                    .font(.system(size: 16, weight: .bold, design: .rounded))
                    .foregroundStyle(loading ? .clear : fg)
                    .lineLimit(1)
                if loading {
                    ProgressView().tint(fg)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 48)
            .padding(.horizontal, 24)
        }
        .buttonStyle(.plain)
        .glassEffect(.regular.interactive().tint(style == "secondary" ? nil : tint), in: Capsule())
        .contentShape(Capsule())
        .opacity(disabled ? 0.45 : 1)
        .disabled(disabled)
    }
}

// MARK: - Field

private let fieldTypes: Set<String> = ["text", "number", "password", "email", "multiline"]

private struct MiniAppFieldView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent
    @State private var text: String = ""

    var body: some View {
        let type = node.oneOf("type", fieldTypes, "text")
        let disabled = node.bool("disabled")
        let label = node.str("label")

        VStack(alignment: .leading, spacing: 6) {
            if !label.isEmpty {
                Text(label)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .padding(.leading, 8)
            }
            Group {
                if type == "multiline" {
                    TextEditor(text: fieldBinding)
                        .frame(minHeight: 96)
                } else {
                    Group {
                        if type == "password" {
                            SecureField(node.str("placeholder"), text: fieldBinding)
                        } else {
                            TextField(node.str("placeholder"), text: fieldBinding)
                                .keyboardType(type == "number" ? .numberPad : (type == "email" ? .emailAddress : .default))
                                .textInputAutocapitalization(type == "email" ? .never : .sentences)
                                .autocorrectionDisabled(type == "email")
                                .onSubmit { onEvent(node.id, "submit", ["value": text]) }
                        }
                    }
                    .frame(minHeight: 48)
                }
            }
            .font(.system(size: 16))
            .disabled(disabled)
            .padding(.horizontal, 16)
            .padding(.vertical, type == "multiline" ? 8 : 0)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
        }
        .onAppear { text = node.str("value") }
        .onChange(of: node.str("value")) { _, new in if new != text { text = new } }
    }

    private var fieldBinding: Binding<String> {
        Binding(
            get: { text },
            set: { next in
                let max = node.int("maxLength")
                let clipped = (max != nil && max! > 0) ? String(next.prefix(max!)) : next
                text = clipped
                // Reflect locally first so typing never waits on the round trip.
                tree.setLocal(node.id, "value", clipped)
                onEvent(node.id, "change", ["value": clipped])
            }
        )
    }
}

// MARK: - Image

private let imageShapes: Set<String> = ["square", "rounded", "circle"]
private let imageFits: Set<String> = ["cover", "contain"]

private struct MiniAppImageView: View {
    let node: MiniAppNode

    var body: some View {
        let src = node.str("src")
        if !src.isEmpty {
            let shape = node.oneOf("shape", imageShapes, "rounded")
            let fit = node.oneOf("fit", imageFits, "cover")
            Group {
                if let url = AvatarView.resolve(src) {
                    CachedAsyncImage(url: url, maxPixel: 200) { phase in
                        if case .success(let image) = phase {
                            image.resizable().aspectRatio(contentMode: fit == "contain" ? .fit : .fill)
                        } else {
                            Color(uiColor: .tertiarySystemFill)
                        }
                    }
                } else {
                    Color(uiColor: .tertiarySystemFill)
                }
            }
            .frame(width: 64, height: 64)
            .clipShape(clipShape(for: shape))
        }
    }

    private func clipShape(for shape: String) -> AnyShape {
        switch shape {
        case "circle": AnyShape(Circle())
        case "square": AnyShape(Rectangle())
        default: AnyShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
    }
}

// MARK: - Dropdown

private struct MiniAppDropdownView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        let options = node.strings("options")
        let selected = node.int("selected") ?? -1

        Menu {
            ForEach(Array(options.enumerated()), id: \.offset) { index, label in
                Button(label) {
                    tree.setLocal(node.id, "selected", index)
                    onEvent(node.id, "select", ["selected": index])
                }
            }
        } label: {
            HStack(spacing: 8) {
                Text((selected >= 0 && selected < options.count) ? options[selected] : (node.str("placeholder").isEmpty ? "Choose" : node.str("placeholder")))
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 48)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
        }
    }
}

// MARK: - Containers

private struct MiniAppCardView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        VStack(alignment: .leading, spacing: spacing(2)) {
            let title = node.str("title")
            if !title.isEmpty {
                Text(title)
                    .font(.system(size: 17, weight: .bold, design: .rounded))
                    .foregroundStyle(.primary)
            }
            MiniAppChildrenView(node: node, tree: tree, onEvent: onEvent)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
    }
}

private struct MiniAppListView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Array(node.children.enumerated()), id: \.element.id) { index, child in
                if index > 0 { Divider() }
                MiniAppNodeView(node: child, tree: tree, onEvent: onEvent)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
            }
        }
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
    }
}

private let justifyValues: Set<String> = ["start", "center", "end", "between"]

private struct MiniAppRowView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        let justify = node.oneOf("justify", justifyValues, "start")
        let vAlign: VerticalAlignment = {
            switch node.oneOf("align", aligns, "center") {
            case "start": return .top
            case "end": return .bottom
            default: return .center
            }
        }()

        HStack(alignment: vAlign, spacing: justify == "between" ? 0 : spacing(node.int("gap"))) {
            if justify == "between" {
                let visible = node.children.filter { $0.tag != "modal" }
                ForEach(Array(visible.enumerated()), id: \.element.id) { index, child in
                    MiniAppNodeView(node: child, tree: tree, onEvent: onEvent)
                    if index < visible.count - 1 { Spacer() }
                }
            } else {
                MiniAppChildrenView(node: node, tree: tree, onEvent: onEvent)
            }
        }
        .frame(maxWidth: .infinity, alignment: justify == "center" ? .center : (justify == "end" ? .trailing : .leading))
    }
}

private struct MiniAppColumnView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        let justify = node.oneOf("justify", justifyValues, "start")
        let hAlign: HorizontalAlignment = {
            switch node.oneOf("align", aligns, "stretch") {
            case "center": return .center
            case "end": return .trailing
            default: return .leading
            }
        }()

        VStack(alignment: hAlign, spacing: justify == "between" ? 0 : spacing(node.int("gap"))) {
            if justify == "between" {
                let visible = node.children.filter { $0.tag != "modal" }
                ForEach(Array(visible.enumerated()), id: \.element.id) { index, child in
                    MiniAppNodeView(node: child, tree: tree, onEvent: onEvent)
                    if index < visible.count - 1 { Spacer() }
                }
            } else {
                MiniAppChildrenView(node: node, tree: tree, onEvent: onEvent)
            }
        }
        .frame(maxWidth: .infinity, alignment: hAlign == .center ? .center : (hAlign == .trailing ? .trailing : .leading))
    }
}

// MARK: - Back / Spacer

/// Alline's own back control, native Liquid Glass — same as every other
/// back button in this app.
private struct MiniAppBackView: View {
    let node: MiniAppNode
    let onEvent: MiniAppEvent

    var body: some View {
        if node.props["visible"] as? Bool != false {
            Button {
                onEvent(node.id, "click", [:])
            } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 18, weight: .semibold))
                    .frame(width: 40, height: 40)
            }
            .buttonStyle(.plain)
            .glassEffect(.regular.interactive(), in: Circle())
            .contentShape(Circle())
        }
    }
}

private struct MiniAppSpacerView: View {
    let node: MiniAppNode
    var body: some View {
        // Outside a Row/Column, a sizeless spacer falls back to one step of
        // Alline spacing; a Row/Column with no explicit size already gets a
        // genuinely expanding `Spacer()` from the children views above.
        Color.clear.frame(width: spacing(node.int("size")), height: spacing(node.int("size")))
    }
}

// MARK: - Modal

/// Alline's own bottom sheet: round-topped, bottom-anchored, dimmed scrim,
/// grip. The Mini App only says `open = true` — the presentation is
/// entirely ours.
private struct MiniAppModalView: View {
    let node: MiniAppNode
    let tree: MiniAppTree
    let onEvent: MiniAppEvent

    var body: some View {
        if node.bool("open") {
            ZStack(alignment: .bottom) {
                Color.black.opacity(0.4)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture { onEvent(node.id, "close", [:]) }

                VStack(spacing: spacing(2)) {
                    Capsule()
                        .fill(Color(uiColor: .separator))
                        .frame(width: 40, height: 4)
                        .padding(.top, 8)

                    let title = node.str("title")
                    if !title.isEmpty {
                        Text(title)
                            .font(.system(size: 20, weight: .heavy, design: .rounded))
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: .infinity)
                    }
                    MiniAppChildrenView(node: node, tree: tree, onEvent: onEvent)
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 16)
                .frame(maxWidth: .infinity)
                .background(
                    UnevenRoundedRectangle(topLeadingRadius: 28, bottomLeadingRadius: 0, bottomTrailingRadius: 0, topTrailingRadius: 28, style: .continuous)
                        .fill(Color(uiColor: .systemGroupedBackground))
                )
            }
            .transition(.opacity)
        }
    }
}

// MARK: - Chart
//
// The palette is Alline's, not the developer's: a Mini App names one of
// eight slots and Alline supplies the hex — validated for colour-blind
// separation and contrast, ported verbatim from Android's chosen values.

private let chartLight: [String: Color] = [
    "blue": Color(hex: 0x2A78D6), "orange": Color(hex: 0xEB6834),
    "aqua": Color(hex: 0x1BAF7A), "yellow": Color(hex: 0xEDA100),
    "magenta": Color(hex: 0xE87BA4), "green": Color(hex: 0x008300),
    "violet": Color(hex: 0x4A3AA7), "red": Color(hex: 0xE34948),
]
private let chartDark: [String: Color] = [
    "blue": Color(hex: 0x3987E5), "orange": Color(hex: 0xD95926),
    "aqua": Color(hex: 0x199E70), "yellow": Color(hex: 0xC98500),
    "magenta": Color(hex: 0xD55181), "green": Color(hex: 0x008300),
    "violet": Color(hex: 0x9085E9), "red": Color(hex: 0xE66767),
]

private func chartNum(_ v: Double) -> String {
    let a = abs(v)
    if a >= 1_000_000 { return String(format: a >= 10_000_000 ? "%.0fM" : "%.1fM", v / 1_000_000) }
    if a >= 10_000 { return String(format: a >= 100_000 ? "%.0fK" : "%.1fK", v / 1000) }
    if v == v.rounded(.towardZero) { return String(format: "%.0f", v) }
    return String(format: "%.2f", v)
}

private func niceMax(_ v: Double) -> Double {
    guard v > 0 else { return 1 }
    let mag = pow(10.0, floor(log10(v)))
    let n = v / mag
    let step: Double = n <= 1 ? 1 : (n <= 2 ? 2 : (n <= 5 ? 5 : 10))
    return step * mag
}

private struct MiniAppChartView: View {
    let node: MiniAppNode
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let values = (node.props["values"] as? [Any])?.compactMap { ($0 as? NSNumber)?.doubleValue } ?? []
        let labels = (node.props["labels"] as? [Any])?.compactMap { $0 as? String } ?? []
        let type = (node.props["type"] as? String).flatMap { ["line", "bar", "area"].contains($0) ? $0 : nil } ?? "line"
        let slot = (node.props["color"] as? String).flatMap { chartLight.keys.contains($0) ? $0 : nil } ?? "blue"
        let unitLabel = (node.props["unit"] as? String) ?? ""
        let title = (node.props["title"] as? String) ?? ""
        let caption = (node.props["caption"] as? String) ?? ""
        let accent = (colorScheme == .dark ? chartDark : chartLight)[slot] ?? .accentColor

        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .bottom) {
                if !title.isEmpty {
                    Text(title).font(.system(size: 14, weight: .semibold)).foregroundStyle(.secondary)
                }
                Spacer()
                if let last = values.last {
                    Text(chartNum(last) + (unitLabel.isEmpty ? "" : " \(unitLabel)"))
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(.primary)
                }
            }

            if values.isEmpty {
                HStack {
                    Spacer()
                    Text("No data yet").font(.system(size: 13)).foregroundStyle(.secondary)
                    Spacer()
                }
                .frame(height: 120)
            } else {
                ChartCanvas(values: values, type: type, accent: accent)
                    .frame(height: 120)

                if !labels.isEmpty {
                    HStack {
                        Text(labels.first ?? "").font(.system(size: 11)).foregroundStyle(.secondary)
                        Spacer()
                        Text(labels[min(labels.count - 1, values.count - 1)]).font(.system(size: 11)).foregroundStyle(.secondary)
                    }
                }
            }

            if !caption.isEmpty {
                Text(caption).font(.system(size: 12)).foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(uiColor: .secondarySystemGroupedBackground)))
    }
}

/// The actual plot. A plain `Canvas` rather than an animated one — Mini App
/// charts update occasionally (a new reading), not every frame, so the
/// complexity of interpolating between data sets isn't worth it for a first
/// native port; SwiftUI still animates the redraw via `.animation` on `values`.
private struct ChartCanvas: View {
    let values: [Double]
    let type: String
    let accent: Color

    var body: some View {
        Canvas { context, size in
            let minV = min(values.min() ?? 0, 0)
            let maxV = niceMax(values.max() ?? 0)
            let span = max(maxV - minV, 1)
            func y(_ v: Double) -> CGFloat { size.height - CGFloat((v - minV) / span) * size.height }

            var baseline = Path()
            baseline.move(to: CGPoint(x: 0, y: y(minV)))
            baseline.addLine(to: CGPoint(x: size.width, y: y(minV)))
            context.stroke(baseline, with: .color(.primary.opacity(0.1)), lineWidth: 1)

            if type == "bar" {
                let gap: CGFloat = 2
                let band = size.width / CGFloat(values.count)
                let bw = max(min(band - gap, 24), 1)
                let groupW = CGFloat(values.count) * bw + CGFloat(values.count - 1) * gap
                let x0 = max((size.width - groupW) / 2, 0)
                for (i, v) in values.enumerated() {
                    let top = min(y(v), y(minV))
                    let barH = max(abs(y(v) - y(minV)), 2)
                    let rect = CGRect(x: x0 + CGFloat(i) * (bw + gap), y: top, width: bw, height: barH)
                    context.fill(Path(roundedRect: rect, cornerRadius: 4), with: .color(accent))
                }
            } else {
                let step = values.count > 1 ? size.width / CGFloat(values.count - 1) : 0
                let pts: [CGPoint] = values.count == 1
                    ? [CGPoint(x: 0, y: y(values[0])), CGPoint(x: size.width, y: y(values[0]))]
                    : values.enumerated().map { CGPoint(x: CGFloat($0.offset) * step, y: y($0.element)) }

                if type == "area", let first = pts.first, let last = pts.last {
                    var fill = Path()
                    fill.move(to: first)
                    for p in pts.dropFirst() { fill.addLine(to: p) }
                    fill.addLine(to: CGPoint(x: last.x, y: y(minV)))
                    fill.addLine(to: CGPoint(x: first.x, y: y(minV)))
                    fill.closeSubpath()
                    context.fill(fill, with: .color(accent.opacity(0.10)))
                }

                var line = Path()
                if let first = pts.first {
                    line.move(to: first)
                    for p in pts.dropFirst() { line.addLine(to: p) }
                }
                context.stroke(line, with: .color(accent), style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))

                if let last = pts.last {
                    // One end marker with a surface-colour ring, so it stays
                    // legible where it crosses the line — not a dot on every point.
                    context.fill(Circle().path(in: CGRect(x: last.x - 6, y: last.y - 6, width: 12, height: 12)), with: .color(Color(uiColor: .secondarySystemGroupedBackground)))
                    context.fill(Circle().path(in: CGRect(x: last.x - 4, y: last.y - 4, width: 8, height: 8)), with: .color(accent))
                }
            }
        }
        .animation(.easeInOut(duration: 0.32), value: values)
    }
}
