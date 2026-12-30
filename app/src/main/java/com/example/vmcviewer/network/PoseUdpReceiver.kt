package com.example.vmcviewer.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException

data class PoseKeypoint(
    val x: Float,
    val y: Float,
    val score: Float
)

data class UdpPosePacket(
    val type: String,
    val seq: Long,
    val timestampMs: Long,
    val keypoints: List<PoseKeypoint>,
    val receivedAtMs: Long
)

data class UdpReceiverUiState(
    val isListening: Boolean = false,
    val port: Int = DEFAULT_POSE_UDP_PORT,
    val packetCount: Long = 0L,
    val lastError: String? = null,
    val lastPacket: UdpPosePacket? = null
) {
    companion object {
        const val DEFAULT_POSE_UDP_PORT = 39540
    }
}

object PoseUdpParser {
    fun parse(raw: String, receivedAtMs: Long = System.currentTimeMillis()): UdpPosePacket? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null

        return runCatching {
            val obj = JSONObject(trimmed)
            val type = obj.optString("type", "").trim()
            if (type.isEmpty()) return null
            if (!obj.has("seq") || !obj.has("t")) return null

            val seq = obj.getLong("seq")
            val timestampMs = obj.getLong("t")
            val kpArray = obj.optJSONArray("keypoints") ?: return null

            val keypoints = buildList(kpArray.length()) {
                for (i in 0 until kpArray.length()) {
                    val item = kpArray.optJSONArray(i) ?: continue
                    if (item.length() < 3) continue
                    val x = item.optDouble(0, Double.NaN).toFloat()
                    val y = item.optDouble(1, Double.NaN).toFloat()
                    val score = item.optDouble(2, Double.NaN).toFloat()
                    if (x.isFinite() && y.isFinite() && score.isFinite()) {
                        add(PoseKeypoint(x = x, y = y, score = score))
                    }
                }
            }

            UdpPosePacket(
                type = type,
                seq = seq,
                timestampMs = timestampMs,
                keypoints = keypoints,
                receivedAtMs = receivedAtMs
            )
        }.getOrNull()
    }
}

class PoseUdpReceiver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow(UdpReceiverUiState())
    val uiState: StateFlow<UdpReceiverUiState> = _uiState.asStateFlow()

    @Volatile
    private var socket: DatagramSocket? = null
    private var receiveJob: Job? = null

    fun start(port: Int = UdpReceiverUiState.DEFAULT_POSE_UDP_PORT) {
        stop()
        _uiState.update {
            it.copy(
                isListening = true,
                port = port,
                lastError = null
            )
        }

        receiveJob = scope.launch {
            var ds: DatagramSocket? = null
            try {
                ds = DatagramSocket(null).apply {
                    reuseAddress = true
                    soTimeout = 1000
                    bind(InetSocketAddress(port))
                }
                socket = ds

                val buf = ByteArray(8192)
                while (isActive) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        ds.receive(packet)
                        val nowMs = System.currentTimeMillis()
                        val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val parsed = PoseUdpParser.parse(raw, nowMs)
                        if (parsed != null) {
                            _uiState.update { current ->
                                current.copy(
                                    packetCount = current.packetCount + 1L,
                                    lastPacket = parsed,
                                    lastError = null
                                )
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // 1秒タイムアウトごとにキャンセル状態を確認して継続
                    } catch (e: SocketException) {
                        if (isActive) {
                            _uiState.update { it.copy(lastError = e.message ?: "Socket error") }
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isListening = false,
                        lastError = e.message ?: e::class.java.simpleName
                    )
                }
            } finally {
                runCatching { ds?.close() }
                if (socket === ds) {
                    socket = null
                }
                _uiState.update { it.copy(isListening = false) }
            }
        }
    }

    fun stop() {
        val job = receiveJob
        receiveJob = null
        job?.cancel()
        runCatching { socket?.close() }
        socket = null
        _uiState.update { it.copy(isListening = false) }
    }
}
