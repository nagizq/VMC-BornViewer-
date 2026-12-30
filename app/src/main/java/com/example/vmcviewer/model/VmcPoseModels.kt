package com.example.vmcviewer.model

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)
}

data class Quat(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f) {
    fun normalized(): Quat {
        val lenSq = x * x + y * y + z * z + w * w
        if (lenSq < 1e-8f) return Quat()
        val invLen = 1f / sqrt(lenSq)
        return Quat(x * invLen, y * invLen, z * invLen, w * invLen)
    }

    operator fun times(other: Quat): Quat = Quat(
        x = w * other.x + x * other.w + y * other.z - z * other.y,
        y = w * other.y - x * other.z + y * other.w + z * other.x,
        z = w * other.z + x * other.y - y * other.x + z * other.w,
        w = w * other.w - x * other.x - y * other.y - z * other.z
    )

    fun rotate(v: Vec3): Vec3 {
        val n = normalized()
        val tx = 2f * (n.y * v.z - n.z * v.y)
        val ty = 2f * (n.z * v.x - n.x * v.z)
        val tz = 2f * (n.x * v.y - n.y * v.x)
        return Vec3(
            x = v.x + n.w * tx + (n.y * tz - n.z * ty),
            y = v.y + n.w * ty + (n.z * tx - n.x * tz),
            z = v.z + n.w * tz + (n.x * ty - n.y * tx)
        )
    }

    fun toEulerDeg(): Vec3 {
        val sinrCosp = 2f * (w * x + y * z)
        val cosrCosp = 1f - 2f * (x * x + y * y)
        val roll = atan2(sinrCosp, cosrCosp)

        val sinp = 2f * (w * y - z * x)
        val pitch = if (kotlin.math.abs(sinp) >= 1f) {
            java.lang.Math.copySign(Math.PI.toFloat() / 2f, sinp)
        } else {
            asin(sinp)
        }

        val sinyCosp = 2f * (w * z + x * y)
        val cosyCosp = 1f - 2f * (y * y + z * z)
        val yaw = atan2(sinyCosp, cosyCosp)

        val toDeg = 180f / Math.PI.toFloat()
        return Vec3(roll * toDeg, pitch * toDeg, yaw * toDeg)
    }
}

data class BonePose(
    val name: String,
    val pos: Vec3 = Vec3(),
    val rot: Quat = Quat()
)

data class InvertFlags(
    val invertX: Boolean = false,
    val invertY: Boolean = false,
    val invertZ: Boolean = false,
    val negateW: Boolean = false,
    val mirrorLeftRight: Boolean = false
)

data class PacketLog(
    val address: String = "-",
    val boneName: String = "-",
    val summary: String = "待機中",
    val timestampMs: Long = 0L
)

data class RxDebugState(
    val rxCount: Long = 0L,
    val lastSender: String = "-",
    val lastErr: String = "-",
    val preview: String = "-",
    val jsonRxCount: Long = 0L,
    val lastJsonType: String = "-",
    val lastJsonSeq: String = "-",
    val lastJsonPayload: String = "-"
)

/**
 * 将来の受信側プロファイル（プロトコル種別・カメラ/音声メモ等）へ拡張しやすいプリセットモデル
 */
data class EndpointProfile(
    val id: String,
    val label: String,
    val hostIp: String,
    val port: Int,
    val protocol: String = "VMC_OSC_UDP",
    val note: String = ""
)
