package com.alline.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

// ─────────────────────────────────────────────────────────────────────────
//  A small pan + zoom image cropper. The user drags / pinches the picked
//  photo inside a fixed-aspect crop window; "Use Photo" returns the visible
//  region as a new Bitmap. Used by the group banner picker. Mirrors the iOS
//  ImageCropperView.
// ─────────────────────────────────────────────────────────────────────────

@Composable
fun ImageCropper(
    bitmap: Bitmap,
    aspect: Float = 2.4f,
    onCancel: () -> Unit,
    onConfirm: (Bitmap) -> Unit
) {
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black)
    ) {
        val cropWpx = with(density) { (maxWidth - 32.dp).toPx() }
        val cropHpx = cropWpx / aspect
        val imgAspect = bitmap.width.toFloat() / bitmap.height.toFloat()
        // Aspect-fill the crop window at scale 1 (base, in px).
        val baseW: Float
        val baseH: Float
        if (imgAspect > aspect) { baseH = cropHpx; baseW = cropHpx * imgAspect }
        else { baseW = cropWpx; baseH = cropWpx / imgAspect }

        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }

        fun clamp() {
            val maxX = max(0f, (baseW * scale - cropWpx) / 2f)
            val maxY = max(0f, (baseH * scale - cropHpx) / 2f)
            offset = Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
        }

        // The image — centered, scaled and panned via graphicsLayer.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset += pan
                        clamp()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .size(with(density) { baseW.toDp() }, with(density) { baseH.toDp() })
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale
                        translationX = offset.x; translationY = offset.y
                    },
                contentScale = ContentScale.FillBounds
            )
        }

        // Dim everything outside the crop window + draw its border.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            val tl = Offset((size.width - cropWpx) / 2f, (size.height - cropHpx) / 2f)
            val win = Size(cropWpx, cropHpx)
            val radius = CornerRadius(36f, 36f)
            drawRect(Color.Black.copy(alpha = 0.55f))
            drawRoundRect(color = Color.Transparent, topLeft = tl, size = win, cornerRadius = radius, blendMode = BlendMode.Clear)
            drawRoundRect(color = Color.White.copy(alpha = 0.9f), topLeft = tl, size = win, cornerRadius = radius, style = Stroke(width = 4f))
        }

        Text(
            "Drag and pinch to position",
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp)
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Cancel",
                color = Color.White,
                fontSize = 17.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel)
            )
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {
                        val out = cropBitmap(bitmap, scale, offset, baseW, baseH, cropWpx, cropHpx)
                        if (out != null) onConfirm(out) else onCancel()
                    })
                    .padding(horizontal = 22.dp, vertical = 11.dp)
            ) {
                Text("Use Photo", color = Color.White, fontSize = 16.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

/** Compute the crop region (in bitmap pixels) and return the cropped bitmap. */
private fun cropBitmap(
    src: Bitmap,
    scale: Float,
    offset: Offset,
    baseW: Float,
    baseH: Float,
    cropWpx: Float,
    cropHpx: Float
): Bitmap? = runCatching {
    val factor = src.width / (baseW * scale)   // bitmap px per screen px
    var left = (baseW * scale / 2f - cropWpx / 2f - offset.x) * factor
    var top = (baseH * scale / 2f - cropHpx / 2f - offset.y) * factor
    var w = cropWpx * factor
    var h = cropHpx * factor
    left = left.coerceIn(0f, (src.width - 1).toFloat())
    top = top.coerceIn(0f, (src.height - 1).toFloat())
    w = w.coerceAtMost(src.width - left)
    h = h.coerceAtMost(src.height - top)
    Bitmap.createBitmap(src, left.toInt(), top.toInt(), w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
}.getOrNull()

/**
 * Decode an image from a content Uri, downsampling so neither dimension
 * exceeds [maxDim] (avoids OOM on huge photos). Call off the main thread.
 */
fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int = 2048): Bitmap? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
}.getOrNull()
