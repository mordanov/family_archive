package com.familyarchive.tv.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.familyarchive.tv.net.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** [pair] is [PairingFlow.run]: drives one pairing attempt, returns true once paired. */
class PairingViewModel(
    private val pair: suspend (serverUrl: String, onState: (PairingState) -> Unit) -> Boolean,
    private val onPaired: () -> Unit,
) : ViewModel() {
    private var serverUrl = DEFAULT_SERVER_URL
    private var job: Job? = null
    private var paused = false
    private val _state = MutableStateFlow<PairingState>(PairingState.EnterServer(serverUrl))
    val state: StateFlow<PairingState> = _state.asStateFlow()

    fun start(serverUrl: String) {
        this.serverUrl = serverUrl.trim()
        paused = false
        job?.cancel()
        job = viewModelScope.launch {
            try {
                if (pair(this@PairingViewModel.serverUrl) { _state.value = it }) onPaired()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = PairingState.Failed(errorMessage(e))
            }
        }
    }

    fun retry() = start(serverUrl)

    fun editServer() {
        paused = false
        job?.cancel()
        _state.value = PairingState.EnterServer(serverUrl)
    }

    /** App left the foreground: stop polling so no codes are created in the background. */
    fun pause() {
        val s = _state.value
        if (s !is PairingState.Requesting && s !is PairingState.ShowCode) return
        job?.cancel()
        paused = true
        _state.value = PairingState.Requesting
    }

    /** Back in the foreground: the old code may have expired meanwhile, so request a fresh one. */
    fun resume() {
        if (paused) start(serverUrl)
    }
}
