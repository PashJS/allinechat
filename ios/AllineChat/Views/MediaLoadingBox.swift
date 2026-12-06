//
//  MediaLoadingBox.swift
//  AllineChat
//
//  Placeholder shown in a media bubble while its photo is in transit — the
//  same box on both sides of the conversation:
//
//    • Sending   → real upload progress (bytes actually written to the socket)
//    • Receiving → indeterminate, since the download reports no progress
//
//  It occupies exactly the bubble's final size, so nothing reflows when the
//  picture lands.
//

import SwiftUI

struct MediaLoadingBox: View {
    let size: CGSize
    /// 0…1 when known (outgoing), nil for indeterminate (incoming).
    var progress: Double?

    private var ringSide: CGFloat { min(34, min(size.width, size.height) * 0.28) }

    // NOTE: deliberately no shimmer / `repeatForever` here. A SwiftUI state
    // animation that never ends re-evaluates this view forever, and with a
    // dozen of these alive inside the message ScrollView (which pins itself
    // with `.defaultScrollAnchor(.bottom)`) the constant invalidation made the
    // whole chat jump to the bottom on its own. `ProgressView` spins via UIKit
    // and costs SwiftUI nothing.
    var body: some View {
        ZStack {
            Rectangle()
                .fill(Color(uiColor: .secondarySystemBackground))
            indicator
        }
        .frame(width: size.width, height: size.height)
        .clipped()
        .accessibilityLabel(progress == nil ? "Loading photo" : "Sending photo")
    }

    @ViewBuilder
    private var indicator: some View {
        if let progress {
            ZStack {
                Circle()
                    .stroke(Color.primary.opacity(0.14), lineWidth: 3)
                Circle()
                    .trim(from: 0, to: max(0.02, min(progress, 1)))
                    .rotation(.degrees(-90))
                    .stroke(Color.blue, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                    .animation(.linear(duration: 0.15), value: progress)
            }
            .frame(width: ringSide, height: ringSide)
        } else {
            ProgressView()
                .controlSize(.regular)
                .tint(.secondary)
        }
    }
}
