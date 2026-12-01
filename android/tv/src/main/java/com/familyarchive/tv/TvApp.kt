package com.familyarchive.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

class TvApp : Application(), ImageLoaderFactory {
    lateinit var graph: TvGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = TvGraph(this)
    }

    /** Coil's singleton loader = the graph's, so every `AsyncImage` uses the authenticated client. */
    override fun newImageLoader(): ImageLoader = graph.imageLoader
}
