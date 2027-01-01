package com.example.vmcviewer.osc

import com.example.vmcviewer.model.BonePose
import com.example.vmcviewer.model.Quat
import com.example.vmcviewer.model.Vec3
import org.json.JSONObject

data class DecodedPoseFrame(
    val seq: Long,
    val score: Int,
    val validKpts: Int,
    val boneKpts: Int,
    val hipsValid: Boolean,
    val hipsPos: Vec3?,
    val bones: Map<String, BonePose>
)

/**
 * `type == "pose_frame"` かつ `ok == true` の JSON ペイロードをデコードする。
 *
 * 顔除外ポリシー:
 * - COCO 0〜4 (nose / eyes / ears) 由来の顔向き推定・頭部ロール補正は適用しない。
 * - [faceRollCorrectionEnabled] が false（既定）のとき、`Head` ボーンはニュートラル維持
 *   （描画時は Spine/Chest に追従）とし、上流 `Head` 回転はスキップする。
 */
object PoseFrameJsonDecoder {
    private val BONE_ALIASES: Map<String, String> = mapOf(
        "Hips" to "Hips",
        "Spine" to "Spine",
        "Chest" to "Chest",
        "UpperChest" to "Chest",
        "Head" to "Head",
        "LeftUpperArm" to "LeftUpperArm",
        "RightUpperArm" to "RightUpperArm",
        "LeftLowerArm" to "LeftLowerArm",
        "RightLowerArm" to "RightLowerArm",
        "LeftHand" to "LeftHand",
        "RightHand" to "RightHand",
        "LeftUpperLeg" to "LeftUpperLeg",
        "RightUpperLeg" to "RightUpperLeg",
        "LeftThigh" to "LeftUpperLeg",
        "RightThigh" to "RightUpperLeg",
        "LeftLowerLeg" to "LeftLowerLeg",
        "RightLowerLeg" to "RightLowerLeg",
        "LeftShin" to "LeftLowerLeg",
        "RightShin" to "RightLowerLeg",
        "LeftKnee" to "LeftLowerLeg",
        "RightKnee" to "RightLowerLeg",
        "LeftFoot" to "LeftFoot",
        "RightFoot" to "RightFoot"
    )

    private val EXCLUDED_FACE_KEYS: Set<String> = setOf(
        "Nose", "LeftEye", "RightEye", "LeftEar", "RightEar",
        "Face", "FaceRoll", "Jaw", "LeftEyeBall", "RightEyeBall"
    )

    fun decode(
        rawJson: String,
        faceRollCorrectionEnabled: Boolean = false
    ): DecodedPoseFrame? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null

        return runCatching {
            val obj = JSONObject(trimmed)
            if (obj.optString("type", "").trim() != "pose_frame") return null
            if (!obj.optBoolean("ok", false)) return null

            val seq = obj.optLong("seq", 0L)
            val score = obj.optInt("score", 0)
            val validKpts = obj.optInt("valid_kpts", 0)
            val boneKpts = obj.optInt("bone_kpts", 0)

            var hipsValid = false
            var hipsPos: Vec3? = null
            obj.optJSONObject("hips")?.let { hipsObj ->
                if (hipsObj.optBoolean("valid", false)) {
                    val cx = hipsObj.optDouble("cx", Double.NaN).toFloat()
                    val cy = hipsObj.optDouble("cy", Double.NaN).toFloat()
                    if (cx.isFinite() && cy.isFinite()) {
                        hipsValid = true
                        hipsPos = Vec3(cx, cy, 0f)
                    }
                }
            }

            val decodedBones = LinkedHashMap<String, BonePose>()
            val bonesObj = obj.optJSONObject("bones")
            if (bonesObj != null) {
                val keys = bonesObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    if (rawKey in EXCLUDED_FACE_KEYS) continue

                    val canonicalName = BONE_ALIASES[rawKey] ?: continue
                    if (canonicalName == "Head" && !faceRollCorrectionEnabled) {
                        // COCO 0〜4 顔推定・頭部ロール補正を除外（Spine/Chest 追従のみ）
                        continue
                    }

                    // 一次名（例: Chest）が既にデコード済みならエイリアス（UpperChest）で上書きしない
                    if (rawKey != canonicalName && decodedBones.containsKey(canonicalName)) {
                        continue
                    }

                    val boneObj = bonesObj.optJSONObject(rawKey) ?: continue
                    if (!boneObj.optBoolean("valid", false)) continue

                    val qArr = boneObj.optJSONArray("q") ?: continue
                    if (qArr.length() < 4) continue

                    val qx = qArr.optDouble(0, Double.NaN).toFloat()
                    val qy = qArr.optDouble(1, Double.NaN).toFloat()
                    val qz = qArr.optDouble(2, Double.NaN).toFloat()
                    val qw = qArr.optDouble(3, Double.NaN).toFloat()
                    if (!qx.isFinite() || !qy.isFinite() || !qz.isFinite() || !qw.isFinite()) continue

                    val normalizedRot = Quat(qx, qy, qz, qw).normalized()
                    val pos = if (canonicalName == "Hips" && hipsPos != null) hipsPos!! else Vec3()
                    decodedBones[canonicalName] = BonePose(
                        name = canonicalName,
                        pos = pos,
                        rot = normalizedRot
                    )
                }
            }

            if (hipsValid && hipsPos != null && !decodedBones.containsKey("Hips")) {
                decodedBones["Hips"] = BonePose(name = "Hips", pos = hipsPos!!, rot = Quat())
            }

            DecodedPoseFrame(
                seq = seq,
                score = score,
                validKpts = validKpts,
                boneKpts = boneKpts,
                hipsValid = hipsValid,
                hipsPos = hipsPos,
                bones = decodedBones
            )
        }.getOrNull()
    }
}
