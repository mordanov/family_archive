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

class PairingViewModel(
    private val flow: PairingFlow,
    private val onPaired: () -> Unit,
) : ViewModel() {
    private var serverUrl = DEFAULT_SERVER_URL
    private var job: Job? = null
    private val _state = MutableStateFlow<PairingState>(PairingState.EnterServer(serverUrl))
    val state: StateFlow<PairingState> = _state.asStateFlow()

    fun start(serverUrl: String) {
        this.serverUrl = serverUrl.trim()
        job?.cancel()
        job = viewModelScope.launch {
            try {
                flow.run(this@PairingViewModel.serverUrl) { _state.value = it }
                onPaired()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = PairingState.Failed(errorMessage(e))
            }
        }
    }

    fun retry() = start(serverUrl)

    fun editServer() {
        job?.cancel()
        _state.value = PairingState.EnterServer(serverUrl)
    }
}
