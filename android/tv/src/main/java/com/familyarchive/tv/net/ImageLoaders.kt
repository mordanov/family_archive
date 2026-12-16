package com.familyarchive.tv.net

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import okhttp3.OkHttpClient

const val IMAGE_CACHE_BYTES = 1L shl 30

/** The app's one image loader: [http] for auth, plus an LRU disk cache in the (OS-clearable) cache dir. */
fun archiveImageLoader(context: Context, http: OkHttpClient): ImageLoader = ImageLoader.Builder(context)
    .okHttpClient(http)
    .crossfade(true)
    .diskCache {
        DiskCache.Builder()
            .directory(context.cacheDir.resolve("image_cache"))
            .maxSizeBytes(IMAGE_CACHE_BYTES)
            .build()
    }
    .build()
