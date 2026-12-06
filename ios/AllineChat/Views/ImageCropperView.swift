//
//  ImageCropperView.swift
//  AllineChat
//
//  A small pan + zoom image cropper. The user repositions and scales the
//  picked photo inside a fixed-aspect crop window; "Use Photo" renders the
//  visible region to a new UIImage. Used by the group banner picker so the
//  user picks which part of a photo becomes the banner. Mirrors the Android
//  ImageCropper composable.
//

import SwiftUI
import UIKit

/// Identifiable wrapper so a picked UIImage can drive `.fullScreenCover(item:)`.
struct CropTarget: Identifiable {
    let id = UUID()
    let image: UIImage
    /// Crop window aspect (width / height). Banner ≈ 2.4 : 1.
    var aspect: CGFloat = 2.4
}

struct ImageCropperView: View {
    let image: UIImage
    /// Crop window aspect ratio (width / height).
    var aspect: CGFloat = 2.4
    let onCancel: () -> Void
    let onCrop: (UIImage) -> Void

    @State private var scale: CGFloat = 1
    @State private var lastScale: CGFloat = 1
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero

    // Normalize orientation up-front so the CGImage crop coordinates line up
    // with what's drawn on screen.
    private let base: UIImage

    init(image: UIImage, aspect: CGFloat = 2.4, onCancel: @escaping () -> Void, onCrop: @escaping (UIImage) -> Void) {
        self.image = image
        self.base = image.normalizedUp()
        self.aspect = aspect
        self.onCancel = onCancel
        self.onCrop = onCrop
    }

    var body: some View {
        GeometryReader { geo in
            let cropW = max(40, geo.size.width - 32)
            let cropH = cropW / aspect
            let display = displaySize(cropW: cropW, cropH: cropH)

            ZStack {
                Color.black.ignoresSafeArea()

                Image(uiImage: base)
                    .resizable()
                    .frame(width: display.width, height: display.height)
                    .scaleEffect(scale)
                    .offset(offset)
                    .gesture(
                        DragGesture()
                            .onChanged { v in
                                offset = clampOffset(
                                    CGSize(width: lastOffset.width + v.translation.width,
                                           height: lastOffset.height + v.translation.height),
                                    cropW: cropW, cropH: cropH, display: display)
                            }
                            .onEnded { _ in lastOffset = offset }
                            .simultaneously(with:
                                MagnificationGesture()
                                    .onChanged { v in
                                        scale = min(max(lastScale * v, 1), 6)
                                        offset = clampOffset(offset, cropW: cropW, cropH: cropH, display: display)
                                    }
                                    .onEnded { _ in lastScale = scale }
                            )
                    )

                // Dim everything outside the crop window.
                Rectangle()
                    .fill(Color.black.opacity(0.55))
                    .ignoresSafeArea()
                    ._cropCutout(width: cropW, height: cropH)
                    .allowsHitTesting(false)

                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.9), lineWidth: 2)
                    .frame(width: cropW, height: cropH)
                    .allowsHitTesting(false)

                VStack {
                    HStack {
                        Text("Drag and pinch to position")
                            .font(.system(size: 13, weight: .medium))
                            .foregroundStyle(.white.opacity(0.8))
                    }
                    .padding(.top, 8)
                    Spacer()
                    HStack {
                        Button("Cancel") { onCancel() }
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                        Spacer()
                        Button {
                            if let out = cropped(cropW: cropW, cropH: cropH, display: display) { onCrop(out) }
                            else { onCancel() }
                        } label: {
                            Text("Use Photo")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 22).padding(.vertical, 11)
                                .background(Capsule().fill(Color.blue))
                        }
                    }
                    .padding(.horizontal, 22)
                    .padding(.bottom, 24)
                }
            }
        }
    }

    // Aspect-fill size of the image for the crop window (scale == 1).
    private func displaySize(cropW: CGFloat, cropH: CGFloat) -> CGSize {
        let imgAspect = base.size.width / max(base.size.height, 1)
        if imgAspect > aspect {
            return CGSize(width: cropH * imgAspect, height: cropH)
        } else {
            return CGSize(width: cropW, height: cropW / imgAspect)
        }
    }

    private func clampOffset(_ o: CGSize, cropW: CGFloat, cropH: CGFloat, display: CGSize) -> CGSize {
        let maxX = max(0, (display.width * scale - cropW) / 2)
        let maxY = max(0, (display.height * scale - cropH) / 2)
        return CGSize(width: min(max(o.width, -maxX), maxX),
                      height: min(max(o.height, -maxY), maxY))
    }

    private func cropped(cropW: CGFloat, cropH: CGFloat, display: CGSize) -> UIImage? {
        guard let cg = base.cgImage else { return nil }
        let pxW = CGFloat(cg.width), pxH = CGFloat(cg.height)
        let factor = pxW / (display.width * scale)   // points → pixels
        var rect = CGRect(
            x: (display.width * scale / 2 - cropW / 2 - offset.width) * factor,
            y: (display.height * scale / 2 - cropH / 2 - offset.height) * factor,
            width: cropW * factor,
            height: cropH * factor)
        rect.origin.x = max(0, min(rect.origin.x, pxW - 1))
        rect.origin.y = max(0, min(rect.origin.y, pxH - 1))
        rect.size.width = min(rect.width, pxW - rect.origin.x)
        rect.size.height = min(rect.height, pxH - rect.origin.y)
        guard let out = cg.cropping(to: rect) else { return nil }
        return UIImage(cgImage: out, scale: 1, orientation: .up)
    }
}

private extension View {
    /// Punches a rounded-rect hole (the crop window) out of this view.
    @ViewBuilder func _cropCutout(width: CGFloat, height: CGFloat) -> some View {
        self.mask {
            Rectangle()
                .overlay {
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .frame(width: width, height: height)
                        .blendMode(.destinationOut)
                }
                .compositingGroup()
        }
    }
}

extension UIImage {
    /// Redraws the image with `.up` orientation so CGImage pixel coordinates
    /// match the on-screen layout (camera photos are often rotated via EXIF).
    func normalizedUp() -> UIImage {
        if imageOrientation == .up { return self }
        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in
            draw(in: CGRect(origin: .zero, size: size))
        }
    }
}
