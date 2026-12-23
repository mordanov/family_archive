package com.familyarchive.tv.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import coil.ImageLoader
import coil.disk.DiskCache
import okhttp3.OkHttpClient

const val IMAGE_CACHE_BYTES = 1L shl 30

private const val STARTUP_GRACE_MS = 10_000L

/**
 * Crash-loop guard: a marker lives for the first seconds of each run. If it is still there at the
 * next start, the previous run died during startup, so the (possibly corrupt) image cache is wiped.
 */
internal fun resetCacheIfLastStartCrashed(context: Context, startupGraceMs: Long = STARTUP_GRACE_MS) {
    val marker = context.filesDir.resolve("image_cache.starting")
    if (marker.exists()) context.cacheDir.resolve("image_cache").deleteRecursively()
    marker.writeText("")
    Handler(Looper.getMainLooper()).postDelayed({ marker.delete() }, startupGraceMs)
}

/** The app's one image loader: [http] for auth, plus an LRU disk cache in the (OS-clearable) cache dir. */
fun archiveImageLoader(context: Context, http: OkHttpClient): ImageLoader = ImageLoader.Builder(context)
    .okHttpClient(http)
    .crossfade(true)
    .diskCache {
        resetCacheIfLastStartCrashed(context)
        DiskCache.Builder()
            .directory(context.cacheDir.resolve("image_cache"))
            .maxSizeBytes(IMAGE_CACHE_BYTES)
            .build()
    }
    .build()
