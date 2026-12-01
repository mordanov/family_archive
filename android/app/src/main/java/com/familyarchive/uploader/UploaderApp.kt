package com.familyarchive.uploader

import android.app.Application
import androidx.work.Configuration
import com.familyarchive.uploader.ui.Notifications

class UploaderApp : Application(), Configuration.Provider {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        graph.applySettings()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(graph.workerFactory).build()
}
