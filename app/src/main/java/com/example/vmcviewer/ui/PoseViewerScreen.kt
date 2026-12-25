package com.example.vmcviewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.example.vmcviewer.model.*
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun PoseViewerScreen(
    profiles: List<EndpointProfile>,
    activeProfileId: String?,
    listenPort: Int,
    hostIp: String,
    onSelectProfile: (EndpointProfile) -> Unit,
    onSaveProfile: (label: String, hostIp: String, port: Int) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onPortChange: (Int) -> Unit,
    packetRateHz: Float,
    lastLog: PacketLog,
    bones: Map<String, BonePose>,
    invertFlags: InvertFlags,
    onInvertFlagsChange: (InvertFlags) -> Unit,
    onResetPose: () -> Unit
) {
    var portInput by remember(listenPort) { mutableStateOf(listenPort.toString()) }
    var ipInput by remember(hostIp) { mutableStateOf(hostIp) }
    var labelInput by remember { mutableStateOf("") }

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
                        value = ipInput,
                        onValueChange = { ipInput = it },
                        label = { Text("Source/Bind IP") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("UDP Port") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        portInput.toIntOrNull()?.let { if (it in 1024..65535) onPortChange(it) }
                    }) {
                        Text("再バインド")
                    }
                    OutlinedButton(onClick = onResetPose) {
                        Text("リセット")
                    }
                }

                // プリセット一覧（保存済みプロファイルを横スクロール選択）
                Text("Endpoint Presets", color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    profiles.forEach { profile ->
                        val selected = profile.id == activeProfileId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectProfile(profile) },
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
                        val parsedPort = portInput.toIntOrNull()
                        if (parsedPort != null && parsedPort in 1024..65535) {
                            onSaveProfile(labelInput, ipInput, parsedPort)
                            labelInput = ""
                        }
                    }) {
                        Text("保存")
                    }
                }

                profiles.firstOrNull { it.id == activeProfileId }?.let { active ->
                    if (!active.id.startsWith("seed-")) {
                        TextButton(onClick = { onDeleteProfile(active.id) }) {
                            Text("選択中プリセットを削除", color = Color(0xFFF87171))
                        }
                    }
                }

                Text("Rate: %.1f pkt/s | Last: ${lastLog.boneName}".format(packetRateHz), color = Color(0xFF8BE9FD))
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
