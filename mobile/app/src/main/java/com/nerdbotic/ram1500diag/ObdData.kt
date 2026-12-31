package com.nerdbotic.ram1500diag

import org.json.JSONArray
import org.json.JSONObject

data class DtcItem(val code: String, val desc: String = "See factory manual")

data class ObdSnapshot(
    val source: String,
    val live: Map<String, String>,
    val storedDtcs: List<DtcItem>,
    val pendingDtcs: List<DtcItem>,
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun toLiveJson(): JSONObject = JSONObject().apply {
        put("source", source)
        put("timestamp_ms", timestampMs)
        live.forEach { (k, v) -> put(k, v) }
    }

    fun toDtcsJson(): JSONObject = JSONObject().apply {
        put("stored", JSONArray().apply {
            storedDtcs.forEach {
                put(JSONObject().put("code", it.code).put("description", it.desc))
            }
        })
        put("pending", JSONArray().apply {
            pendingDtcs.forEach {
                put(JSONObject().put("code", it.code).put("description", it.desc))
            }
        })
    }

    fun formatLive(): String = live.entries.joinToString("\n") { "${it.key}: ${it.value}" }

    fun formatDtcs(): String {
        if (storedDtcs.isEmpty() && pendingDtcs.isEmpty()) return "No stored or pending DTCs."
        val sb = StringBuilder()
        if (storedDtcs.isNotEmpty()) {
            sb.append("STORED:\n")
            storedDtcs.forEach { sb.append("  • ${it.code} — ${it.desc}\n") }
        }
        if (pendingDtcs.isNotEmpty()) {
            sb.append("PENDING:\n")
            pendingDtcs.forEach { sb.append("  • ${it.code} — ${it.desc}\n") }
        }
        return sb.toString().trimEnd()
    }
}

object Simulator {
    fun sampleSnapshot(): ObdSnapshot = ObdSnapshot(
        source = "simulator",
        live = linkedMapOf(
            "rpm" to "680 RPM",
            "speed" to "0 mph",
            "coolant_temp" to "198 °F",
            "intake_temp" to "84 °F",
            "engine_load" to "21.2 %",
            "throttle" to "12.9 %",
            "stft_bank1" to "+1.6 %",
            "ltft_bank1" to "+3.9 %",
            "battery_voltage" to "14.1 V"
        ),
        storedDtcs = listOf(DtcItem("P0300", "Random/Multiple Cylinder Misfire Detected")),
        pendingDtcs = listOf(DtcItem("P0171", "System Too Lean (Bank 1)"))
    )
}
