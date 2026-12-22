package com.example.vmcviewer.model

private fun copySignCompat(magnitude: Float, sign: Float): Float {
    val mag = kotlin.math.abs(magnitude)
    return if (sign < 0f || sign.toBits() < 0) -mag else mag
}

private fun copySignCompat(magnitude: Double, sign: Double): Double {
    val mag = kotlin.math.abs(magnitude)
    return if (sign < 0.0 || sign.toBits() < 0L) -mag else mag
}


import kotlin.math.asin
import kotlin.math.atan2

data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)

data class Quat(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f) {
    fun toEulerDeg(): Vec3 {
        val sinrCosp = 2f * (w * x + y * z)
        val cosrCosp = 1f - 2f * (x * x + y * y)
        val roll = atan2(sinrCosp, cosrCosp)

        val sinp = 2f * (w * y - z * x)
        val pitch = if (kotlin.math.abs(sinp) >= 1f) {
            kotlin.math.copySignCompat(Math.PI.toFloat() / 2f, sinp)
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
