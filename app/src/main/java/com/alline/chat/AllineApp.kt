package com.alline.chat

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient

/**
 * Process-wide setup. Its one job today is the image loader.
 *
 * ── Why this exists ─────────────────────────────────────────────────────────
 * Avatars and chat media are served from `/images`, which is access-gated: an
 * unauthenticated GET returns 403. Coil was being handed a bare URL string with
 * no headers, so every image the disk cache had not already seen simply failed
 * — silently, because a failed load just falls back to a letter. Photos kept
 * appearing in places that happened to hold a cached copy from before the gate
 * existed, which made it look like an intermittent UI bug rather than an auth
 * one.
 *
 * Fixing it at the loader rather than at each call site matters: there are
 * dozens of AsyncImage calls across the app, and patching the two that were
 * reported would have left the rest to fail the same way later.
 */
class AllineApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // Rendering switches for performance measurement; a no-op when unset.
        PerfFlags.apply()
    }


    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            // Coil has its own client, so it needs the app's name separately —
            // otherwise image loads still go out as "okhttp/…".
            .addInterceptor(NetworkModule.userAgentInterceptor)
            .addInterceptor { chain ->
                val request = chain.request()
                val token = NetworkModule.getAuthToken()
                // Only ever attach the token to Alline's own host. Sending a
                // bearer token to an arbitrary image URL — a link preview, a
                // sticker CDN — would leak the session to a third party.
                val isOurs = NetworkModule.isAllineHost(request.url.host) ||
                    request.url.host == "localhost" ||
                    request.url.host == "10.0.2.2"
                if (token.isNullOrBlank() || !isOurs) {
                    chain.proceed(request)
                } else {
                    chain.proceed(
                        request.newBuilder()
                            .header("Authorization", "Bearer $token")
                            .build()
                    )
                }
            }
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .crossfade(true)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(96L * 1024 * 1024)
                    .build()
            }
            // A 403 must not be cached as though it were the image: otherwise
            // one load while signed out poisons that avatar for the session.
            .respectCacheHeaders(false)
            .build()
    }
}
