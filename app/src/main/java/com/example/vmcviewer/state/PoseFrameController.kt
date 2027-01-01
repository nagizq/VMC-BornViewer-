package com.example.vmcviewer.state

import com.example.vmcviewer.model.BonePose
import com.example.vmcviewer.model.InvertFlags
import com.example.vmcviewer.model.Quat
import com.example.vmcviewer.model.Vec3
import com.example.vmcviewer.osc.DecodedPoseFrame
import kotlin.math.abs

class PoseFrameController(
    private val ttlMs: Long = 2000L,
    private val slerpAlpha: Float = 0.38f,
    private val deadbandRad: Float = 0.021f, // ~1.2 deg
    private val hipsLerpAlpha: Float = 0.32f,
    private val hipsDeadband: Float = 0.008f
) {
    private data class TimedBone(
        val pose: BonePose,
        val lastValidMs: Long
    )

    private val boneStates = mutableMapOf<String, TimedBone>()
    private var lastValidHipsPos: Vec3 = Vec3()
    private var lastValidHipsMs: Long = 0L

    fun applyDecodedFrame(
        frame: DecodedPoseFrame,
        nowMs: Long,
        targetBones: MutableMap<String, BonePose>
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

        // 2. 有効ボーンの SLERP 平滑化＋デッドバンド適用
        frame.bones.forEach { (boneName, incoming) ->
            val prev = boneStates[boneName]
            val smoothedRot = if (prev == null) {
                incoming.rot.normalized()
            } else {
                val dist = prev.pose.rot.angularDistanceRad(incoming.rot)
                if (dist < deadbandRad) {
                    prev.pose.rot
                } else {
                    prev.pose.rot.slerp(incoming.rot, slerpAlpha)
                }
            }
            val pos = if (boneName == "Hips") lastValidHipsPos else incoming.pos
            val updatedPose = BonePose(name = boneName, pos = pos, rot = smoothedRot)
            boneStates[boneName] = TimedBone(pose = updatedPose, lastValidMs = nowMs)
            targetBones[boneName] = updatedPose
        }

        // 3. 欠損/無効ボーンは TTL 内保持、TTL 超過時は緩やかにニュートラルへ戻す
        val keysSnapshot = boneStates.keys.toList()
        for (boneName in keysSnapshot) {
            if (frame.bones.containsKey(boneName)) continue
            val state = boneStates[boneName] ?: continue
            if (nowMs - state.lastValidMs <= ttlMs) {
                val retained = if (boneName == "Hips") {
                    state.pose.copy(pos = lastValidHipsPos)
                } else {
                    state.pose
                }
                targetBones[boneName] = retained
            } else {
                val decayedRot = state.pose.rot.slerp(Quat(), 0.12f)
                val decayedPose = state.pose.copy(rot = decayedRot)
                boneStates[boneName] = state.copy(pose = decayedPose)
                targetBones[boneName] = decayedPose
            }
        }

        if (!frame.bones.containsKey("Hips") && lastValidHipsMs > 0L && nowMs - lastValidHipsMs <= ttlMs) {
            val existingHips = targetBones["Hips"]
            targetBones["Hips"] = (existingHips ?: BonePose(name = "Hips")).copy(pos = lastValidHipsPos)
        }

        return frame.bones.size
    }

    fun reset(targetBones: MutableMap<String, BonePose>) {
        boneStates.clear()
        lastValidHipsPos = Vec3()
        lastValidHipsMs = 0L
        targetBones.clear()
    }

    companion object {
        private val ROT_Z_180 = Quat(0f, 0f, 1f, 0f)

        /**
         * InvertFlags 適用順:
         * 1. mirrorLeftRight（左右ボーン名の入れ替え参照）
         * 2. invertX / invertY / invertZ / negateW（符号反転＋正規化）
         * 3. invertHips180（Hips の 180° Z回転補正）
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

            if (invertFlags.invertHips180 && boneName == "Hips") {
                q = (q * ROT_Z_180).normalized()
            }
            return q
        }
    }
}
