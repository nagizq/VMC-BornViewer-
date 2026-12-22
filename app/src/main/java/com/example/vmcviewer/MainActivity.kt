package com.example.vmcviewer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import com.example.vmcviewer.model.*
import com.example.vmcviewer.osc.VmcOscReceiver
import com.example.vmcviewer.ui.PoseViewerScreen

class MainActivity : ComponentActivity() {
    private var receiver: VmcOscReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var listenPort by remember { mutableIntStateOf(39539) }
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
                listenPort = listenPort,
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
