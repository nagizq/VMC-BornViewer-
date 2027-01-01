package com.example.vmcviewer.model

import org.json.JSONObject

data class ParsedPoseFrame(
    val seq: Long,
    val score: Int,
    val bones: List<BonePose>
)

object PoseFrameJsonParser {
    fun parse(rawJson: String): ParsedPoseFrame? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null

        return runCatching {
            val obj = JSONObject(trimmed)
            if (obj.optString("type", "").trim() != "pose_frame") return null
            if (!obj.optBoolean("ok", false)) return null

            val seq = obj.optLong("seq", 0L)
            val score = obj.optInt("score", 0)

            var hipsPos = Vec3()
            var hasValidHipsPos = false
            obj.optJSONObject("hips")?.let { hipsObj ->
                if (hipsObj.optBoolean("valid", false)) {
                    val cx = hipsObj.optDouble("cx", Double.NaN).toFloat()
                    val cy = hipsObj.optDouble("cy", Double.NaN).toFloat()
                    if (cx.isFinite() && cy.isFinite()) {
                        hipsPos = Vec3(cx, cy, 0f)
                        hasValidHipsPos = true
                    }
                }
            }

            val resultBones = mutableListOf<BonePose>()
            var hasHipsBone = false
            val bonesObj = obj.optJSONObject("bones")
            if (bonesObj != null) {
                val keys = bonesObj.keys()
                while (keys.hasNext()) {
                    val boneName = keys.next()
                    val boneObj = bonesObj.optJSONObject(boneName) ?: continue
                    if (!boneObj.optBoolean("valid", false)) continue
                    val qArr = boneObj.optJSONArray("q") ?: continue
                    if (qArr.length() < 4) continue

                    val qx = qArr.optDouble(0, Double.NaN).toFloat()
                    val qy = qArr.optDouble(1, Double.NaN).toFloat()
                    val qz = qArr.optDouble(2, Double.NaN).toFloat()
                    val qw = qArr.optDouble(3, Double.NaN).toFloat()
                    if (!qx.isFinite() || !qy.isFinite() || !qz.isFinite() || !qw.isFinite()) continue

                    val pos = if (boneName == "Hips" && hasValidHipsPos) {
                        hasHipsBone = true
                        hipsPos
                    } else {
                        Vec3()
                    }
                    resultBones.add(
                        BonePose(
                            name = boneName,
                            pos = pos,
                            rot = Quat(qx, qy, qz, qw)
                        )
                    )
                }
            }

            if (hasValidHipsPos && !hasHipsBone) {
                resultBones.add(BonePose(name = "Hips", pos = hipsPos, rot = Quat()))
            }

            if (resultBones.isEmpty()) return null
            ParsedPoseFrame(seq = seq, score = score, bones = resultBones)
        }.getOrNull()
    }
}
