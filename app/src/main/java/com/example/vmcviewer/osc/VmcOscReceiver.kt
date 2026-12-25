package com.example.vmcviewer.osc

import com.example.vmcviewer.model.BonePose
import com.example.vmcviewer.model.PacketLog
import com.example.vmcviewer.model.Quat
import com.example.vmcviewer.model.Vec3
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

class VmcOscReceiver(
    private val onBoneUpdated: (BonePose, PacketLog, Long) -> Unit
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
                        parsePacket(packet.data, packet.length, System.currentTimeMillis())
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

    fun stop() {
        running.set(false)
        socket?.close()
        thread?.join(600)
        thread = null
    }

    private fun createSocket(port: Int, bindIp: String): DatagramSocket {
        val cleanIp = bindIp.trim()
        if (cleanIp.isEmpty() || cleanIp == "0.0.0.0") {
            return DatagramSocket(port)
        }
        return runCatching {
            val addr = InetAddress.getByName(cleanIp)
            val isLocalBindable = addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                NetworkInterface.getByInetAddress(addr) != null
            if (isLocalBindable) DatagramSocket(port, addr) else DatagramSocket(port)
        }.getOrElse {
            DatagramSocket(port)
        }
    }

    private fun parsePacket(data: ByteArray, length: Int, nowMs: Long) {
        if (length < 8) return
        val bb = ByteBuffer.wrap(data, 0, length).order(ByteOrder.BIG_ENDIAN)
        val address = readOscString(bb) ?: return

        if (address == "#bundle") {
            if (bb.remaining() < 8) return
            bb.long
            while (bb.remaining() >= 4) {
                val elemSize = bb.int
                if (elemSize <= 0 || elemSize > bb.remaining()) break
                val start = bb.position()
                val slice = ByteArray(elemSize)
                bb.get(slice)
                parsePacket(slice, slice.size, nowMs)
                bb.position(start + elemSize)
            }
            return
        }

        if (address != "/VMC/Ext/Bone/Pos") return
        val typeTag = readOscString(bb) ?: return
        if (!typeTag.startsWith(",sfffffff")) return

        val boneName = readOscString(bb) ?: return
        if (bb.remaining() < 28) return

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
