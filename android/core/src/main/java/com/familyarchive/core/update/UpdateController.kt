package com.familyarchive.core.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val update: AppUpdate) : UpdateState
    data class Downloading(val update: AppUpdate, val percent: Int) : UpdateState

    /**
     * Downloaded and checked. [autoInstall]: the screen should start the installer right away (once).
     * [needsPermission]: the system first has to allow this app to install updates.
     */
    data class Ready(val update: AppUpdate, val autoInstall: Boolean = true, val needsPermission: Boolean = false) : UpdateState
    /** [detail]: the download error, for [UpdateFailure.DOWNLOAD]. */
    data class Failed(val update: AppUpdate, val reason: UpdateFailure, val detail: String? = null) : UpdateState
}

enum class UpdateFailure {
    DOWNLOAD,

    /** The file is not a newer build of this app (wrong package or version). */
    NOT_THIS_APP,
}

/** What the screen has to do next to install a [UpdateState.Ready] update. */
sealed interface InstallStep {
    data class LaunchInstaller(val apk: File) : InstallStep
    data object AskPermission : InstallStep
}

/** The device side of an update: the running version, where the APK goes, and what the system allows. */
interface UpdateDevice {
    val currentVersion: Long
    val apkFile: File
    fun isNewerBuildOfThisApp(apk: File, version: Long): Boolean
    fun canInstall(): Boolean
}

/** Offer → download → install of a newer published release; one per app process, shared by its screens. */
class UpdateController(
    private val newerThan: (serverUrl: String, currentVersion: Long) -> AppUpdate?,
    private val download: (update: AppUpdate, target: File, onProgress: (Float) -> Unit) -> Unit,
    private val device: UpdateDevice,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var job: Job? = null

    /** Looks for a newer release, unless an update is already being offered, downloaded or installed. */
    fun check(serverUrl: String?) {
        if (serverUrl == null || job?.isActive == true || _state.value != UpdateState.None) return
        job = scope.launch {
            val update = withContext(io) {
                device.apkFile.delete() // a leftover from an earlier (installed or abandoned) update
                newerThan(serverUrl, device.currentVersion)
            }
            if (update != null && _state.value == UpdateState.None) _state.value = UpdateState.Available(update)
        }
    }

    /** Download (again, after a failure) and then install. */
    fun accept() {
        val update = when (val s = _state.value) {
            is UpdateState.Available -> s.update
            is UpdateState.Failed -> s.update
            else -> return
        }
        _state.value = UpdateState.Downloading(update, 0)
        job = scope.launch {
            val result = withContext(io) {
                val context = coroutineContext
                runCatching {
                    download(update, device.apkFile) { fraction ->
                        context.ensureActive() // "Later" stops the download
                        val percent = (fraction * 100).toInt().coerceIn(0, 100)
                        if ((_state.value as? UpdateState.Downloading)?.percent != percent) {
                            _state.value = UpdateState.Downloading(update, percent)
                        }
                    }
                    device.isNewerBuildOfThisApp(device.apkFile, update.versionCode)
                }
            }
            coroutineContext.ensureActive()
            _state.value = result.fold(
                onSuccess = { ok ->
                    if (ok) UpdateState.Ready(update)
                    else UpdateState.Failed(update, UpdateFailure.NOT_THIS_APP)
                },
                onFailure = { UpdateState.Failed(update, UpdateFailure.DOWNLOAD, it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    /** The next install step for a ready update; null when there is none. */
    fun install(): InstallStep? {
        val ready = _state.value as? UpdateState.Ready ?: return null
        return if (device.canInstall()) {
            _state.value = ready.copy(autoInstall = false, needsPermission = false)
            InstallStep.LaunchInstaller(device.apkFile)
        } else {
            _state.value = ready.copy(autoInstall = false, needsPermission = true)
            InstallStep.AskPermission
        }
    }

    /** Not now: hides the offer until the next check. */
    fun later() {
        job?.cancel()
        _state.value = UpdateState.None
    }
}
