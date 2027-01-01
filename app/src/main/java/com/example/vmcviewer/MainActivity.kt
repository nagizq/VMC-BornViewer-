package com.example.vmcviewer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.*
import com.example.vmcviewer.data.EndpointProfileStore
import com.example.vmcviewer.model.*
import com.example.vmcviewer.osc.VmcOscReceiver
import com.example.vmcviewer.state.PoseFrameController
import com.example.vmcviewer.ui.PoseUdpViewModel
import com.example.vmcviewer.ui.PoseViewerScreen

class MainActivity : ComponentActivity() {
    private var receiver: VmcOscReceiver? = null
    private val udpViewModel: PoseUdpViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profileStore = EndpointProfileStore(applicationContext)

        setContent {
            val udpState by udpViewModel.uiState.collectAsState()
            val initialProfiles = remember { profileStore.loadProfiles() }
            val initialActiveId = remember {
                profileStore.loadActiveProfileId() ?: initialProfiles.firstOrNull()?.id
            }
            val initialActive = remember {
                initialProfiles.firstOrNull { it.id == initialActiveId } ?: initialProfiles.first()
            }

            var profiles by remember { mutableStateOf(initialProfiles) }
            var activePresetId by remember { mutableStateOf<String?>(initialActive.id) }
            var appliedIp by remember { mutableStateOf(initialActive.hostIp) }
            var appliedPort by remember { mutableIntStateOf(initialActive.port) }
            var rebindNonce by remember { mutableIntStateOf(0) }
            var resetCameraNonce by remember { mutableIntStateOf(0) }

            var invertFlags by remember { mutableStateOf(InvertFlags()) }
            var lastLog by remember { mutableStateOf(PacketLog()) }
            var rxDebug by remember { mutableStateOf(RxDebugState()) }
            var packetRateHz by remember { mutableFloatStateOf(0f) }
            val bones = remember { mutableStateMapOf<String, BonePose>() }
            val timestamps = remember { ArrayDeque<Long>() }
            val poseController = remember { PoseFrameController() }

            DisposableEffect(appliedIp, appliedPort, rebindNonce) {
                timestamps.clear()
                packetRateHz = 0f
                lastLog = PacketLog(
                    address = "$appliedIp:$appliedPort",
                    boneName = "-",
                    summary = "待機中 ($appliedIp:$appliedPort)"
                )
                var lastUiStatusUpdateMs = 0L
                var lastRxUiUpdateMs = 0L
                val osc = VmcOscReceiver(
                    onBoneUpdated = { pose, log, nowMs ->
                        runOnUiThread {
                            bones[pose.name] = pose
                            timestamps.addLast(nowMs)
                            while (timestamps.isNotEmpty() && nowMs - timestamps.first() > 1000L) {
                                timestamps.removeFirst()
                            }
                            if (nowMs - lastUiStatusUpdateMs >= 150L) {
                                lastUiStatusUpdateMs = nowMs
                                lastLog = log
                                packetRateHz = timestamps.size.toFloat()
                            }
                        }
                    },
                    onRawPacket = { ev ->
                        runOnUiThread {
                            val nextCount = rxDebug.rxCount + 1L
                            val nextJsonCount = if (ev.isJson) rxDebug.jsonRxCount + 1L else rxDebug.jsonRxCount
                            val nextJsonType = if (ev.isJson) (ev.jsonType ?: "-") else rxDebug.lastJsonType
                            val nextJsonSeq = if (ev.isJson) (ev.jsonSeq ?: "-") else rxDebug.lastJsonSeq
                            val nextJsonPayload = if (ev.isJson) (ev.jsonPayload ?: "-") else rxDebug.lastJsonPayload

                            if (ev.isJson || ev.errorReason != "-" || ev.nowMs - lastRxUiUpdateMs >= 150L || nextCount == 1L) {
                                lastRxUiUpdateMs = ev.nowMs
                                rxDebug = rxDebug.copy(
                                    rxCount = nextCount,
                                    lastSender = ev.sender,
                                    lastErr = ev.errorReason,
                                    preview = "${ev.byteCount}B ${ev.preview}",
                                    jsonRxCount = nextJsonCount,
                                    lastJsonType = nextJsonType,
                                    lastJsonSeq = nextJsonSeq,
                                    lastJsonPayload = nextJsonPayload
                                )
                            } else {
                                rxDebug = rxDebug.copy(
                                    rxCount = nextCount,
                                    jsonRxCount = nextJsonCount
                                )
                            }
                        }
                    },
                    onPoseFrame = { frame, log, nowMs ->
                        runOnUiThread {
                            val appliedCount = poseController.applyDecodedFrame(
                                frame = frame,
                                nowMs = nowMs,
                                targetBones = bones,
                                spikeLimiterEnabled = invertFlags.spikeLimiterEnabled
                            )
                            rxDebug = rxDebug.copy(
                                lastPoseSeq = frame.seq,
                                lastValidKpts = frame.validKpts,
                                lastBoneKpts = frame.boneKpts,
                                lastHipsValid = frame.hipsValid,
                                lastAppliedBonesCount = appliedCount,
                                isRestCalibrated = poseController.isRestCalibrated(),
                                spikeSuppressedCount = poseController.spikeSuppressedCount
                            )
                            timestamps.addLast(nowMs)
                            while (timestamps.isNotEmpty() && nowMs - timestamps.first() > 1000L) {
                                timestamps.removeFirst()
                            }
                            if (nowMs - lastUiStatusUpdateMs >= 150L) {
                                lastUiStatusUpdateMs = nowMs
                                lastLog = log
                                packetRateHz = timestamps.size.toFloat()
                            }
                        }
                    },
                    faceRollCorrectionEnabledProvider = { invertFlags.faceRollCorrectionEnabled }
                )
                osc.start(appliedPort, appliedIp)
                receiver = osc
                onDispose {
                    osc.stop()
                    receiver = null
                }
            }

            PoseViewerScreen(
                profiles = profiles,
                activePresetId = activePresetId,
                appliedIp = appliedIp,
                appliedPort = appliedPort,
                onSelectProfile = { profile ->
                    activePresetId = profile.id
                    appliedIp = profile.hostIp
                    appliedPort = profile.port
                    rebindNonce++
                    profileStore.saveActiveProfileId(profile.id)
                },
                onSaveProfile = { label, ip, port ->
                    val cleanIp = ip.trim().ifEmpty { "0.0.0.0" }
                    val updated = profileStore.upsertProfile(profiles, label, cleanIp, port)
                    profiles = updated
                    val target = updated.firstOrNull {
                        it.port == port && it.hostIp == cleanIp &&
                            (label.isBlank() || it.label.equals(label.trim(), ignoreCase = true))
                    } ?: updated.firstOrNull { it.port == port && it.hostIp == cleanIp }
                        ?: updated.last()
                    activePresetId = target.id
                    appliedIp = target.hostIp
                    appliedPort = target.port
                    rebindNonce++
                    profileStore.saveActiveProfileId(target.id)
                },
                onDeleteProfile = { id ->
                    val updated = profileStore.removeProfile(profiles, id)
                    profiles = updated
                    val next = updated.firstOrNull()
                    if (next != null) {
                        activePresetId = next.id
                        appliedIp = next.hostIp
                        appliedPort = next.port
                        rebindNonce++
                        profileStore.saveActiveProfileId(next.id)
                    } else {
                        activePresetId = null
                        profileStore.saveActiveProfileId(null)
                    }
                },
                onRebind = { ip, port ->
                    val cleanIp = ip.trim().ifEmpty { "0.0.0.0" }
                    val matchedPreset = profiles.firstOrNull { it.id == activePresetId && it.hostIp == cleanIp && it.port == port }
                        ?: profiles.firstOrNull { it.hostIp == cleanIp && it.port == port }
                    activePresetId = matchedPreset?.id
                    appliedIp = cleanIp
                    appliedPort = port
                    rebindNonce++
                    profileStore.saveActiveProfileId(activePresetId)
                },
                packetRateHz = packetRateHz,
                lastLog = lastLog,
                bones = bones,
                invertFlags = invertFlags,
                onInvertFlagsChange = { invertFlags = it },
                onResetPose = {
                    poseController.reset(bones)
                    lastLog = PacketLog(
                        address = "$appliedIp:$appliedPort",
                        summary = "リセット済み"
                    )
                    rxDebug = RxDebugState()
                    packetRateHz = 0f
                    resetCameraNonce++
                },
                onCaptureRestPose = {
                    val ok = poseController.captureRestPose(System.currentTimeMillis(), bones)
                    rxDebug = rxDebug.copy(isRestCalibrated = ok)
                },
                onClearRestPose = {
                    poseController.clearRestPose(bones)
                    rxDebug = rxDebug.copy(isRestCalibrated = false)
                },
                resetCameraNonce = resetCameraNonce,
                rxDebug = rxDebug,
                onClearRxDebug = {
                    rxDebug = RxDebugState(isRestCalibrated = poseController.isRestCalibrated())
                },
                udpState = udpState,
                onToggleUdpListening = { udpViewModel.toggleListening() }
            )
        }
    }

    override fun onDestroy() {
        receiver?.stop()
        super.onDestroy()
    }
}
