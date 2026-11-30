package com.familyarchive.uploader

import android.app.Application
import androidx.work.Configuration

class UploaderApp : Application(), Configuration.Provider {
    val graph: AppGraph by lazy { AppGraph(this) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(graph.workerFactory).build()
}
