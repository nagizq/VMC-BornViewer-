package com.example.vmcviewer.state

import com.example.vmcviewer.model.BonePose
import com.example.vmcviewer.model.InvertFlags
import com.example.vmcviewer.model.Quat
import com.example.vmcviewer.model.Vec3
import com.example.vmcviewer.osc.DecodedPoseFrame
import kotlin.math.abs

class PoseFrameController(
    private val ttlMs: Long = 2000L,
    private val slerpAlpha: Float = 0.48f,
    private val deadbandRad: Float = 0.026f, // ~1.5 deg
    private val hipsLerpAlpha: Float = 0.40f,
    private val hipsDeadband: Float = 0.010f,
    private val restWindowMs: Long = 2000L,
    private val maxDeltaDeg: Float = 45f
) {
    private data class TimedBone(
        val pose: BonePose,
        val lastValidMs: Long,
        val consecutiveSpikeCount: Int = 0
    )

    private val maxDeltaRad: Float = Math.toRadians(maxDeltaDeg.toDouble()).toFloat()
    private val boneStates = mutableMapOf<String, TimedBone>()
    private val recentSamples = mutableMapOf<String, ArrayDeque<Pair<Long, Quat>>>()
    private val restQuatMap = mutableMapOf<String, Quat>()
    private var lastValidHipsPos: Vec3 = Vec3()
    private var lastValidHipsMs: Long = 0L

    var spikeSuppressedCount: Long = 0L
        private set

    fun isRestCalibrated(): Boolean = restQuatMap.isNotEmpty()

    private fun applyRestOffset(boneName: String, rawRot: Quat): Quat {
        val currentNorm = rawRot.normalized()
        // Hips は Invert Hips 180° による正立維持を崩さないため基準オフセット対象外
        if (boneName == "Hips") return currentNorm
        val rest = restQuatMap[boneName] ?: return currentNorm
        val rel = (rest.inverse() * currentNorm).normalized()
        return if (rel.x.isFinite() && rel.y.isFinite() && rel.z.isFinite() && rel.w.isFinite()) {
            rel
        } else {
            currentNorm
        }
    }

    fun applyDecodedFrame(
        frame: DecodedPoseFrame,
        nowMs: Long,
        targetBones: MutableMap<String, BonePose>,
        spikeLimiterEnabled: Boolean = true
    ): Int {
        // 1. hips ルートオフセット更新（valid=false 時は TTL 内保持）
        if (frame.hipsValid && frame.hipsPos != null) {
            val dx = frame.hipsPos.x - lastValidHipsPos.x
            val dy = frame.hipsPos.y - lastValidHipsPos.y
            if (lastValidHipsMs == 0L) {
                lastValidHipsPos = frame.hipsPos
            } else if (abs(dx) >= hipsDeadband || abs(dy) >= hipsDeadband) {
                lastValidHipsPos = Vec3(
                    x = lastValidHipsPos.x + dx * hipsLerpAlpha,
                    y = lastValidHipsPos.y + dy * hipsLerpAlpha,
                    z = 0f
                )
            }
            lastValidHipsMs = nowMs
        }

        // 2. 有効ボーンの最短弧連続化・1段スパイク制限・SLERP 平滑化・基準オフセット適用
        frame.bones.forEach { (boneName, incoming) ->
            val prev = boneStates[boneName]
            val rawNorm = incoming.rot.normalized()
            val normIncoming = if (prev != null) rawNorm.ensureSameHemisphere(prev.pose.rot) else rawNorm

            var nextConsecutiveSpike = 0
            var isSingleSpikeClamped = false
            val targetForSlerp: Quat
            if (spikeLimiterEnabled && prev != null) {
                val rawDist = prev.pose.rot.angularDistanceRad(normIncoming)
                if (rawDist > maxDeltaRad) {
                    val streak = prev.consecutiveSpikeCount + 1
                    if (streak < 2) {
                        // 単発スパイク: 1フレーム最大変化角（maxDeltaRad）までに SLERP クランプ
                        val clampFactor = (maxDeltaRad / rawDist).coerceIn(0.08f, 0.40f)
                        targetForSlerp = prev.pose.rot.slerp(normIncoming, clampFactor)
                        nextConsecutiveSpike = streak
                        isSingleSpikeClamped = true
                        spikeSuppressedCount++
                    } else {
                        // 2フレーム連続で閾値超え: 実動作とみなして追従許可
                        targetForSlerp = normIncoming
                        nextConsecutiveSpike = 0
                    }
                } else {
                    targetForSlerp = normIncoming
                }
            } else {
                targetForSlerp = normIncoming
            }

            // 単発スパイク時は基準サンプルを汚染しない
            if (nextConsecutiveSpike == 0) {
                val queue = recentSamples.getOrPut(boneName) { ArrayDeque() }
                queue.addLast(nowMs to normIncoming)
                while (queue.isNotEmpty() && nowMs - queue.first().first > restWindowMs) {
                    queue.removeFirst()
                }
            }

            val smoothedRot = if (prev == null) {
                targetForSlerp
            } else if (isSingleSpikeClamped) {
                // スパイク時は二重減衰させずクランプ済みターゲットを採用
                targetForSlerp
            } else {
                val dist = prev.pose.rot.angularDistanceRad(targetForSlerp)
                if (dist < deadbandRad) {
                    prev.pose.rot
                } else {
                    prev.pose.rot.slerp(targetForSlerp, slerpAlpha)
                }
            }
            val pos = if (boneName == "Hips") lastValidHipsPos else incoming.pos
            val rawPose = BonePose(name = boneName, pos = pos, rot = smoothedRot)
            boneStates[boneName] = TimedBone(
                pose = rawPose,
                lastValidMs = nowMs,
                consecutiveSpikeCount = nextConsecutiveSpike
            )
            targetBones[boneName] = rawPose.copy(rot = applyRestOffset(boneName, smoothedRot))
        }

        // 3. 欠損/無効ボーンは TTL 内保持、TTL 超過時は緩やかにニュートラルへ戻す
        val keysSnapshot = boneStates.keys.toList()
        for (boneName in keysSnapshot) {
            if (frame.bones.containsKey(boneName)) continue
            val state = boneStates[boneName] ?: continue
            if (nowMs - state.lastValidMs <= ttlMs) {
                val retainedRaw = if (boneName == "Hips") {
                    state.pose.copy(pos = lastValidHipsPos)
                } else {
                    state.pose
                }
                targetBones[boneName] = retainedRaw.copy(rot = applyRestOffset(boneName, retainedRaw.rot))
            } else {
                val decayedRot = state.pose.rot.slerp(Quat(), 0.12f)
                val decayedRaw = state.pose.copy(rot = decayedRot)
                boneStates[boneName] = state.copy(pose = decayedRaw, consecutiveSpikeCount = 0)
                targetBones[boneName] = decayedRaw.copy(rot = applyRestOffset(boneName, decayedRot))
            }
        }

        if (!frame.bones.containsKey("Hips") && lastValidHipsMs > 0L && nowMs - lastValidHipsMs <= ttlMs) {
            val existingHips = targetBones["Hips"]
            targetBones["Hips"] = (existingHips ?: BonePose(name = "Hips")).copy(pos = lastValidHipsPos)
        }

        return frame.bones.size
    }

    /**
     * 直近 2 秒間（restWindowMs）の有効サンプルを SLERP 集約し、基準姿勢として保存する。
     * サンプルが無い場合は現在の有効姿勢を使用する。
     */
    fun captureRestPose(
        nowMs: Long = System.currentTimeMillis(),
        targetBones: MutableMap<String, BonePose>
    ): Boolean {
        if (boneStates.isEmpty()) return false
        restQuatMap.clear()

        boneStates.forEach { (boneName, state) ->
            if (boneName == "Hips") return@forEach
            val queue = recentSamples[boneName]
            while (queue != null && queue.isNotEmpty() && nowMs - queue.first().first > restWindowMs) {
                queue.removeFirst()
            }
            val averaged = if (queue != null && queue.isNotEmpty()) {
                var acc = queue.first().second.normalized()
                var count = 1
                val iter = queue.iterator()
                iter.next() // skip first
                while (iter.hasNext()) {
                    count++
                    val nextQ = iter.next().second.normalized()
                    acc = acc.slerp(nextQ, 1f / count.toFloat())
                }
                acc
            } else {
                state.pose.rot.normalized()
            }
            restQuatMap[boneName] = averaged
            targetBones[boneName] = state.pose.copy(rot = applyRestOffset(boneName, state.pose.rot))
        }
        return restQuatMap.isNotEmpty()
    }

    fun clearRestPose(targetBones: MutableMap<String, BonePose>) {
        restQuatMap.clear()
        boneStates.forEach { (boneName, state) ->
            targetBones[boneName] = state.pose
        }
    }

    fun reset(targetBones: MutableMap<String, BonePose>) {
        boneStates.clear()
        recentSamples.clear()
        restQuatMap.clear()
        lastValidHipsPos = Vec3()
        lastValidHipsMs = 0L
        spikeSuppressedCount = 0L
        targetBones.clear()
    }

    companion object {
        private val ROT_Z_180 = Quat(0f, 0f, 1f, 0f)
        private const val HALF_PI_RAD = (Math.PI / 2.0).toFloat()
        private const val HIPS_MAX_TILT_RAD = 0.1745f // ~10 deg
        private const val UPPER_ARM_TWIST_DAMP = 0.15f
        // 前腕を前方（+Z: お腹/カメラ側）へ約12°傾けるバイアス (sin(6°)=0.1045, cos(6°)=0.9945)
        private val LEFT_FOREARM_FORWARD_BIAS = Quat(0f, -0.1045f, 0f, 0.9945f)
        private val RIGHT_FOREARM_FORWARD_BIAS = Quat(0f, 0.1045f, 0f, 0.9945f)

        /**
         * InvertFlags 適用順:
         * 1. mirrorLeftRight（左右ボーン名の入れ替え参照）
         * 2. invertX / invertY / invertZ / negateW（符号反転＋正規化）
         * 3. Hips: invertHips180 → stabilizeHipsRoll（±10°クランプ）
         * 4. Arm: armAdductionZInvert → UpperArm twist抑制 → Forearm前方バイアス
         */
        fun resolveBoneRotation(
            boneName: String,
            bones: Map<String, BonePose>,
            invertFlags: InvertFlags
        ): Quat {
            val mirroredName = if (invertFlags.mirrorLeftRight) {
                when {
                    boneName.startsWith("Left") -> "Right" + boneName.removePrefix("Left")
                    boneName.startsWith("Right") -> "Left" + boneName.removePrefix("Right")
                    else -> boneName
                }
            } else {
                boneName
            }
            val src = bones[mirroredName] ?: bones[boneName] ?: return Quat()
            val r = src.rot
            var q = Quat(
                x = if (invertFlags.invertX) -r.x else r.x,
                y = if (invertFlags.invertY) -r.y else r.y,
                z = if (invertFlags.invertZ) -r.z else r.z,
                w = if (invertFlags.negateW) -r.w else r.w
            ).normalized()

            if (boneName == "Hips") {
                if (invertFlags.invertHips180) {
                    q = (q * ROT_Z_180).normalized()
                }
                if (invertFlags.stabilizeHipsRoll) {
                    val identity = Quat()
                    val pole = if (q.angularDistanceRad(identity) <= HALF_PI_RAD) identity else ROT_Z_180
                    val damped = pole.slerp(q, 0.22f)
                    val tilt = pole.angularDistanceRad(damped)
                    q = if (tilt > HIPS_MAX_TILT_RAD && tilt > 1e-4f) {
                        pole.slerp(damped, HIPS_MAX_TILT_RAD / tilt)
                    } else {
                        damped
                    }
                }
            }

            val isArmBone = boneName == "LeftUpperArm" || boneName == "RightUpperArm" ||
                boneName == "LeftLowerArm" || boneName == "RightLowerArm"
            if (isArmBone && invertFlags.armAdductionZInvert) {
                q = Quat(q.x, q.y, -q.z, q.w).normalized()
            }

            if ((boneName == "LeftUpperArm" || boneName == "RightUpperArm") && invertFlags.suppressUpperArmTwist) {
                q = Quat(q.x * UPPER_ARM_TWIST_DAMP, q.y * UPPER_ARM_TWIST_DAMP, q.z, q.w).normalized()
            }

            if (invertFlags.forearmForwardBias) {
                when (boneName) {
                    "LeftLowerArm" -> q = (q * LEFT_FOREARM_FORWARD_BIAS).normalized()
                    "RightLowerArm" -> q = (q * RIGHT_FOREARM_FORWARD_BIAS).normalized()
                }
            }

            return q
        }
    }
}
