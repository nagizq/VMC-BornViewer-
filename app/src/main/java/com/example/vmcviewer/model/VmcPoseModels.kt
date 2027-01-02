package com.example.vmcviewer.model

import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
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

    fun angularDistanceRad(other: Quat): Float {
        val a = normalized()
        val b = other.normalized()
        val dot = kotlin.math.abs(a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w).coerceIn(0f, 1f)
        return 2f * acos(dot)
    }

    fun slerp(target: Quat, t: Float): Quat {
        val clampedT = t.coerceIn(0f, 1f)
        val a = normalized()
        val b0 = target.normalized()
        var dot = a.x * b0.x + a.y * b0.y + a.z * b0.z + a.w * b0.w
        var bx = b0.x
        var by = b0.y
        var bz = b0.z
        var bw = b0.w
        if (dot < 0f) {
            dot = -dot
            bx = -bx
            by = -by
            bz = -bz
            bw = -bw
        }
        if (dot > 0.9995f) {
            return Quat(
                x = a.x + clampedT * (bx - a.x),
                y = a.y + clampedT * (by - a.y),
                z = a.z + clampedT * (bz - a.z),
                w = a.w + clampedT * (bw - a.w)
            ).normalized()
        }
        val theta0 = acos(dot.coerceIn(-1f, 1f))
        val theta = theta0 * clampedT
        val sinTheta = sin(theta)
        val sinTheta0 = sin(theta0)
        val s0 = cos(theta) - dot * sinTheta / sinTheta0
        val s1 = sinTheta / sinTheta0
        return Quat(
            x = s0 * a.x + s1 * bx,
            y = s0 * a.y + s1 * by,
            z = s0 * a.z + s1 * bz,
            w = s0 * a.w + s1 * bw
        ).normalized()
    }

    fun inverse(): Quat {
        val n = normalized()
        val inv = Quat(-n.x, -n.y, -n.z, n.w)
        return if (inv.x.isFinite() && inv.y.isFinite() && inv.z.isFinite() && inv.w.isFinite()) inv else Quat()
    }

    fun ensureSameHemisphere(reference: Quat): Quat {
        val dot = x * reference.x + y * reference.y + z * reference.z + w * reference.w
        return if (dot < 0f) Quat(-x, -y, -z, -w) else this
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

enum class CoordinateBasis(val label: String) {
    CAMERA_2D_UPRIGHT("2D推論基準 (Hips 180°整合・画面クランプ)");

    companion object {
        const val HIPS_SCALE_X = 0.45f
        const val HIPS_SCALE_Y = 0.25f
        const val HIPS_MIN_X = -0.6f
        const val HIPS_MAX_X = 0.6f
        const val HIPS_BASE_Y = 0.85f
        const val HIPS_MIN_Y = 0.45f
        const val HIPS_MAX_Y = 1.25f
    }
}

data class InvertFlags(
    val invertX: Boolean = false,
    val invertY: Boolean = false,
    val invertZ: Boolean = false,
    val negateW: Boolean = false,
    val mirrorLeftRight: Boolean = false,
    val invertHips180: Boolean = false,
    val stabilizeHipsRoll: Boolean = true,
    val armAdductionZInvert: Boolean = true,
    val suppressUpperArmTwist: Boolean = true,
    val forearmForwardBias: Boolean = true,
    val faceRollCorrectionEnabled: Boolean = false,
    val spikeLimiterEnabled: Boolean = true,
    val coordinateBasis: CoordinateBasis = CoordinateBasis.CAMERA_2D_UPRIGHT
)

data class ColliderConfig(
    val enabled: Boolean = true,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val offsetZ: Float = 0f,
    val torsoRadius: Float = 0.16f,
    val armRadius: Float = 0.065f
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
    val lastJsonPayload: String = "-",
    val lastPoseSeq: Long = 0L,
    val lastValidKpts: Int = 0,
    val lastBoneKpts: Int = 0,
    val lastHipsValid: Boolean = false,
    val lastAppliedBonesCount: Int = 0,
    val isRestCalibrated: Boolean = false,
    val spikeSuppressedCount: Long = 0L
)

data class VmcTxStatus(
    val txEnabled: Boolean = false,
    val targetIp: String = "127.0.0.1",
    val targetPort: Int = 39539,
    val txPacketCount: Long = 0L,
    val txRateHz: Float = 0f,
    val lastError: String = "-"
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
