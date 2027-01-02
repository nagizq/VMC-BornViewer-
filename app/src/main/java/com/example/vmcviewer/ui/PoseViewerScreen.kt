package com.example.vmcviewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.vmcviewer.model.*
import com.example.vmcviewer.network.UdpReceiverUiState
import com.example.vmcviewer.state.PoseFrameController
import kotlinx.coroutines.delay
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
    onResetPose: () -> Unit,
    onCaptureRestPose: () -> Unit = {},
    onClearRestPose: () -> Unit = {},
    resetCameraNonce: Int = 0,
    rxDebug: RxDebugState = RxDebugState(),
    onClearRxDebug: () -> Unit = {},
    udpState: UdpReceiverUiState = UdpReceiverUiState(),
    onToggleUdpListening: () -> Unit = {},
    txProfiles: List<EndpointProfile> = emptyList(),
    activeTxPresetId: String? = null,
    txStatus: VmcTxStatus = VmcTxStatus(),
    onSelectTxProfile: (EndpointProfile) -> Unit = {},
    onSaveTxProfile: (label: String, hostIp: String, port: Int) -> Unit = { _, _, _ -> },
    onApplyTxTarget: (hostIp: String, port: Int) -> Unit = { _, _ -> },
    onToggleTxEnabled: (enabled: Boolean, hostIp: String, port: Int) -> Unit = { _, _, _ -> }
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val clipboardManager = LocalClipboardManager.current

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

    val scrollState = rememberScrollState()
    var isOrbitDragging by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101318))
            .verticalScroll(scrollState, enabled = !isOrbitDragging)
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

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            dismissFocusAndKeyboard()
                            onCaptureRestPose()
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (rxDebug.isRestCalibrated) Color(0xFF065F46) else Color(0xFF1E293B),
                            contentColor = Color.White
                        )
                    ) {
                        Text("基準セット（ゼロ点）")
                    }
                    OutlinedButton(
                        onClick = {
                            dismissFocusAndKeyboard()
                            onClearRestPose()
                        },
                        enabled = rxDebug.isRestCalibrated
                    ) {
                        Text("基準解除")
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
                    text = "Listening: $appliedIp:$appliedPort | Rate: %5.1f pkt/s | Last: ${lastLog.boneName}".format(packetRateHz),
                    color = Color(0xFF8BE9FD),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${lastLog.address} -> ${lastLog.summary}",
                    color = Color(0xFFCBD5E1),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "RX: ${rxDebug.rxCount} | From: ${rxDebug.lastSender} | Err: ${rxDebug.lastErr}",
                    color = if (rxDebug.lastErr != "-") Color(0xFFFBBF24) else Color(0xFF94A3B8),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Preview: ${rxDebug.preview}",
                    color = Color(0xFF94A3B8),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // JSON テレメトリ別枠表示（OSCポーズ骨には反映しない）
                Surface(
                    color = Color(0xFF10151D),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "JSON: ${rxDebug.jsonRxCount} | type: ${rxDebug.lastJsonType} | seq: ${rxDebug.lastJsonSeq}",
                                color = if (rxDebug.jsonRxCount > 0L) Color(0xFF34D399) else Color(0xFF94A3B8),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    onClick = {
                                        if (rxDebug.lastJsonPayload != "-") {
                                            clipboardManager.setText(AnnotatedString(rxDebug.lastJsonPayload))
                                        }
                                    },
                                    color = Color(0xFF1E293B),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = "コピー",
                                        color = Color(0xFF8BE9FD),
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Surface(
                                    onClick = onClearRxDebug,
                                    color = Color(0xFF1E293B),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = "クリア",
                                        color = Color(0xFFFCA5A5),
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Pose: seq=${rxDebug.lastPoseSeq} | kpt=${rxDebug.lastValidKpts}/${rxDebug.lastBoneKpts} | hips=${if (rxDebug.lastHipsValid) "OK" else "NG"} | bones=${rxDebug.lastAppliedBonesCount} | Spk:${rxDebug.spikeSuppressedCount} | Rest: ${if (rxDebug.isRestCalibrated) "SET" else "OFF"}",
                            color = if (rxDebug.isRestCalibrated) Color(0xFF34D399) else Color(0xFF93C5FD),
                            fontSize = 10.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 32.dp, max = 140.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = rxDebug.lastJsonPayload,
                                color = Color(0xFFE2E8F0),
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                softWrap = true
                            )
                        }
                    }
                }
            }
        }

        var cameraYawDeg by remember { mutableFloatStateOf(0f) }
        var cameraPitchDeg by remember { mutableFloatStateOf(16f) }
        var cameraZoom by remember { mutableFloatStateOf(1.0f) }
        var colliderConfig by remember { mutableStateOf(ColliderConfig()) }
        val textMeasurer = rememberTextMeasurer()

        LaunchedEffect(resetCameraNonce) {
            if (resetCameraNonce > 0) {
                cameraYawDeg = 0f
                cameraPitchDeg = 16f
                cameraZoom = 1.0f
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF141820))) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .clipToBounds()
                    .pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                isOrbitDragging = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragEnd = {
                                isOrbitDragging = false
                            },
                            onDragCancel = {
                                isOrbitDragging = false
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                cameraYawDeg = (cameraYawDeg + dragAmount.x * 0.45f) % 360f
                                cameraPitchDeg = (cameraPitchDeg + dragAmount.y * 0.35f).coerceIn(-75f, 80f)
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    val zoomChange = event.calculateZoom()
                                    if (zoomChange != 1f) {
                                        cameraZoom = (cameraZoom * zoomChange).coerceIn(0.55f, 2.2f)
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.54f
                    val yawRad = Math.toRadians(cameraYawDeg.toDouble())
                    val pitchRad = Math.toRadians(cameraPitchDeg.toDouble())
                    val cosY = cos(yawRad).toFloat()
                    val sinY = sin(yawRad).toFloat()
                    val cosP = cos(pitchRad).toFloat()
                    val sinP = sin(pitchRad).toFloat()

                    val target = Vec3(0f, 0.85f, 0f)
                    val camDist = 3.3f / cameraZoom
                    val focalScale = size.minDimension * 0.92f

                    fun rotateToCamera(v: Vec3): Vec3 {
                        val x1 = v.x * cosY - v.z * sinY
                        val z1 = v.x * sinY + v.z * cosY
                        val y1 = v.y
                        val y2 = y1 * cosP - z1 * sinP
                        val z2 = y1 * sinP + z1 * cosP
                        return Vec3(x1, y2, z2)
                    }

                    fun project(world: Vec3): ProjectedPoint {
                        val cam = rotateToCamera(world - target)
                        val depth = (camDist - cam.z).coerceAtLeast(0.35f)
                        val scale = (camDist / depth).coerceIn(0.6f, 1.6f)
                        val proj = focalScale / depth
                        val alpha = (0.35f + 0.65f * ((scale - 0.6f) / 1.0f)).coerceIn(0.38f, 1.0f)
                        return ProjectedPoint(
                            offset = Offset(cx + cam.x * proj, cy - cam.y * proj),
                            depth = depth,
                            scale = scale,
                            alpha = alpha
                        )
                    }

                    // 1. XZ 床グリッド (y = 0f) & ワールド XYZ 軸カラー化
                    val gridHalf = 1.6f
                    val gridStep = 0.4f
                    val subtleGridColor = Color(0xFF334155).copy(alpha = 0.20f)
                    var g = -gridHalf
                    while (g <= gridHalf + 0.001f) {
                        val isOrigin = kotlin.math.abs(g) < 0.01f
                        if (!isOrigin) {
                            val p1 = project(Vec3(g, 0f, -gridHalf))
                            val p2 = project(Vec3(g, 0f, gridHalf))
                            drawLine(subtleGridColor, p1.offset, p2.offset, strokeWidth = 1.1f)

                            val p3 = project(Vec3(-gridHalf, 0f, g))
                            val p4 = project(Vec3(gridHalf, 0f, g))
                            drawLine(subtleGridColor, p3.offset, p4.offset, strokeWidth = 1.1f)
                        }
                        g += gridStep
                    }
                    // 原点 X軸（赤系）・Z/奥行き軸（青系）・Y/垂直基準ライン（緑系）
                    val xNeg = project(Vec3(-gridHalf, 0f, 0f))
                    val xPos = project(Vec3(gridHalf, 0f, 0f))
                    drawLine(Color(0xFFEF4444).copy(alpha = 0.72f), xNeg.offset, xPos.offset, strokeWidth = 2.6f, cap = StrokeCap.Round)

                    val zNeg = project(Vec3(0f, 0f, -gridHalf))
                    val zPos = project(Vec3(0f, 0f, gridHalf))
                    drawLine(Color(0xFF3B82F6).copy(alpha = 0.72f), zNeg.offset, zPos.offset, strokeWidth = 2.6f, cap = StrokeCap.Round)

                    val yOrigin = project(Vec3(0f, 0f, 0f))
                    val yTop = project(Vec3(0f, 0.85f, 0f))
                    drawLine(Color(0xFF22C55E).copy(alpha = 0.48f), yOrigin.offset, yTop.offset, strokeWidth = 2.0f, cap = StrokeCap.Round)

                    // 2. ボーン姿勢計算 (PoseFrameController.resolveBoneRotation 経由)
                    fun applyInvert(boneName: String): Quat =
                        PoseFrameController.resolveBoneRotation(boneName, bones, invertFlags)

                    val hipOffset = bones["Hips"]?.pos ?: Vec3()
                    val hipXRaw = if (invertFlags.mirrorLeftRight) -hipOffset.x else hipOffset.x
                    val hip = Vec3(
                        x = (hipXRaw * CoordinateBasis.HIPS_SCALE_X)
                            .coerceIn(CoordinateBasis.HIPS_MIN_X, CoordinateBasis.HIPS_MAX_X),
                        y = (CoordinateBasis.HIPS_BASE_Y - hipOffset.y * CoordinateBasis.HIPS_SCALE_Y)
                            .coerceIn(CoordinateBasis.HIPS_MIN_Y, CoordinateBasis.HIPS_MAX_Y),
                        z = 0f
                    )
                    val qHips = applyInvert("Hips").normalized()
                    val qRoot = if (invertFlags.stabilizeHipsRoll) Quat() else qHips
                    val qSpine = (qRoot * applyInvert("Spine")).normalized()
                    val spine = hip + qSpine.rotate(Vec3(0f, 0.24f, 0f))
                    val qChest = (qSpine * applyInvert("Chest")).normalized()
                    val chest = spine + qChest.rotate(Vec3(0f, 0.26f, 0f))
                    val qHead = if (invertFlags.faceRollCorrectionEnabled) {
                        (qChest * applyInvert("Head")).normalized()
                    } else {
                        qChest
                    }
                    val head = chest + qHead.rotate(Vec3(0f, 0.28f, 0f))

                    // 左腕 (LeftUpperArm, LeftLowerArm, LeftHand) — 気をつけ基準で閉じやすく、Z成分で肘の折れ方向を可視化
                    val lShoulder = chest + qChest.rotate(Vec3(-0.13f, 0f, 0f))
                    val qLUpper = (qChest * applyInvert("LeftUpperArm")).normalized()
                    val lUpperEnd = lShoulder + qLUpper.rotate(Vec3(-0.08f, -0.27f, 0.03f))
                    val qLLower = (qLUpper * applyInvert("LeftLowerArm")).normalized()
                    val lLowerEnd = lUpperEnd + qLLower.rotate(Vec3(-0.03f, -0.23f, 0.08f))
                    val qLHand = (qLLower * applyInvert("LeftHand")).normalized()
                    val lHandEnd = lLowerEnd + qLHand.rotate(Vec3(-0.01f, -0.10f, 0.03f))

                    // 右腕 (RightUpperArm, RightLowerArm, RightHand)
                    val rShoulder = chest + qChest.rotate(Vec3(0.13f, 0f, 0f))
                    val qRUpper = (qChest * applyInvert("RightUpperArm")).normalized()
                    val rUpperEnd = rShoulder + qRUpper.rotate(Vec3(0.08f, -0.27f, 0.03f))
                    val qRLower = (qRUpper * applyInvert("RightLowerArm")).normalized()
                    val rLowerEnd = rUpperEnd + qRLower.rotate(Vec3(0.03f, -0.23f, 0.08f))
                    val qRHand = (qRLower * applyInvert("RightHand")).normalized()
                    val rHandEnd = rLowerEnd + qRHand.rotate(Vec3(0.01f, -0.10f, 0.03f))

                    // 左脚 (Hips -> LeftUpperLeg -> LeftLowerLeg)
                    val lHip = hip + qRoot.rotate(Vec3(-0.10f, 0f, 0f))
                    val qLUpperLeg = (qRoot * applyInvert("LeftUpperLeg")).normalized()
                    val lUpperLegEnd = lHip + qLUpperLeg.rotate(Vec3(-0.02f, -0.38f, 0.03f))
                    val qLLowerLeg = (qLUpperLeg * applyInvert("LeftLowerLeg")).normalized()
                    val lLowerLegEnd = lUpperLegEnd + qLLowerLeg.rotate(Vec3(-0.02f, -0.38f, -0.05f))

                    // 右脚 (Hips -> RightUpperLeg -> RightLowerLeg)
                    val rHip = hip + qRoot.rotate(Vec3(0.10f, 0f, 0f))
                    val qRUpperLeg = (qRoot * applyInvert("RightUpperLeg")).normalized()
                    val rUpperLegEnd = rHip + qRUpperLeg.rotate(Vec3(0.02f, -0.38f, 0.03f))
                    val qRLowerLeg = (qRUpperLeg * applyInvert("RightLowerLeg")).normalized()
                    val rLowerLegEnd = rUpperLegEnd + qRLowerLeg.rotate(Vec3(0.02f, -0.38f, -0.05f))

                    // 3. Z-sort 描画リスト構築
                    val pHip = project(hip)
                    val pSpine = project(spine)
                    val pChest = project(chest)
                    val pHead = project(head)
                    val pLShoulder = project(lShoulder)
                    val pLUpper = project(lUpperEnd)
                    val pLLower = project(lLowerEnd)
                    val pLHand = project(lHandEnd)
                    val pRShoulder = project(rShoulder)
                    val pRUpper = project(rUpperEnd)
                    val pRLower = project(rLowerEnd)
                    val pRHand = project(rHandEnd)
                    val pLHip = project(lHip)
                    val pLUpperLeg = project(lUpperLegEnd)
                    val pLLowerLeg = project(lLowerLegEnd)
                    val pRHip = project(rHip)
                    val pRUpperLeg = project(rUpperLegEnd)
                    val pRLowerLeg = project(rLowerLegEnd)

                    val baseStroke = 10f
                    val primitives = mutableListOf<DrawPrimitive>()

                    fun addSeg(a: ProjectedPoint, b: ProjectedPoint, color: Color, strokeMul: Float = 1f) {
                        primitives.add(DrawPrimitive.Segment(a, b, color, baseStroke * strokeMul, (a.depth + b.depth) * 0.5f))
                    }

                    fun addJoint(pt: ProjectedPoint, color: Color, radius: Float = 5.5f) {
                        primitives.add(DrawPrimitive.Joint(pt, color, radius))
                    }

                    // 体幹・頭部
                    addSeg(pHip, pSpine, Color(0xFF94A3B8))
                    addSeg(pSpine, pChest, Color(0xFFCBD5E1))
                    addSeg(pChest, pHead, Color(0xFF94A3B8), 0.9f)
                    addJoint(pHip, Color(0xFFCBD5E1), 6f)
                    addJoint(pSpine, Color(0xFFE2E8F0), 5.5f)
                    addJoint(pChest, Color(0xFFE2E8F0), 6.5f)
                    addJoint(pHead, Color(0xFFF8FAFC), 20f)

                    // 左腕
                    addSeg(pChest, pLShoulder, Color(0xFF64748B), 0.7f)
                    addSeg(pLShoulder, pLUpper, Color(0xFF38BDF8))
                    addSeg(pLUpper, pLLower, Color(0xFF7DD3FC), 0.85f)
                    addSeg(pLLower, pLHand, Color(0xFFBAE6FD), 0.65f)
                    addJoint(pLUpper, Color(0xFF38BDF8), 5f)
                    addJoint(pLLower, Color(0xFF7DD3FC), 4.5f)
                    addJoint(pLHand, Color(0xFFBAE6FD), 4f)

                    // 右腕
                    addSeg(pChest, pRShoulder, Color(0xFF64748B), 0.7f)
                    addSeg(pRShoulder, pRUpper, Color(0xFFF472B6))
                    addSeg(pRUpper, pRLower, Color(0xFFF9A8D4), 0.85f)
                    addSeg(pRLower, pRHand, Color(0xFFFBCFE8), 0.65f)
                    addJoint(pRUpper, Color(0xFFF472B6), 5f)
                    addJoint(pRLower, Color(0xFFF9A8D4), 4.5f)
                    addJoint(pRHand, Color(0xFFFBCFE8), 4f)

                    // 左脚 (Hips -> LeftUpperLeg -> LeftLowerLeg)
                    addSeg(pHip, pLHip, Color(0xFF64748B), 0.7f)
                    addSeg(pLHip, pLUpperLeg, Color(0xFF10B981))
                    addSeg(pLUpperLeg, pLLowerLeg, Color(0xFF34D399), 0.85f)
                    addJoint(pLUpperLeg, Color(0xFF10B981), 5f)
                    addJoint(pLLowerLeg, Color(0xFF34D399), 4.5f)

                    // 右脚 (Hips -> RightUpperLeg -> RightLowerLeg)
                    addSeg(pHip, pRHip, Color(0xFF64748B), 0.7f)
                    addSeg(pRHip, pRUpperLeg, Color(0xFF6EE7B7))
                    addSeg(pRUpperLeg, pRLowerLeg, Color(0xFFA7F3D0), 0.85f)
                    addJoint(pRUpperLeg, Color(0xFF6EE7B7), 5f)
                    addJoint(pRLowerLeg, Color(0xFFA7F3D0), 4.5f)

                    // 3.5 ボーン追従コライダー（胴体 + 腕）と接触判定
                    var leftArmColliding = false
                    var rightArmColliding = false
                    if (colliderConfig.enabled) {
                        val torsoOffset = Vec3(colliderConfig.offsetX, colliderConfig.offsetY, colliderConfig.offsetZ)
                        val torsoA = hip + torsoOffset
                        val torsoMid = spine + torsoOffset
                        val torsoB = chest + torsoOffset
                        val hitThreshold = colliderConfig.torsoRadius + colliderConfig.armRadius

                        val lDist = minOf(
                            segmentDistance3D(lShoulder, lUpperEnd, torsoA, torsoB),
                            segmentDistance3D(lUpperEnd, lLowerEnd, torsoA, torsoB)
                        )
                        val rDist = minOf(
                            segmentDistance3D(rShoulder, rUpperEnd, torsoA, torsoB),
                            segmentDistance3D(rUpperEnd, rLowerEnd, torsoA, torsoB)
                        )
                        leftArmColliding = lDist <= hitThreshold
                        rightArmColliding = rDist <= hitThreshold
                        val torsoHit = leftArmColliding || rightArmColliding

                        val torsoColor = if (torsoHit) Color(0xFFEF4444) else Color(0xFF38BDF8)
                        val lArmColColor = if (leftArmColliding) Color(0xFFF97316) else Color(0xFF94A3B8)
                        val rArmColColor = if (rightArmColliding) Color(0xFFF97316) else Color(0xFF94A3B8)

                        fun addCollider(worldPos: Vec3, worldRadius: Float, color: Color, hit: Boolean) {
                            val pt = project(worldPos)
                            val pxRadius = (worldRadius * focalScale / pt.depth).coerceAtLeast(4f)
                            primitives.add(
                                DrawPrimitive.ColliderSphere(
                                    pt = pt,
                                    pxRadius = pxRadius,
                                    color = color,
                                    isHit = hit
                                )
                            )
                        }

                        addCollider(torsoA, colliderConfig.torsoRadius, torsoColor, torsoHit)
                        addCollider(torsoMid, colliderConfig.torsoRadius, torsoColor, torsoHit)
                        addCollider(torsoB, colliderConfig.torsoRadius, torsoColor, torsoHit)

                        addCollider(lUpperEnd, colliderConfig.armRadius, lArmColColor, leftArmColliding)
                        addCollider(lLowerEnd, colliderConfig.armRadius, lArmColColor, leftArmColliding)
                        addCollider(rUpperEnd, colliderConfig.armRadius, rArmColColor, rightArmColliding)
                        addCollider(rLowerEnd, colliderConfig.armRadius, rArmColColor, rightArmColliding)
                    }

                    primitives.sortedByDescending { it.depth }.forEach { item ->
                        when (item) {
                            is DrawPrimitive.Segment -> {
                                val avgScale = (item.a.scale + item.b.scale) * 0.5f
                                val avgAlpha = (item.a.alpha + item.b.alpha) * 0.5f
                                drawLine(
                                    color = item.color.copy(alpha = avgAlpha),
                                    start = item.a.offset,
                                    end = item.b.offset,
                                    strokeWidth = item.baseStroke * avgScale,
                                    cap = StrokeCap.Round
                                )
                            }
                            is DrawPrimitive.Joint -> {
                                drawCircle(
                                    color = item.color.copy(alpha = item.pt.alpha),
                                    radius = item.baseRadius * item.pt.scale,
                                    center = item.pt.offset
                                )
                            }
                            is DrawPrimitive.ColliderSphere -> {
                                val fillAlpha = if (item.isHit) 0.34f else 0.14f
                                val strokeAlpha = if (item.isHit) 0.92f else 0.55f
                                drawCircle(
                                    color = item.color.copy(alpha = fillAlpha),
                                    radius = item.pxRadius,
                                    center = item.pt.offset
                                )
                                drawCircle(
                                    color = item.color.copy(alpha = strokeAlpha),
                                    radius = item.pxRadius,
                                    center = item.pt.offset,
                                    style = Stroke(width = if (item.isHit) 2.5f else 1.5f)
                                )
                            }
                        }
                    }

                    if (colliderConfig.enabled) {
                        val hitAny = leftArmColliding || rightArmColliding
                        drawText(
                            textMeasurer = textMeasurer,
                            text = if (hitAny) "COL: 接触あり" else "COL: なし",
                            topLeft = Offset(10.dp.toPx(), size.height - 52.dp.toPx()),
                            style = TextStyle(
                                color = if (hitAny) Color(0xFFF87171) else Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }

                    // 4. 右上 XYZ 軸ギズモ (X=赤, Y=緑, Z=青)
                    val gizmoCenter = Offset(size.width - 42.dp.toPx(), 66.dp.toPx())
                    val gizmoRadius = 22.dp.toPx()
                    val axes = listOf(
                        GizmoAxis("X", rotateToCamera(Vec3(1f, 0f, 0f)), Color(0xFFEF4444)),
                        GizmoAxis("Y", rotateToCamera(Vec3(0f, 1f, 0f)), Color(0xFF22C55E)),
                        GizmoAxis("Z", rotateToCamera(Vec3(0f, 0f, 1f)), Color(0xFF3B82F6))
                    ).sortedBy { it.dir.z }

                    drawCircle(
                        color = Color(0xFF0F172A).copy(alpha = 0.65f),
                        radius = gizmoRadius + 8.dp.toPx(),
                        center = gizmoCenter
                    )
                    axes.forEach { axis ->
                        val end = Offset(
                            gizmoCenter.x + axis.dir.x * gizmoRadius,
                            gizmoCenter.y - axis.dir.y * gizmoRadius
                        )
                        drawLine(axis.color, gizmoCenter, end, strokeWidth = 3f, cap = StrokeCap.Round)
                        val labelOffset = Offset(
                            gizmoCenter.x + axis.dir.x * (gizmoRadius + 7.dp.toPx()) - 4.dp.toPx(),
                            gizmoCenter.y - axis.dir.y * (gizmoRadius + 7.dp.toPx()) - 6.dp.toPx()
                        )
                        drawText(
                            textMeasurer = textMeasurer,
                            text = axis.label,
                            topLeft = labelOffset,
                            style = TextStyle(
                                color = axis.color,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                // 5. 上部左右 L / R バッジ（mirrorLeftRight 状態表示）
                val isMirrored = invertFlags.mirrorLeftRight
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (isMirrored) Color(0xFF78350F).copy(alpha = 0.85f) else Color(0xFF0F172A).copy(alpha = 0.78f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isMirrored) "R (MIRROR)" else "L",
                            color = if (isMirrored) Color(0xFFFBBF24) else Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Surface(
                        color = if (isOrbitDragging) Color(0xFF0369A1).copy(alpha = 0.90f) else Color(0xFF0F172A).copy(alpha = 0.68f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isOrbitDragging) "ORBIT 回転中" else "長押しで回転",
                            color = if (isOrbitDragging) Color.White else Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            fontWeight = if (isOrbitDragging) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Surface(
                        color = if (isMirrored) Color(0xFF78350F).copy(alpha = 0.85f) else Color(0xFF0F172A).copy(alpha = 0.78f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isMirrored) "L (MIRROR)" else "R",
                            color = if (isMirrored) Color(0xFFFBBF24) else Color(0xFFF472B6),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // 5.5 軽量 UDP Pose JSON 受信ステータスオーバーレイ
                val lastReceivedAt = udpState.lastPacket?.receivedAtMs
                var nowTickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(lastReceivedAt) {
                    if (lastReceivedAt != null) {
                        nowTickMs = System.currentTimeMillis()
                        while (true) {
                            delay(500L)
                            nowTickMs = System.currentTimeMillis()
                        }
                    }
                }
                val elapsedText = if (lastReceivedAt == null) {
                    "--"
                } else {
                    val diffMs = (nowTickMs - lastReceivedAt).coerceAtLeast(0L)
                    if (diffMs < 10_000L) "%.1fs前".format(diffMs / 1000f) else "${diffMs / 1000L}s前"
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, top = 38.dp),
                    color = Color(0xFF0F172A).copy(alpha = 0.80f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (udpState.isListening) "● Listening :${udpState.port}" else "○ Stopped :${udpState.port}",
                                color = if (udpState.isListening) Color(0xFF34D399) else Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            Surface(
                                onClick = onToggleUdpListening,
                                color = if (udpState.isListening) Color(0xFF7F1D1D).copy(alpha = 0.85f) else Color(0xFF1E3A8A).copy(alpha = 0.85f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = if (udpState.isListening) "停止" else "開始",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                        val lastPkt = udpState.lastPacket
                        Text(
                            text = "Cnt:${udpState.packetCount} Seq:${lastPkt?.seq ?: "-"} KP:${lastPkt?.keypoints?.size ?: 0} ($elapsedText)",
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        udpState.lastError?.let { err ->
                            Text(
                                text = "Err: $err",
                                color = Color(0xFFF87171),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 6. 下部カメラ操作バー（ズーム・正面リセット）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color(0xFF0F172A).copy(alpha = 0.72f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Yaw:%4.0f° Pitch:%3.0f° Zoom:%.2fx".format(cameraYawDeg, cameraPitchDeg, cameraZoom),
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { cameraZoom = (cameraZoom - 0.15f).coerceIn(0.55f, 2.2f) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("-", color = Color(0xFFE2E8F0), fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = { cameraZoom = (cameraZoom + 0.15f).coerceIn(0.55f, 2.2f) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("+", color = Color(0xFFE2E8F0), fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                cameraYawDeg = 40f
                                cameraPitchDeg = 18f
                                cameraZoom = 1.0f
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("斜め40°", color = Color(0xFFFBBF24), fontSize = 11.sp)
                        }
                        TextButton(
                            onClick = {
                                cameraYawDeg = 0f
                                cameraPitchDeg = 16f
                                cameraZoom = 1.0f
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("正面リセット", color = Color(0xFF8BE9FD), fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2029))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("符号反転テスト (Invert Flags)", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = {
                            onInvertFlagsChange(
                                invertFlags.copy(
                                    invertX = false,
                                    invertY = false,
                                    invertZ = false,
                                    negateW = false,
                                    mirrorLeftRight = false,
                                    invertHips180 = true,
                                    stabilizeHipsRoll = true,
                                    spikeLimiterEnabled = true
                                )
                            )
                        },
                        label = { Text("標準 (H180+安定)") },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = Color(0xFF10151D),
                            labelColor = Color(0xFF8BE9FD)
                        )
                    )
                    AssistChip(
                        onClick = {
                            onInvertFlagsChange(
                                invertFlags.copy(
                                    invertX = true,
                                    invertY = false,
                                    invertZ = true,
                                    negateW = false,
                                    mirrorLeftRight = true,
                                    invertHips180 = true,
                                    stabilizeHipsRoll = true,
                                    spikeLimiterEnabled = true
                                )
                            )
                        },
                        label = { Text("実機基準 (X+Z+Mir+H180)") },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = Color(0xFF10151D),
                            labelColor = Color(0xFF34D399)
                        )
                    )
                    AssistChip(
                        onClick = {
                            onInvertFlagsChange(
                                invertFlags.copy(
                                    invertX = false,
                                    invertY = false,
                                    invertZ = false,
                                    negateW = false,
                                    mirrorLeftRight = false,
                                    invertHips180 = false,
                                    stabilizeHipsRoll = true,
                                    spikeLimiterEnabled = true
                                )
                            )
                        },
                        label = { Text("反転全OFF") },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = Color(0xFF10151D),
                            labelColor = Color(0xFFCBD5E1)
                        )
                    )
                }
                ToggleRow("Invert X", invertFlags.invertX) { onInvertFlagsChange(invertFlags.copy(invertX = it)) }
                ToggleRow("Invert Y", invertFlags.invertY) { onInvertFlagsChange(invertFlags.copy(invertY = it)) }
                ToggleRow("Invert Z", invertFlags.invertZ) { onInvertFlagsChange(invertFlags.copy(invertZ = it)) }
                ToggleRow("Negate W", invertFlags.negateW) { onInvertFlagsChange(invertFlags.copy(negateW = it)) }
                ToggleRow("Mirror Left/Right", invertFlags.mirrorLeftRight) { onInvertFlagsChange(invertFlags.copy(mirrorLeftRight = it)) }
                ToggleRow("Invert Hips 180°", invertFlags.invertHips180) { onInvertFlagsChange(invertFlags.copy(invertHips180 = it)) }
                ToggleRow("Stabilize Hips Roll (体幹伝播抑制)", invertFlags.stabilizeHipsRoll) {
                    onInvertFlagsChange(invertFlags.copy(stabilizeHipsRoll = it))
                }
                ToggleRow("Arm Adduction Z Invert (腕閉じ反転修正)", invertFlags.armAdductionZInvert) {
                    onInvertFlagsChange(invertFlags.copy(armAdductionZInvert = it))
                }
                ToggleRow("UpperArm Twist Suppress (上腕ひねり抑制)", invertFlags.suppressUpperArmTwist) {
                    onInvertFlagsChange(invertFlags.copy(suppressUpperArmTwist = it))
                }
                ToggleRow("Forearm Forward Bias (肘・前腕 前方バイアス)", invertFlags.forearmForwardBias) {
                    onInvertFlagsChange(invertFlags.copy(forearmForwardBias = it))
                }
                ToggleRow("Face Roll Correction (COCO 0-4)", invertFlags.faceRollCorrectionEnabled) {
                    onInvertFlagsChange(invertFlags.copy(faceRollCorrectionEnabled = it))
                }
                ToggleRow("Spike Limiter (45°/frame)", invertFlags.spikeLimiterEnabled) {
                    onInvertFlagsChange(invertFlags.copy(spikeLimiterEnabled = it))
                }
            }
        }

        // コライダー可視化・パラメータ調整 (x, y, z, r)
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2029))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "コライダー可視化・判定 (x, y, z, r)",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { colliderConfig = ColliderConfig(enabled = colliderConfig.enabled) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("初期値", color = Color(0xFF8BE9FD), fontSize = 12.sp)
                        }
                        Switch(
                            checked = colliderConfig.enabled,
                            onCheckedChange = { colliderConfig = colliderConfig.copy(enabled = it) }
                        )
                    }
                }
                if (colliderConfig.enabled) {
                    ColliderSliderRow("Offset X", colliderConfig.offsetX, -0.30f..0.30f) {
                        colliderConfig = colliderConfig.copy(offsetX = it)
                    }
                    ColliderSliderRow("Offset Y", colliderConfig.offsetY, -0.30f..0.30f) {
                        colliderConfig = colliderConfig.copy(offsetY = it)
                    }
                    ColliderSliderRow("Offset Z", colliderConfig.offsetZ, -0.30f..0.30f) {
                        colliderConfig = colliderConfig.copy(offsetZ = it)
                    }
                    ColliderSliderRow("Torso R", colliderConfig.torsoRadius, 0.06f..0.30f) {
                        colliderConfig = colliderConfig.copy(torsoRadius = it)
                    }
                    ColliderSliderRow("Arm R", colliderConfig.armRadius, 0.03f..0.15f) {
                        colliderConfig = colliderConfig.copy(armRadius = it)
                    }
                }
            }
        }

        // VMC 送信 (OSC /VMC/Ext/Bone/Pos) ブリッジ設定
        var txDraftIp by remember { mutableStateOf(txStatus.targetIp) }
        var txDraftPort by remember { mutableStateOf(txStatus.targetPort.toString()) }
        var txLabelInput by remember { mutableStateOf("") }
        var txValidationError by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(txStatus.targetIp, txStatus.targetPort) {
            txDraftIp = txStatus.targetIp
            txDraftPort = txStatus.targetPort.toString()
        }

        fun validateTxDraft(): Pair<String, Int>? {
            val cleanIp = txDraftIp.trim()
            val parsedPort = txDraftPort.trim().toIntOrNull()
            if (cleanIp.isEmpty()) {
                txValidationError = "送信先 IP を入力してください"
                return null
            }
            if (parsedPort == null || parsedPort !in 1024..65535) {
                txValidationError = "送信先 Port は 1024〜65535 の範囲で入力してください"
                return null
            }
            txValidationError = null
            return cleanIp to parsedPort
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2029))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "VMC 送信 (OSC /VMC/Ext/Bone/Pos)",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Switch(
                        checked = txStatus.txEnabled,
                        onCheckedChange = { wantEnable ->
                            dismissFocusAndKeyboard()
                            if (wantEnable) {
                                val validated = validateTxDraft() ?: return@Switch
                                val (cleanIp, parsedPort) = validated
                                txDraftIp = cleanIp
                                txDraftPort = parsedPort.toString()
                                onToggleTxEnabled(true, cleanIp, parsedPort)
                            } else {
                                onToggleTxEnabled(false, txDraftIp.trim(), txDraftPort.trim().toIntOrNull() ?: txStatus.targetPort)
                            }
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = txDraftIp,
                        onValueChange = {
                            txDraftIp = it
                            txValidationError = null
                        },
                        label = { Text("TX Target IP") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = txDraftPort,
                        onValueChange = {
                            txDraftPort = it.filter { ch -> ch.isDigit() }
                            txValidationError = null
                        },
                        label = { Text("TX Port") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }

                txValidationError?.let { err ->
                    Text(err, color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        dismissFocusAndKeyboard()
                        val validated = validateTxDraft() ?: return@Button
                        val (cleanIp, parsedPort) = validated
                        txDraftIp = cleanIp
                        txDraftPort = parsedPort.toString()
                        onApplyTxTarget(cleanIp, parsedPort)
                    }) {
                        Text("送信先適用")
                    }
                    OutlinedButton(onClick = {
                        dismissFocusAndKeyboard()
                        val wantEnable = !txStatus.txEnabled
                        if (wantEnable) {
                            val validated = validateTxDraft() ?: return@OutlinedButton
                            val (cleanIp, parsedPort) = validated
                            txDraftIp = cleanIp
                            txDraftPort = parsedPort.toString()
                            onToggleTxEnabled(true, cleanIp, parsedPort)
                        } else {
                            onToggleTxEnabled(false, txDraftIp.trim(), txDraftPort.trim().toIntOrNull() ?: txStatus.targetPort)
                        }
                    }) {
                        Text(if (txStatus.txEnabled) "TX 停止" else "TX 開始")
                    }
                }

                if (txProfiles.isNotEmpty()) {
                    Text(
                        text = if (activeTxPresetId == null) "TX Presets (カスタム)" else "TX Presets",
                        color = Color(0xFFE2E8F0),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        txProfiles.forEach { profile ->
                            FilterChip(
                                selected = profile.id == activeTxPresetId,
                                onClick = {
                                    dismissFocusAndKeyboard()
                                    txValidationError = null
                                    txDraftIp = profile.hostIp
                                    txDraftPort = profile.port.toString()
                                    onSelectTxProfile(profile)
                                },
                                label = { Text("${profile.label} :${profile.port}") },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color(0xFF10151D),
                                    labelColor = Color(0xFFE2E8F0),
                                    selectedContainerColor = Color(0xFF059669),
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = txLabelInput,
                        onValueChange = { txLabelInput = it },
                        label = { Text("TX プリセット名") },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        dismissFocusAndKeyboard()
                        val validated = validateTxDraft() ?: return@Button
                        val (cleanIp, parsedPort) = validated
                        txDraftIp = cleanIp
                        txDraftPort = parsedPort.toString()
                        onSaveTxProfile(txLabelInput.trim(), cleanIp, parsedPort)
                        txLabelInput = ""
                    }) {
                        Text("保存")
                    }
                }

                Text(
                    text = "TX: ${if (txStatus.txEnabled) "SENDING" else "STOPPED"} -> ${txStatus.targetIp}:${txStatus.targetPort} | Pkts:${txStatus.txPacketCount} | Rate:%5.1f pkt/s".format(txStatus.txRateHz),
                    color = if (txStatus.txEnabled) Color(0xFF34D399) else Color(0xFF94A3B8),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "TX Err: ${txStatus.lastError}",
                    color = if (txStatus.lastError != "-") Color(0xFFF87171) else Color(0xFF94A3B8),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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

@Composable
private fun ColliderSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "%-8s %+.2f".format(label, value),
            color = Color(0xFFCBD5E1),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.width(96.dp)
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun segmentDistance3D(p1: Vec3, q1: Vec3, p2: Vec3, q2: Vec3): Float {
    val d1 = q1 - p1
    val d2 = q2 - p2
    val r = p1 - p2
    val a = d1.x * d1.x + d1.y * d1.y + d1.z * d1.z
    val e = d2.x * d2.x + d2.y * d2.y + d2.z * d2.z
    val f = d2.x * r.x + d2.y * r.y + d2.z * r.z
    val eps = 1e-6f

    var s: Float
    var t: Float
    if (a <= eps && e <= eps) {
        s = 0f
        t = 0f
    } else if (a <= eps) {
        s = 0f
        t = (f / e).coerceIn(0f, 1f)
    } else {
        val c = d1.x * r.x + d1.y * r.y + d1.z * r.z
        if (e <= eps) {
            t = 0f
            s = (-c / a).coerceIn(0f, 1f)
        } else {
            val b = d1.x * d2.x + d1.y * d2.y + d1.z * d2.z
            val denom = a * e - b * b
            s = if (denom != 0f) ((b * f - c * e) / denom).coerceIn(0f, 1f) else 0f
            t = (b * s + f) / e
            if (t < 0f) {
                t = 0f
                s = (-c / a).coerceIn(0f, 1f)
            } else if (t > 1f) {
                t = 1f
                s = ((b - c) / a).coerceIn(0f, 1f)
            }
        }
    }
    val c1 = p1 + d1 * s
    val c2 = p2 + d2 * t
    val diff = c1 - c2
    return kotlin.math.sqrt(diff.x * diff.x + diff.y * diff.y + diff.z * diff.z)
}

private data class ProjectedPoint(
    val offset: Offset,
    val depth: Float,
    val scale: Float,
    val alpha: Float
)

private sealed class DrawPrimitive(val depth: Float) {
    class Segment(
        val a: ProjectedPoint,
        val b: ProjectedPoint,
        val color: Color,
        val baseStroke: Float,
        depth: Float
    ) : DrawPrimitive(depth)

    class Joint(
        val pt: ProjectedPoint,
        val color: Color,
        val baseRadius: Float
    ) : DrawPrimitive(pt.depth)

    class ColliderSphere(
        val pt: ProjectedPoint,
        val pxRadius: Float,
        val color: Color,
        val isHit: Boolean
    ) : DrawPrimitive(pt.depth)
}

private data class GizmoAxis(
    val label: String,
    val dir: Vec3,
    val color: Color
)
