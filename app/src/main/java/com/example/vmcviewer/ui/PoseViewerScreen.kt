package com.example.vmcviewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.example.vmcviewer.model.*
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun PoseViewerScreen(
    profiles: List<EndpointProfile>,
    activePresetId: String?,
    appliedIp: String,
    appliedPort: Int,
    onSelectProfile: (EndpointProfile) -> Unit,
    onSaveProfile: (label: String, hostIp: String, port: Int) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onRebind: (hostIp: String, port: Int) -> Unit,
    packetRateHz: Float,
    lastLog: PacketLog,
    bones: Map<String, BonePose>,
    invertFlags: InvertFlags,
    onInvertFlagsChange: (InvertFlags) -> Unit,
    onResetPose: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var draftIp by remember { mutableStateOf(appliedIp) }
    var draftPort by remember { mutableStateOf(appliedPort.toString()) }
    var labelInput by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }
    var pendingSwitchProfile by remember { mutableStateOf<EndpointProfile?>(null) }

    LaunchedEffect(appliedIp, appliedPort) {
        draftIp = appliedIp
        draftPort = appliedPort.toString()
    }

    val activePreset = profiles.firstOrNull { it.id == activePresetId }
    val trimmedDraftIp = draftIp.trim()
    val trimmedDraftPort = draftPort.trim()
    val isDirtyAgainstApplied =
        trimmedDraftIp != appliedIp || trimmedDraftPort != appliedPort.toString()
    val isDirtyAgainstPreset =
        activePreset != null &&
            (trimmedDraftIp != activePreset.hostIp || trimmedDraftPort != activePreset.port.toString())
    val isDirtyManualEdit = isDirtyAgainstApplied || isDirtyAgainstPreset

    fun dismissFocusAndKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    fun validateDraft(): Pair<String, Int>? {
        val cleanIp = draftIp.trim()
        val parsedPort = draftPort.trim().toIntOrNull()
        if (cleanIp.isEmpty()) {
            validationError = "Source/Bind IP を入力してください"
            return null
        }
        if (parsedPort == null || parsedPort !in 1024..65535) {
            validationError = "UDP Port は 1024〜65535 の範囲で入力してください"
            return null
        }
        validationError = null
        return cleanIp to parsedPort
    }

    pendingSwitchProfile?.let { targetProfile ->
        AlertDialog(
            onDismissRequest = {
                dismissFocusAndKeyboard()
                pendingSwitchProfile = null
            },
            title = { Text("未保存の手入力があります") },
            text = {
                Text(
                    "現在の入力（${trimmedDraftIp.ifEmpty { "(空)" }}:${trimmedDraftPort.ifEmpty { "(空)" }}）は未保存です。" +
                        "プリセット「${targetProfile.label}」へ切り替える前に操作を選択してください。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        dismissFocusAndKeyboard()
                        pendingSwitchProfile = null
                        validationError = null
                        draftIp = targetProfile.hostIp
                        draftPort = targetProfile.port.toString()
                        onSelectProfile(targetProfile)
                    }
                ) {
                    Text("破棄して切替")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            dismissFocusAndKeyboard()
                            pendingSwitchProfile = null
                        }
                    ) {
                        Text("キャンセル")
                    }
                    TextButton(
                        onClick = {
                            dismissFocusAndKeyboard()
                            val validated = validateDraft()
                            pendingSwitchProfile = null
                            if (validated != null) {
                                val (cleanIp, parsedPort) = validated
                                draftIp = cleanIp
                                draftPort = parsedPort.toString()
                                onSaveProfile(labelInput.trim(), cleanIp, parsedPort)
                                labelInput = ""
                            }
                        }
                    ) {
                        Text("現在の値で新規保存")
                    }
                }
            }
        )
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedContainerColor = Color(0xFF10151D),
        unfocusedContainerColor = Color(0xFF10151D),
        focusedBorderColor = Color(0xFF8BE9FD),
        unfocusedBorderColor = Color(0xFF64748B),
        focusedLabelColor = Color(0xFF8BE9FD),
        unfocusedLabelColor = Color(0xFFCBD5E1),
        cursorColor = Color(0xFF8BE9FD)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101318))
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("VMC Pose Viewer (Debug)", color = Color.White, style = MaterialTheme.typography.titleLarge)

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2029))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draftIp,
                        onValueChange = {
                            draftIp = it
                            validationError = null
                        },
                        label = { Text("Source/Bind IP") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = draftPort,
                        onValueChange = {
                            draftPort = it.filter { ch -> ch.isDigit() }
                            validationError = null
                        },
                        label = { Text("UDP Port") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }

                validationError?.let { err ->
                    Text(err, color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        dismissFocusAndKeyboard()
                        val validated = validateDraft() ?: return@Button
                        val (cleanIp, parsedPort) = validated
                        draftIp = cleanIp
                        draftPort = parsedPort.toString()
                        onRebind(cleanIp, parsedPort)
                    }) {
                        Text("再バインド")
                    }
                    OutlinedButton(onClick = {
                        dismissFocusAndKeyboard()
                        onResetPose()
                    }) {
                        Text("リセット")
                    }
                }

                // プリセット一覧（保存済みプロファイルを横スクロール選択）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (activePresetId == null) "Endpoint Presets (カスタム)" else "Endpoint Presets",
                        color = Color(0xFFE2E8F0),
                        style = MaterialTheme.typography.labelLarge
                    )
                    if (isDirtyManualEdit) {
                        Text(
                            text = "未保存の手入力あり",
                            color = Color(0xFFFBBF24),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    profiles.forEach { profile ->
                        val selected = profile.id == activePresetId
                        FilterChip(
                            selected = selected,
                            onClick = {
                                dismissFocusAndKeyboard()
                                validationError = null
                                if (isDirtyManualEdit) {
                                    pendingSwitchProfile = profile
                                } else {
                                    draftIp = profile.hostIp
                                    draftPort = profile.port.toString()
                                    onSelectProfile(profile)
                                }
                            },
                            label = { Text("${profile.label} :${profile.port}") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color(0xFF10151D),
                                labelColor = Color(0xFFE2E8F0),
                                selectedContainerColor = Color(0xFF2563EB),
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                // プリセット追加・更新
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        label = { Text("プリセット名") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        dismissFocusAndKeyboard()
                        val validated = validateDraft() ?: return@Button
                        val (cleanIp, parsedPort) = validated
                        draftIp = cleanIp
                        draftPort = parsedPort.toString()
                        onSaveProfile(labelInput.trim(), cleanIp, parsedPort)
                        labelInput = ""
                    }) {
                        Text("保存")
                    }
                }

                activePreset?.let { active ->
                    if (!active.id.startsWith("seed-")) {
                        TextButton(onClick = {
                            dismissFocusAndKeyboard()
                            validationError = null
                            onDeleteProfile(active.id)
                        }) {
                            Text("選択中プリセットを削除", color = Color(0xFFF87171))
                        }
                    }
                }

                Text(
                    "Listening: $appliedIp:$appliedPort | Rate: %.1f pkt/s | Last: ${lastLog.boneName}".format(packetRateHz),
                    color = Color(0xFF8BE9FD)
                )
                Text("${lastLog.address} -> ${lastLog.summary}", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF141820))) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
            ) {
                val cx = size.width * 0.5f
                val hip = Offset(cx, size.height * 0.60f)

                fun applyInvert(boneName: String): Quat {
                    val mirroredName = if (invertFlags.mirrorLeftRight) {
                        when {
                            boneName.startsWith("Left") -> "Right" + boneName.removePrefix("Left")
                            boneName.startsWith("Right") -> "Left" + boneName.removePrefix("Right")
                            else -> boneName
                        }
                    } else boneName
                    val src = bones[mirroredName] ?: bones[boneName] ?: return Quat()
                    val r = src.rot
                    return Quat(
                        x = if (invertFlags.invertX) -r.x else r.x,
                        y = if (invertFlags.invertY) -r.y else r.y,
                        z = if (invertFlags.invertZ) -r.z else r.z,
                        w = if (invertFlags.negateW) -r.w else r.w
                    )
                }

                fun limbEnd(origin: Offset, length: Float, q: Quat, baseAngleDeg: Float): Offset {
                    val euler = q.toEulerDeg()
                    val angleRad = Math.toRadians((baseAngleDeg + euler.z * 0.5f + euler.x * 0.25f).toDouble())
                    return Offset(
                        x = origin.x + (cos(angleRad) * length).toFloat(),
                        y = origin.y + (sin(angleRad) * length).toFloat()
                    )
                }

                // 体幹・頭部 (Spine, Chest, Head)
                val spine = limbEnd(hip, 48f, applyInvert("Spine"), -90f)
                val chest = limbEnd(spine, 52f, applyInvert("Chest"), -90f)
                val head = limbEnd(chest, 56f, applyInvert("Head"), -90f)

                // 左腕 (LeftUpperArm, LeftLowerArm, LeftHand)
                val lUpperEnd = limbEnd(chest, 70f, applyInvert("LeftUpperArm"), 155f)
                val lLowerEnd = limbEnd(lUpperEnd, 60f, applyInvert("LeftLowerArm"), 170f)
                val lHandEnd = limbEnd(lLowerEnd, 28f, applyInvert("LeftHand"), 175f)

                // 右腕 (RightUpperArm, RightLowerArm, RightHand)
                val rUpperEnd = limbEnd(chest, 70f, applyInvert("RightUpperArm"), 25f)
                val rLowerEnd = limbEnd(rUpperEnd, 60f, applyInvert("RightLowerArm"), 10f)
                val rHandEnd = limbEnd(rLowerEnd, 28f, applyInvert("RightHand"), 5f)

                // 左脚 (LeftLowerLeg, LeftFoot)
                val lLowerLegEnd = limbEnd(hip, 68f, applyInvert("LeftLowerLeg"), 100f)
                val lFootEnd = limbEnd(lLowerLegEnd, 42f, applyInvert("LeftFoot"), 105f)

                // 右脚 (RightLowerLeg, RightFoot)
                val rLowerLegEnd = limbEnd(hip, 68f, applyInvert("RightLowerLeg"), 80f)
                val rFootEnd = limbEnd(rLowerLegEnd, 42f, applyInvert("RightFoot"), 75f)

                val stroke = 10f
                drawLine(Color(0xFF94A3B8), hip, spine, stroke, StrokeCap.Round)
                drawLine(Color(0xFFCBD5E1), spine, chest, stroke, StrokeCap.Round)
                drawLine(Color(0xFF94A3B8), chest, head, stroke, StrokeCap.Round)
                drawCircle(Color(0xFFF8FAFC), radius = 22f, center = head)

                drawLine(Color(0xFF38BDF8), chest, lUpperEnd, stroke, StrokeCap.Round)
                drawLine(Color(0xFF7DD3FC), lUpperEnd, lLowerEnd, stroke * 0.85f, StrokeCap.Round)
                drawLine(Color(0xFFBAE6FD), lLowerEnd, lHandEnd, stroke * 0.65f, StrokeCap.Round)

                drawLine(Color(0xFFF472B6), chest, rUpperEnd, stroke, StrokeCap.Round)
                drawLine(Color(0xFFF9A8D4), rUpperEnd, rLowerEnd, stroke * 0.85f, StrokeCap.Round)
                drawLine(Color(0xFFFBCFE8), rLowerEnd, rHandEnd, stroke * 0.65f, StrokeCap.Round)

                drawLine(Color(0xFF34D399), hip, lLowerLegEnd, stroke, StrokeCap.Round)
                drawLine(Color(0xFF6EE7B7), lLowerLegEnd, lFootEnd, stroke * 0.8f, StrokeCap.Round)

                drawLine(Color(0xFFA7F3D0), hip, rLowerLegEnd, stroke, StrokeCap.Round)
                drawLine(Color(0xFFD1FAE5), rLowerLegEnd, rFootEnd, stroke * 0.8f, StrokeCap.Round)
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2029))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("符号反転テスト (Invert Flags)", color = Color.White, style = MaterialTheme.typography.titleMedium)
                ToggleRow("Invert X", invertFlags.invertX) { onInvertFlagsChange(invertFlags.copy(invertX = it)) }
                ToggleRow("Invert Y", invertFlags.invertY) { onInvertFlagsChange(invertFlags.copy(invertY = it)) }
                ToggleRow("Invert Z", invertFlags.invertZ) { onInvertFlagsChange(invertFlags.copy(invertZ = it)) }
                ToggleRow("Negate W", invertFlags.negateW) { onInvertFlagsChange(invertFlags.copy(negateW = it)) }
                ToggleRow("Mirror Left/Right", invertFlags.mirrorLeftRight) { onInvertFlagsChange(invertFlags.copy(mirrorLeftRight = it)) }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFFE2E8F0))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
