package com.example.vmcviewer.osc

import com.example.vmcviewer.model.BonePose
import com.example.vmcviewer.model.CoordinateBasis
import com.example.vmcviewer.model.InvertFlags
import com.example.vmcviewer.model.Quat
import com.example.vmcviewer.model.Vec3
import com.example.vmcviewer.model.VmcTxStatus
import com.example.vmcviewer.state.PoseFrameController
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

class VmcOscSender(
    private val onStatusUpdated: (VmcTxStatus) -> Unit
) {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VmcOscSenderThread").apply { isDaemon = true }
    }

    @Volatile
    private var txEnabled: Boolean = false
    @Volatile
    private var targetIp: String = "127.0.0.1"
    @Volatile
    private var targetPort: Int = 39539

    private var socket: DatagramSocket? = null
    private var cachedHost: String? = null
    private var cachedAddr: InetAddress? = null
    private var txPacketCount: Long = 0L
    private val txTimestamps = ArrayDeque<Long>()
    private var lastUiUpdateMs: Long = 0L
    private var lastError: String = "-"

    fun configure(enabled: Boolean, ip: String, port: Int) {
        val cleanIp = ip.trim().ifEmpty { "127.0.0.1" }
        val validPort = port.coerceIn(1024, 65535)
        txEnabled = enabled
        targetIp = cleanIp
        targetPort = validPort

        executor.execute {
            if (!enabled) {
                runCatching { socket?.close() }
                socket = null
                txTimestamps.clear()
                emitStatus(force = true, rateHz = 0f)
            } else {
                lastError = "-"
                emitStatus(force = true, rateHz = currentRate(System.currentTimeMillis()))
            }
        }
    }

    fun sendPoseSnapshot(
        bonesSnapshot: Map<String, BonePose>,
        invertFlags: InvertFlags
    ) {
        if (!txEnabled || bonesSnapshot.isEmpty()) return

        val hipOffset = bonesSnapshot["Hips"]?.pos ?: Vec3()
        val hipXRaw = if (invertFlags.mirrorLeftRight) -hipOffset.x else hipOffset.x
        val hipPos = Vec3(
            x = (hipXRaw * CoordinateBasis.HIPS_SCALE_X)
                .coerceIn(CoordinateBasis.HIPS_MIN_X, CoordinateBasis.HIPS_MAX_X),
            y = (CoordinateBasis.HIPS_BASE_Y - hipOffset.y * CoordinateBasis.HIPS_SCALE_Y)
                .coerceIn(CoordinateBasis.HIPS_MIN_Y, CoordinateBasis.HIPS_MAX_Y),
            z = 0f
        )

        val resolvedBones = TX_BONE_NAMES.map { boneName ->
            val rot = if (boneName == "Head" && !invertFlags.faceRollCorrectionEnabled) {
                Quat()
            } else {
                PoseFrameController.resolveBoneRotation(boneName, bonesSnapshot, invertFlags)
            }
            val pos = if (boneName == "Hips") hipPos else Vec3()
            BonePose(name = boneName, pos = pos, rot = rot)
        }

        executor.execute {
            if (!txEnabled) return@execute
            try {
                val ds = socket ?: DatagramSocket().also { socket = it }
                val host = targetIp
                val addr = if (cachedHost == host && cachedAddr != null) {
                    cachedAddr!!
                } else {
                    InetAddress.getByName(host).also {
                        cachedHost = host
                        cachedAddr = it
                    }
                }
                val port = targetPort

                for (pose in resolvedBones) {
                    val bytes = encodeBonePos(pose)
                    val packet = DatagramPacket(bytes, bytes.size, addr, port)
                    ds.send(packet)
                    txPacketCount++
                }
                val nowMs = System.currentTimeMillis()
                txTimestamps.addLast(nowMs)
                lastError = "-"
                emitStatus(force = false, rateHz = currentRate(nowMs), nowMs = nowMs)
            } catch (e: Exception) {
                val nowMs = System.currentTimeMillis()
                lastError = e.message ?: e::class.java.simpleName
                emitStatus(force = true, rateHz = currentRate(nowMs), nowMs = nowMs)
            }
        }
    }

    fun resetStats() {
        executor.execute {
            txPacketCount = 0L
            txTimestamps.clear()
            lastError = "-"
            emitStatus(force = true, rateHz = 0f)
        }
    }

    fun stop() {
        txEnabled = false
        executor.execute {
            runCatching { socket?.close() }
            socket = null
            txTimestamps.clear()
        }
    }

    fun shutdown() {
        stop()
        executor.shutdown()
    }

    private fun currentRate(nowMs: Long): Float {
        while (txTimestamps.isNotEmpty() && nowMs - txTimestamps.first() > 1000L) {
            txTimestamps.removeFirst()
        }
        return txTimestamps.size.toFloat()
    }

    private fun emitStatus(
        force: Boolean,
        rateHz: Float,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (force || nowMs - lastUiUpdateMs >= 150L) {
            lastUiUpdateMs = nowMs
            onStatusUpdated(
                VmcTxStatus(
                    txEnabled = txEnabled,
                    targetIp = targetIp,
                    targetPort = targetPort,
                    txPacketCount = txPacketCount,
                    txRateHz = rateHz,
                    lastError = lastError
                )
            )
        }
    }

    private fun encodeBonePos(pose: BonePose): ByteArray {
        val addrBytes = oscStringBytes("/VMC/Ext/Bone/Pos")
        val tagBytes = oscStringBytes(",sfffffff")
        val nameBytes = oscStringBytes(pose.name)
        val totalSize = addrBytes.size + tagBytes.size + nameBytes.size + 28
        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
        bb.put(addrBytes)
        bb.put(tagBytes)
        bb.put(nameBytes)
        bb.putFloat(pose.pos.x)
        bb.putFloat(pose.pos.y)
        bb.putFloat(pose.pos.z)
        bb.putFloat(pose.rot.x)
        bb.putFloat(pose.rot.y)
        bb.putFloat(pose.rot.z)
        bb.putFloat(pose.rot.w)
        return bb.array()
    }

    private fun oscStringBytes(value: String): ByteArray {
        val raw = value.toByteArray(Charsets.UTF_8)
        val paddedLen = ((raw.size + 4) / 4) * 4
        return ByteArray(paddedLen).also { out ->
            System.arraycopy(raw, 0, out, 0, raw.size)
        }
    }

    companion object {
        val TX_BONE_NAMES: List<String> = listOf(
            "Hips",
            "Spine",
            "Chest",
            "Head",
            "LeftUpperArm",
            "LeftLowerArm",
            "LeftHand",
            "RightUpperArm",
            "RightLowerArm",
            "RightHand",
            "LeftUpperLeg",
            "LeftLowerLeg",
            "LeftFoot",
            "RightUpperLeg",
            "RightLowerLeg",
            "RightFoot"
        )
    }
}
