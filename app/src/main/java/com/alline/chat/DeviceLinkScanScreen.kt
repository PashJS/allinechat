package com.alline.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Scans a linking QR code with the rear camera.
 *
 * Decoding runs on the analyser's own thread over the Y plane only — the
 * luminance channel is all a QR code needs, and skipping the colour conversion
 * keeps every frame cheap enough to analyse at full rate.
 */
@Composable
fun DeviceLinkScanScreen(
    onBack: () -> Unit,
    onScanned: (String) -> Unit,
    title: String = "Link a device",
    hint: String = "Point at the QR code on your other device"
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    // Latches on the first successful decode: a QR stays in frame for many
    // frames, and firing the callback on each one would link repeatedly.
    var handled by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { onBack() }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            AndroidView(
                factory = { ctx ->
                    val view = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener({
                        val provider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = view.surfaceProvider
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        val reader = MultiFormatReader().apply {
                            setHints(mapOf(DecodeHintType.TRY_HARDER to true))
                        }
                        analysis.setAnalyzer(ContextCompat.getMainExecutor(ctx)) { proxy: ImageProxy ->
                            if (!handled) {
                                val text = runCatching { decodeQr(reader, proxy) }.getOrNull()
                                if (!text.isNullOrBlank()) {
                                    handled = true
                                    onScanned(text)
                                }
                            }
                            proxy.close()
                        }
                        runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    view
                },
                modifier = Modifier.fillMaxSize()
            )

            // Reticle — a plain rounded frame; the camera feed shows through.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(250.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .border(3.dp, Color.White.copy(0.9f), RoundedCornerShape(28.dp))
            )
            Text(
                hint,
                color = Color.White.copy(0.85f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 320.dp)
                    .padding(horizontal = 40.dp)
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Camera access is needed to scan the code",
                    color = Color.White.copy(0.8f), fontSize = 15.sp,
                    fontFamily = SFFontFamily, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(AppTheme.accent)
                        .clickable { permission.launch(Manifest.permission.CAMERA) }
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Text(
                        "Allow", color = Color.White, fontSize = 15.sp,
                        fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Plain circle, not liquid glass: there is no backdrop layer to sample
        // over a live camera feed, and sampling one drawn here would cycle.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 10.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(0.18f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null
                ) { onBack() },
            contentAlignment = Alignment.Center
        ) {
            Icon(AppIcons.ArrowBackIosNew, "Back", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Text(
            title,
            color = Color.White,
            fontSize = 17.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 21.dp)
        )
    }
}

/** Decodes the Y plane of one frame, or returns null when there's no code in it. */
private fun decodeQr(reader: MultiFormatReader, proxy: ImageProxy): String? {
    val plane = proxy.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
    val source = PlanarYUVLuminanceSource(
        data, plane.rowStride, proxy.height,
        0, 0, proxy.width, proxy.height, false
    )
    return runCatching {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    }.getOrNull().also { reader.reset() }
}
