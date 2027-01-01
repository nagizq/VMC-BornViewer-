package com.example.vmcviewer.osc

import com.example.vmcviewer.model.BonePose
import com.example.vmcviewer.model.PacketLog
import com.example.vmcviewer.model.Quat
import com.example.vmcviewer.model.Vec3
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

data class RawPacketEvent(
    val sender: String,
    val byteCount: Int,
    val errorReason: String,
    val preview: String,
    val nowMs: Long,
    val isJson: Boolean = false,
    val jsonType: String? = null,
    val jsonSeq: String? = null,
    val jsonPayload: String? = null
)

class VmcOscReceiver(
    private val onBoneUpdated: (BonePose, PacketLog, Long) -> Unit,
    private val onRawPacket: (RawPacketEvent) -> Unit = {},
    private val onPoseFrame: (DecodedPoseFrame, PacketLog, Long) -> Unit = { _, _, _ -> },
    private val faceRollCorrectionEnabledProvider: () -> Boolean = { false }
) {
    private val running = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    fun start(port: Int, bindIp: String = "0.0.0.0") {
        stop()
        running.set(true)
        thread = Thread({
            try {
                val ds = createSocket(port, bindIp).apply { soTimeout = 500 }
                socket = ds
                val buf = ByteArray(4096)
                while (running.get()) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        ds.receive(packet)
                        val nowMs = System.currentTimeMillis()
                        val sender = "${packet.address?.hostAddress ?: "?"}:${packet.port}"
                        val length = packet.length
                        val preview = buildPreview(packet.data, length)
                        val err = parsePacket(packet.data, length, nowMs) ?: "-"
                        val event = if (err == "non_osc(json)") {
                            buildJsonRawEvent(packet.data, length, sender, preview, nowMs)
                        } else {
                            RawPacketEvent(
                                sender = sender,
                                byteCount = length,
                                errorReason = err,
                                preview = preview,
                                nowMs = nowMs
                            )
                        }
                        onRawPacket(event)
                    } catch (_: java.net.SocketTimeoutException) {
                    }
                }
            } catch (_: SocketException) {
            } finally {
                socket?.close()
                socket = null
            }
        }, "VmcOscReceiverThread").apply { isDaemon = true; start() }
    }

    private fun buildJsonRawEvent(
        data: ByteArray,
        length: Int,
        sender: String,
        preview: String,
        nowMs: Long
    ): RawPacketEvent {
        val rawText = String(data, 0, length, Charsets.UTF_8).trim()
        var jsonType = "-"
        var jsonSeq = "-"
        runCatching {
            val obj = JSONObject(rawText)
            jsonType = obj.optString("type", "").trim().ifEmpty { "-" }
            if (obj.has("seq")) {
                jsonSeq = obj.opt("seq")?.toString() ?: "-"
            }
        }
        if (jsonType == "pose_frame") {
            PoseFrameJsonDecoder.decode(
                rawJson = rawText,
                faceRollCorrectionEnabled = faceRollCorrectionEnabledProvider()
            )?.let { frame ->
                val log = PacketLog(
                    address = "pose_frame",
                    boneName = "seq:${frame.seq} (${frame.bones.size}b)",
                    summary = "score=${frame.score} kpt=${frame.validKpts}/${frame.boneKpts}",
                    timestampMs = nowMs
                )
                onPoseFrame(frame, log, nowMs)
            }
        }
        return RawPacketEvent(
            sender = sender,
            byteCount = length,
            errorReason = "non_osc(json)",
            preview = preview,
            nowMs = nowMs,
            isJson = true,
            jsonType = jsonType,
            jsonSeq = jsonSeq,
            jsonPayload = rawText
        )
    }

    fun stop() {
        running.set(false)
        socket?.close()
        thread?.join(600)
        thread = null
    }

    private fun createSocket(port: Int, bindIp: String): DatagramSocket {
        val cleanIp = bindIp.trim()
        if (cleanIp.isEmpty() || cleanIp == "0.0.0.0") {
            return DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
        }
        return runCatching {
            val addr = InetAddress.getByName(cleanIp)
            val isLocalBindable = addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                NetworkInterface.getByInetAddress(addr) != null
            DatagramSocket(null).apply {
                reuseAddress = true
                if (isLocalBindable) bind(InetSocketAddress(addr, port)) else bind(InetSocketAddress(port))
            }
        }.getOrElse {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
        }
    }

    private fun buildPreview(data: ByteArray, length: Int): String {
        if (length <= 0) return "<empty>"
        val asciiLen = minOf(length, 24)
        val ascii = buildString(asciiLen) {
            for (i in 0 until asciiLen) {
                val b = data[i].toInt() and 0xFF
                append(if (b in 0x20..0x7E) b.toChar() else '.')
            }
        }
        val hexLen = minOf(length, 8)
        val hex = buildString(hexLen * 2) {
            for (i in 0 until hexLen) {
                append("%02X".format(data[i].toInt() and 0xFF))
            }
        }
        return "$ascii [$hex]"
    }

    private fun parsePacket(data: ByteArray, length: Int, nowMs: Long): String? {
        if (length < 8) return "too_short(${length}B)"
        if (data[0] == '{'.code.toByte()) return "non_osc(json)"

        val bb = ByteBuffer.wrap(data, 0, length).order(ByteOrder.BIG_ENDIAN)
        val address = readOscString(bb) ?: return "osc_addr_invalid"

        if (address == "#bundle") {
            if (bb.remaining() < 8) return "bundle_truncated"
            bb.long
            var updatedAny = false
            var lastBundleErr: String? = null
            while (bb.remaining() >= 4) {
                val elemSize = bb.int
                if (elemSize <= 0 || elemSize > bb.remaining()) {
                    lastBundleErr = "bundle_elem_size"
                    break
                }
                val start = bb.position()
                val slice = ByteArray(elemSize)
                bb.get(slice)
                val elemErr = parsePacket(slice, slice.size, nowMs)
                if (elemErr == null) {
                    updatedAny = true
                } else {
                    lastBundleErr = elemErr
                }
                bb.position(start + elemSize)
            }
            return if (updatedAny) null else (lastBundleErr ?: "bundle_empty")
        }

        if (address != "/VMC/Ext/Bone/Pos") return "addr:$address"
        val typeTag = readOscString(bb) ?: return "missing_typetag"
        if (!typeTag.startsWith(",sfffffff")) return "typetag:$typeTag"

        val boneName = readOscString(bb) ?: return "missing_bone_name"
        if (bb.remaining() < 28) return "payload_short(${bb.remaining()}B)"

        val px = bb.float
        val py = bb.float
        val pz = bb.float
        val qx = bb.float
        val qy = bb.float
        val qz = bb.float
        val qw = bb.float

        val pose = BonePose(
            name = boneName,
            pos = Vec3(px, py, pz),
            rot = Quat(qx, qy, qz, qw)
        )
        val log = PacketLog(
            address = address,
            boneName = boneName,
            summary = "q=(%.2f, %.2f, %.2f, %.2f)".format(qx, qy, qz, qw),
            timestampMs = nowMs
        )
        onBoneUpdated(pose, log, nowMs)
        return null
    }

    private fun readOscString(bb: ByteBuffer): String? {
        val start = bb.position()
        var end = start
        while (end < bb.limit() && bb.get(end) != 0.toByte()) {
            end++
        }
        if (end >= bb.limit()) return null
        val bytes = ByteArray(end - start)
        bb.get(bytes)
        val paddedEnd = ((end + 4) / 4) * 4
        if (paddedEnd > bb.limit()) return null
        bb.position(paddedEnd)
        return String(bytes, Charsets.UTF_8)
    }
}
