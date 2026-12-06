package com.alline.chat

import android.content.Context

/**
 * The in-call quality slider. Each step is a real capture size from the camera and
 * a bitrate ceiling sized for MOTION, not a still picture: about 0.1 bits per pixel
 * per frame at 30 fps, below which a moving picture turns to blocks. When the
 * network can't carry it, WebRTC's quality scaler steps the resolution down for
 * the moment rather than letting it block up (see applyQualityToSenders).
 */
enum class CallQuality(val label: String, val width: Int, val height: Int, val bps: Int) {
    P1080("1080p", 1920, 1080, 8_000_000),
    P1440("1440p", 2560, 1440, 14_000_000),
    // No 2160p. Two real calls (2026-11-14) showed the phone's hardware encoder
    // cannot encode 4K in real time: 8 fps and "encoder queue full", after which
    // WebRTC abandoned H.264 for software VP8 at 853x480 with seconds of freezes.
    // Offering it would be both unfair to advertise and worse to use.
}

/** What the call's video button can send. */
enum class CallVideoMode { Off, Front, Back, Screen, Both }

/**
 * "Both": the back camera is the call's ordinary video, and the front camera goes
 * out as a SECOND video track, so every receiver draws it as a floating window of
 * its own (CallTile's inset, call.js and groupcall.js on the web) instead of a
 * picture baked into the video. Receivers tell the two apart by these names.
 */
object CallInset {
    /** 1:1 calls: the second track rides in a stream with this id (msid in the SDP). */
    const val STREAM_ID = "alline-inset"
    /** Group calls: the second track is published under this name. 1:1: the track id. */
    const val TRACK = "alline-front"
    const val WIDTH = 480
    const val HEIGHT = 640
    const val FPS = 15
    const val MAX_BPS = 300_000
}

object VideoModes {
    /**
     * The id of a front camera that can run at the same time as the back one, or null
     * when this phone can't use both cameras at once.
     */
    fun bothFrontCameraId(context: Context): String? = bothCameraIds(context)?.second

    /**
     * (back, front): two cameras from ONE set the phone says can run at the same
     * time. Both ids matter: opening a back camera outside that set (the phone's
     * "first back camera" often is) gets one of the two kicked off by the driver.
     */
    fun bothCameraIds(context: Context): Pair<String, String>? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        return runCatching {
            val cm = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
            fun facing(id: String) = cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
            val front = android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
            val back = android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            cm.concurrentCameraIds.firstNotNullOfOrNull { set ->
                val f = set.firstOrNull { facing(it) == front }
                val b = set.firstOrNull { facing(it) == back }
                if (f != null && b != null) b to f else null
            }
        }.getOrNull()
    }

    /**
     * The tallest picture (short side) a camera may capture while both run.
     * Android guarantees concurrent streams only up to about 720p each; asking
     * the back camera for 1440p next to the front one is what drops a camera.
     */
    const val BOTH_MAX_SHORT_SIDE = 720

    fun bothSupported(context: Context) = bothFrontCameraId(context) != null
}
