//
//  LiquidChatLogo.swift
//  AllineChat
//
//  Liquid-glass chat-bubble logo. Drawn as a SwiftUI Canvas so the
//  shape is crisp at any size; the glass material is the system's,
//  not a manual blur stack.
//

import SwiftUI

struct LiquidChatLogo: View {
    var size: CGFloat = 140

    var body: some View {
        ZStack {
            // The bubble silhouette. A rounded rectangle with a tail
            // — same proportions as the Android version.
            BubbleShape()
                .glassEffect(.regular.tint(.blue.opacity(0.5)).interactive(), in: BubbleShape())
                .overlay(
                    // Two soft white highlight blobs inside for the
                    // "wet" specular look. Kept low-alpha so they
                    // don't bloom.
                    ZStack {
                        Circle()
                            .fill(Color.white.opacity(0.55))
                            .frame(width: size * 0.22, height: size * 0.22)
                            .blur(radius: 3)
                            .offset(x: -size * 0.20, y: -size * 0.22)
                        Circle()
                            .fill(Color.white.opacity(0.30))
                            .frame(width: size * 0.10, height: size * 0.10)
                            .blur(radius: 2)
                            .offset(x: size * 0.15, y: size * 0.18)
                    }
                    .mask(BubbleShape())
                )
        }
        .frame(width: size, height: size)
        .accessibilityLabel("Alline Chat")
    }
}

private struct BubbleShape: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        let radius = rect.width * 0.28
        let body = CGRect(
            x: rect.minX,
            y: rect.minY,
            width: rect.width,
            height: rect.height * 0.85
        )
        path.addRoundedRect(in: body, cornerSize: CGSize(width: radius, height: radius))

        // Tail at the bottom-left.
        let tailStartX = body.minX + body.width * 0.20
        let tailStartY = body.maxY - 2
        let tailTipX = body.minX + body.width * 0.12
        let tailTipY = rect.maxY
        let tailEndX = body.minX + body.width * 0.35
        let tailEndY = body.maxY - 2

        path.move(to: CGPoint(x: tailStartX, y: tailStartY))
        path.addQuadCurve(
            to: CGPoint(x: tailTipX, y: tailTipY),
            control: CGPoint(x: tailStartX - 4, y: tailStartY + 8)
        )
        path.addQuadCurve(
            to: CGPoint(x: tailEndX, y: tailEndY),
            control: CGPoint(x: tailTipX + 18, y: tailTipY - 6)
        )
        path.closeSubpath()
        return path
    }
}

#Preview {
    ZStack {
        LiquidLoginBackground()
        LiquidChatLogo(size: 160)
    }
}
