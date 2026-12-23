package com.example.vmcviewer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import com.example.vmcviewer.data.EndpointProfileStore
import com.example.vmcviewer.model.*
import com.example.vmcviewer.osc.VmcOscReceiver
import com.example.vmcviewer.ui.PoseViewerScreen

class MainActivity : ComponentActivity() {
    private var receiver: VmcOscReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profileStore = EndpointProfileStore(applicationContext)

        setContent {
            val initialProfiles = remember { profileStore.loadProfiles() }
            val initialActiveId = remember {
                profileStore.loadActiveProfileId() ?: initialProfiles.firstOrNull()?.id
            }
            val initialActive = remember {
                initialProfiles.firstOrNull { it.id == initialActiveId } ?: initialProfiles.first()
            }

            var profiles by remember { mutableStateOf(initialProfiles) }
            var activeProfileId by remember { mutableStateOf<String?>(initialActive.id) }
            var hostIp by remember { mutableStateOf(initialActive.hostIp) }
            var listenPort by remember { mutableIntStateOf(initialActive.port) }

            var invertFlags by remember { mutableStateOf(InvertFlags()) }
            var lastLog by remember { mutableStateOf(PacketLog()) }
            var packetRateHz by remember { mutableFloatStateOf(0f) }
            val bones = remember { mutableStateMapOf<String, BonePose>() }
            val timestamps = remember { ArrayDeque<Long>() }

            DisposableEffect(listenPort) {
                val osc = VmcOscReceiver { pose, log, nowMs ->
                    runOnUiThread {
                        bones[pose.name] = pose
                        lastLog = log
                        timestamps.addLast(nowMs)
                        while (timestamps.isNotEmpty() && nowMs - timestamps.first() > 1000L) {
                            timestamps.removeFirst()
                        }
                        packetRateHz = timestamps.size.toFloat()
                    }
                }
                osc.start(listenPort)
                receiver = osc
                onDispose {
                    osc.stop()
                    receiver = null
                }
            }

            PoseViewerScreen(
                profiles = profiles,
                activeProfileId = activeProfileId,
                listenPort = listenPort,
                hostIp = hostIp,
                onSelectProfile = { profile ->
      activeProfileId = profile.id
                    hostIp = profile.hostIp
                    listenPort = profile.port
                    profileStore.saveActiveProfileId(profile.id)
                },
                onSaveProfile = { label, ip, port ->
                    val updated = profileStore.upsertProfile(profiles, label, ip, port)
                    profiles = updated
                    val target = updated.firstOrNull { it.port == port && it.hostIp == ip } ?: updated.last()
                    activeProfileId = target.id
                    hostIp = target.hostIp
                    listenPort = target.port
                    profileStore.saveActiveProfileId(target.id)
                },
                onDeleteProfile = { id ->
                    val updated = profileStore.removeProfile(profiles, id)
                    profiles = updated
                    val next = updated.firstOrNull()
                    if (next != null) {
                        activeProfileId = next.id
                        hostIp = next.hostIp
                        listenPort = next.port
                        profileStore.saveActiveProfileId(next.id)
                    } else {
                        activeProfileId = null
                    }
                },
                onPortChange = { listenPort = it },
                packetRateHz = packetRateHz,
                lastLog = lastLog,
                bones = bones,
                invertFlags = invertFlags,
                onInvertFlagsChange = { invertFlags = it },
                onResetPose = {
                    bones.clear()
                    lastLog = PacketLog(summary = "リセット済み")
                    packetRateHz = 0f
                }
            )
        }
    }

    override fun onDestroy() {
        receiver?.stop()
        super.onDestroy()
    }
}
