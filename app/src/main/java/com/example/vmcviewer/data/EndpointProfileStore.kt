package com.example.vmcviewer.data

import android.content.Context
import com.example.vmcviewer.model.EndpointProfile
import com.example.vmcviewer.model.InvertFlags
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class EndpointProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("vmc_viewer_profiles", Context.MODE_PRIVATE)

    fun loadProfiles(): List<EndpointProfile> {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw.isNullOrBlank()) {
            val initial = defaultSeedProfiles()
            saveProfiles(initial)
            return initial
        }
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val port = obj.optInt("port", -1)
                    if (port !in 1024..65535) continue
                    add(
                        EndpointProfile(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            label = obj.optString("label", "Profile ${i + 1}"),
                            hostIp = obj.optString("hostIp", "0.0.0.0"),
                            port = port,
                            protocol = obj.optString("protocol", "VMC_OSC_UDP"),
                            note = obj.optString("note", "")
                        )
                    )
                }
            }.ifEmpty { defaultSeedProfiles() }
        }.getOrElse { defaultSeedProfiles() }
    }

    fun saveProfiles(profiles: List<EndpointProfile>) {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("label", p.label)
                    put("hostIp", p.hostIp)
                    put("port", p.port)
                    put("protocol", p.protocol)
                    put("note", p.note)
                }
            )
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun upsertProfile(
        current: List<EndpointProfile>,
        label: String,
        hostIp: String,
        port: Int,
        note: String = ""
    ): List<EndpointProfile> {
        val cleanLabel = label.trim().ifEmpty { "UDP $port" }
        val cleanIp = hostIp.trim().ifEmpty { "0.0.0.0" }
        val existingIdx = current.indexOfFirst { it.label.equals(cleanLabel, ignoreCase = true) }
        val updated = if (existingIdx >= 0) {
            current.toMutableList().apply {
                this[existingIdx] = this[existingIdx].copy(
                    hostIp = cleanIp,
                    port = port,
                    note = note.ifEmpty { this[existingIdx].note }
                )
            }
        } else {
            current + EndpointProfile(
                id = UUID.randomUUID().toString(),
                label = cleanLabel,
                hostIp = cleanIp,
                port = port,
                note = note
            )
        }
        saveProfiles(updated)
        return updated
    }

    fun removeProfile(current: List<EndpointProfile>, id: String): List<EndpointProfile> {
        val updated = current.filterNot { it.id == id }
        saveProfiles(updated)
        return updated
    }

    fun loadActiveProfileId(): String? = prefs.getString(KEY_ACTIVE_ID, null)

    fun saveActiveProfileId(id: String?) {
        prefs.edit().apply {
            if (id == null) remove(KEY_ACTIVE_ID) else putString(KEY_ACTIVE_ID, id)
        }.apply()
    }

    fun loadTxProfiles(): List<EndpointProfile> {
        val raw = prefs.getString(KEY_TX_PROFILES, null)
        if (raw.isNullOrBlank()) {
            val initial = defaultSeedTxProfiles()
            saveTxProfiles(initial)
            return initial
        }
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val port = obj.optInt("port", -1)
                    if (port !in 1024..65535) continue
                    add(
                        EndpointProfile(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            label = obj.optString("label", "TX ${i + 1}"),
                            hostIp = obj.optString("hostIp", "127.0.0.1"),
                            port = port,
                            protocol = obj.optString("protocol", "VMC_OSC_TX"),
                            note = obj.optString("note", "")
                        )
                    )
                }
            }.ifEmpty { defaultSeedTxProfiles() }
        }.getOrElse { defaultSeedTxProfiles() }
    }

    fun saveTxProfiles(profiles: List<EndpointProfile>) {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("label", p.label)
                    put("hostIp", p.hostIp)
                    put("port", p.port)
                    put("protocol", p.protocol)
                    put("note", p.note)
                }
            )
        }
        prefs.edit().putString(KEY_TX_PROFILES, arr.toString()).apply()
    }

    fun upsertTxProfile(
        current: List<EndpointProfile>,
        label: String,
        hostIp: String,
        port: Int
    ): List<EndpointProfile> {
        val cleanLabel = label.trim().ifEmpty { "TX $port" }
        val cleanIp = hostIp.trim().ifEmpty { "127.0.0.1" }
        val existingIdx = current.indexOfFirst { it.label.equals(cleanLabel, ignoreCase = true) }
        val updated = if (existingIdx >= 0) {
            current.toMutableList().apply {
                this[existingIdx] = this[existingIdx].copy(hostIp = cleanIp, port = port)
            }
        } else {
            current + EndpointProfile(
                id = UUID.randomUUID().toString(),
                label = cleanLabel,
                hostIp = cleanIp,
                port = port,
                protocol = "VMC_OSC_TX"
            )
        }
        saveTxProfiles(updated)
        return updated
    }

    fun loadActiveTxProfileId(): String? = prefs.getString(KEY_TX_ACTIVE_ID, null)

    fun saveActiveTxProfileId(id: String?) {
        prefs.edit().apply {
            if (id == null) remove(KEY_TX_ACTIVE_ID) else putString(KEY_TX_ACTIVE_ID, id)
        }.apply()
    }

    fun loadInvertFlags(): InvertFlags {
        val raw = prefs.getString(KEY_INVERT_FLAGS, null) ?: return InvertFlags()
        return runCatching {
            val obj = JSONObject(raw)
            InvertFlags(
                invertX = obj.optBoolean("invertX", false),
                invertY = obj.optBoolean("invertY", false),
                invertZ = obj.optBoolean("invertZ", false),
                negateW = obj.optBoolean("negateW", false),
                mirrorLeftRight = obj.optBoolean("mirrorLeftRight", false),
                invertHips180 = obj.optBoolean("invertHips180", false),
                stabilizeHipsRoll = obj.optBoolean("stabilizeHipsRoll", true),
                armAdductionZInvert = obj.optBoolean("armAdductionZInvert", true),
                suppressUpperArmTwist = obj.optBoolean("suppressUpperArmTwist", true),
                forearmForwardBias = obj.optBoolean("forearmForwardBias", true),
                faceRollCorrectionEnabled = obj.optBoolean("faceRollCorrectionEnabled", false),
                spikeLimiterEnabled = obj.optBoolean("spikeLimiterEnabled", true)
            )
        }.getOrElse { InvertFlags() }
    }

    fun saveInvertFlags(flags: InvertFlags) {
        val obj = JSONObject().apply {
            put("invertX", flags.invertX)
            put("invertY", flags.invertY)
            put("invertZ", flags.invertZ)
            put("negateW", flags.negateW)
            put("mirrorLeftRight", flags.mirrorLeftRight)
            put("invertHips180", flags.invertHips180)
            put("stabilizeHipsRoll", flags.stabilizeHipsRoll)
            put("armAdductionZInvert", flags.armAdductionZInvert)
            put("suppressUpperArmTwist", flags.suppressUpperArmTwist)
            put("forearmForwardBias", flags.forearmForwardBias)
            put("faceRollCorrectionEnabled", flags.faceRollCorrectionEnabled)
            put("spikeLimiterEnabled", flags.spikeLimiterEnabled)
        }
        prefs.edit().putString(KEY_INVERT_FLAGS, obj.toString()).apply()
    }

    private fun defaultSeedProfiles(): List<EndpointProfile> = listOf(
        EndpointProfile(
            id = "seed-vmc-default",
            label = "VMC 既定",
            hostIp = "0.0.0.0",
            port = 39539,
            note = "NagiVMC-Studio 受信"
        ),
        EndpointProfile(
            id = "seed-loopback",
            label = "Loopback",
            hostIp = "127.0.0.1",
            port = 39540,
            note = "ローカル検証用"
        )
    )

    private fun defaultSeedTxProfiles(): List<EndpointProfile> = listOf(
        EndpointProfile(
            id = "seed-tx-reality",
            label = "REALITY / Local",
            hostIp = "127.0.0.1",
            port = 39539,
            protocol = "VMC_OSC_TX",
            note = "REALITY / VMC 既定送信先"
        ),
        EndpointProfile(
            id = "seed-tx-alt",
            label = "VMC 39541",
            hostIp = "127.0.0.1",
            port = 39541,
            protocol = "VMC_OSC_TX",
            note = "サブ送信先"
        )
    )

    companion object {
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE_ID = "active_profile_id"
        private const val KEY_TX_PROFILES = "tx_profiles_json"
        private const val KEY_TX_ACTIVE_ID = "tx_active_profile_id"
        private const val KEY_INVERT_FLAGS = "invert_flags_json"
    }
}
