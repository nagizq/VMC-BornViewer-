package com.example.vmcviewer.ui

import androidx.lifecycle.ViewModel
import com.example.vmcviewer.network.PoseUdpReceiver
import com.example.vmcviewer.network.UdpReceiverUiState
import kotlinx.coroutines.flow.StateFlow

class PoseUdpViewModel : ViewModel() {
    private val receiver = PoseUdpReceiver()
    val uiState: StateFlow<UdpReceiverUiState> = receiver.uiState

    init {
        startListening(UdpReceiverUiState.DEFAULT_POSE_UDP_PORT)
    }

    fun startListening(port: Int = UdpReceiverUiState.DEFAULT_POSE_UDP_PORT) {
        receiver.start(port)
    }

    fun stopListening() {
        receiver.stop()
    }

    fun toggleListening() {
        val current = uiState.value
        if (current.isListening) {
            stopListening()
        } else {
            startListening(current.port)
        }
    }

    override fun onCleared() {
        receiver.stop()
        super.onCleared()
    }
}
