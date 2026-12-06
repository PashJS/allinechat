package com.alline.chat

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import org.webrtc.CapturerObserver
import org.webrtc.NV21Buffer
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class CameraXVideoCapturer(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val onCameraError: (String) -> Unit,
    private val onCameraFrame: () -> Unit
) : VideoCapturer {
    private var capturerObserver: CapturerObserver? = null
    private var provider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var analyzerExecutor: ExecutorService? = null
    private var lensFacing = CameraSelector.LENS_FACING_FRONT
    private var requestedWidth = 640
    private var requestedHeight = 480
    private val started = AtomicBoolean(false)
    private val firstFrameLogged = AtomicBoolean(false)

    override fun initialize(
        surfaceTextureHelper: SurfaceTextureHelper?,
        applicationContext: Context?,
        capturerObserver: CapturerObserver?
    ) {
        this.capturerObserver = capturerObserver
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        requestedWidth = width
        requestedHeight = height
        started.set(true)
        firstFrameLogged.set(false)
        analyzerExecutor = Executors.newSingleThreadExecutor()
        bindCamera()
    }

    override fun stopCapture() {
        // Idempotent — second stopCapture() should be a no-op (dispose() calls stopCapture()
        // and the WebRTC release path can also call it; double onCapturerStopped corrupts
        // the native VideoSource state).
        if (!started.compareAndSet(true, false)) return

        // If we're being called on the main thread (e.g. from a synchronous switchCamera()
        // chained on the UI thread), don't post-and-wait — that would deadlock on ourselves.
        val onMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        if (onMain) {
            try {
                imageAnalysis?.clearAnalyzer()
                imageAnalysis?.let { provider?.unbind(it) }
            } catch (_: Throwable) {}
            imageAnalysis = null
        } else {
            val latch = java.util.concurrent.CountDownLatch(1)
            ContextCompat.getMainExecutor(context).execute {
                try {
                    imageAnalysis?.clearAnalyzer()
                    imageAnalysis?.let { provider?.unbind(it) }
                    imageAnalysis = null
                } finally {
                    latch.countDown()
                }
            }
            try {
                latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {}
        }

        analyzerExecutor?.shutdownNow()
        analyzerExecutor = null
        try { capturerObserver?.onCapturerStopped() } catch (_: Throwable) {}
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        requestedWidth = width
        requestedHeight = height
        if (started.get()) {
            stopCapture()
            startCapture(width, height, framerate)
        }
    }

    override fun dispose() {
        stopCapture()
        capturerObserver = null
    }

    override fun isScreencast(): Boolean = false

    fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.LENS_FACING_BACK
        } else {
            CameraSelector.LENS_FACING_FRONT
        }
        if (started.get()) {
            stopCapture()
            startCapture(requestedWidth, requestedHeight, 30)
        }
    }

    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(context.applicationContext)
        future.addListener(
            {
                try {
                    if (!started.get()) return@addListener
                    provider = future.get()
                    val activeProvider = provider ?: return@addListener
                    val executor = analyzerExecutor ?: return@addListener
                    val requestedSelector = CameraSelector.Builder()
                        .requireLensFacing(lensFacing)
                        .build()
                    val fallbackSelector = CameraSelector.Builder()
                        .requireLensFacing(
                            if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                                CameraSelector.LENS_FACING_BACK
                            } else {
                                CameraSelector.LENS_FACING_FRONT
                            }
                        )
                        .build()
                    val selector = when {
                        activeProvider.hasCamera(requestedSelector) -> requestedSelector
                        activeProvider.hasCamera(fallbackSelector) -> fallbackSelector
                        else -> throw IllegalStateException("No CameraX camera available")
                    }

                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(requestedWidth, requestedHeight))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy ->
                        handleImage(imageProxy)
                    }

                    activeProvider.unbind(imageAnalysis)
                    imageAnalysis = analysis
                    activeProvider.bindToLifecycle(lifecycleOwner, selector, analysis)
                    capturerObserver?.onCapturerStarted(true)
                    Log.d(TAG, "CameraX bound ${requestedWidth}x$requestedHeight")
                } catch (e: Exception) {
                    capturerObserver?.onCapturerStarted(false)
                    onCameraError("CameraX failed: ${e.localizedMessage ?: e.javaClass.simpleName}")
                    Log.e(TAG, "CameraX bind failed", e)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    private fun handleImage(image: ImageProxy) {
        try {
            if (!started.get()) return
            val observer = capturerObserver ?: return
            val width = image.width
            val height = image.height
            val nv21 = imageToNv21(image)
            val buffer = NV21Buffer(nv21, width, height, null)
            val frame = VideoFrame(buffer, image.imageInfo.rotationDegrees, System.nanoTime())
            observer.onFrameCaptured(frame)
            frame.release()
            if (firstFrameLogged.compareAndSet(false, true)) {
                onCameraFrame()
                Log.d(TAG, "CameraX first frame ${width}x$height")
            }
        } catch (e: Exception) {
            onCameraError("CameraX frame failed: ${e.localizedMessage ?: e.javaClass.simpleName}")
            Log.e(TAG, "CameraX frame failed", e)
        } finally {
            image.close()
        }
    }

    private fun imageToNv21(image: ImageProxy): ByteArray {
        val width = image.width
        val height = image.height
        val ySize = width * height
        val output = ByteArray(ySize + ySize / 2)
        val planes = image.planes

        // Y plane — bulk-copy per row (or whole plane if tightly packed).
        val yPlane = planes[0]
        val yBuffer = yPlane.buffer
        yBuffer.position(0)
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        if (yPixelStride == 1) {
            if (yRowStride == width) {
                yBuffer.get(output, 0, ySize)
            } else {
                val rowBuf = ByteArray(yRowStride)
                for (row in 0 until height) {
                    yBuffer.position(row * yRowStride)
                    val toRead = minOf(yRowStride, yBuffer.remaining())
                    yBuffer.get(rowBuf, 0, toRead)
                    System.arraycopy(rowBuf, 0, output, row * width, width)
                }
            }
        } else {
            // Rare: pixelStride > 1 on Y plane. Fall back to per-pixel copy.
            for (row in 0 until height) {
                for (col in 0 until width) {
                    output[row * width + col] = yBuffer.get(row * yRowStride + col * yPixelStride)
                }
            }
        }

        // Chroma — NV21 expects interleaved V,U. Bulk-copy when pixelStride == 2 and
        // U/V planes are aligned (the common semi-planar fast path on most devices).
        val uPlane = planes[1]
        val vPlane = planes[2]
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vPixelStride = vPlane.pixelStride
        val chromaHeight = height / 2
        val chromaWidth = width / 2

        if (vPixelStride == 2 && uPixelStride == 2 && vRowStride == uRowStride) {
            val rowBytes = chromaWidth * 2
            val rowBuf = ByteArray(vRowStride)
            for (row in 0 until chromaHeight) {
                val srcStart = row * vRowStride
                if (srcStart >= vBuffer.limit()) break
                vBuffer.position(srcStart)
                val toRead = minOf(rowBytes, vBuffer.remaining())
                vBuffer.get(rowBuf, 0, toRead)
                System.arraycopy(rowBuf, 0, output, ySize + row * width, toRead)
            }
        } else {
            for (row in 0 until chromaHeight) {
                for (col in 0 until chromaWidth) {
                    val outputIndex = ySize + row * width + col * 2
                    output[outputIndex] = vBuffer.get(row * vRowStride + col * vPixelStride)
                    output[outputIndex + 1] = uBuffer.get(row * uRowStride + col * uPixelStride)
                }
            }
        }

        return output
    }

    companion object {
        private const val TAG = "AllineWebRTC"
    }
}
