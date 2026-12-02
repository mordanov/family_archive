package com.familyarchive.tv.frame

import android.content.Context
import android.service.dreams.DreamService
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.familyarchive.core.i18n.localized
import com.familyarchive.tv.R
import com.familyarchive.tv.TvApp
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.ui.TvTheme
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.StreamUrls

/**
 * The photo frame as the system screensaver (Settings → Device Preferences → Screen saver → Family Archive).
 * Not interactive: any key wakes the TV. A DreamService is not a ComponentActivity, so it provides the
 * lifecycle / saved-state owners Compose needs itself.
 */
class PhotoFrameDream : DreamService(), SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.localized())
    }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        val graph = (application as TvApp).graph
        setContentView(ComposeView(this).apply { setContent { TvTheme { DreamContent(graph) } } })
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onDreamingStopped() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }
}

@Composable
private fun DreamContent(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedIn -> {
            val streamUrls = remember(a.session.id) { StreamUrls(a.session.api) }
            PhotoFrameScreen(a.session.api, streamUrls)
        }
        is AuthState.SignedOut -> CenteredMessage(stringResource(R.string.frame_not_connected))
    }
}
