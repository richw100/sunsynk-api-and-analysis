package com.richw.sunsynk.share

import com.google.gson.JsonParser
import java.io.File
import java.time.Instant

/**
 * The Indra charger sessions cached in `filesDir/indraData`, in the shape [IndraShareProvider]
 * serves to the OBD app (com.richw.konaobd). Power on/off come from the per-minute telemetry,
 * because a session runs from plug-in to unplug and the charge itself is often hours later.
 */
object IndraShare {
    /** Above this, the charger counts as delivering power. */
    const val POWER_ON_KW = 0.05

    data class Session(
        val id: String,
        val startMs: Long,
        /** Null while the car is still plugged in. */
        val endMs: Long?,
        val energyKwh: Double,
        val costGbp: Double?,
        val powerOnMs: Long?,
        val powerOffMs: Long?,
        val peakKw: Double?,
        val telemetryKwh: Double?,
    )

    data class Sample(val timeMs: Long, val powerKw: Double)

    private val SESSION_FILE = Regex("session-([0-9a-fA-F-]{36})\\.json")

    fun sessions(dir: File): List<Session> =
        dir.listFiles().orEmpty().mapNotNull { f ->
            val id = SESSION_FILE.matchEntire(f.name)?.groupValues?.get(1) ?: return@mapNotNull null
            runCatching { session(id, f, File(dir, "telemetry-$id.json")) }.getOrNull()
        }.sortedBy { it.startMs }

    fun telemetry(dir: File, id: String): List<Sample> {
        if (!SESSION_FILE.matches("session-$id.json")) return emptyList()  // no path tricks
        val f = File(dir, "telemetry-$id.json")
        if (!f.exists()) return emptyList()
        return runCatching {
            JsonParser.parseString(f.readText()).asJsonArray.mapNotNull { e ->
                val o = e.asJsonObject
                val t = o.get("time")?.asString ?: return@mapNotNull null
                val p = o.get("powerKw")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                Sample(Instant.parse(t).toEpochMilli(), p)
            }.sortedBy { it.timeMs }
        }.getOrDefault(emptyList())
    }

    private fun session(id: String, f: File, telemetryFile: File): Session {
        val o = JsonParser.parseString(f.readText()).asJsonObject
        val totals = o.getAsJsonObject("totals")
        fun str(k: String) = o.get(k)?.takeIf { !it.isJsonNull }?.asString
        val samples = if (telemetryFile.exists()) telemetry(f.parentFile!!, id) else emptyList()
        val on = samples.filter { it.powerKw > POWER_ON_KW }
        var kwh = 0.0
        for ((a, b) in samples.zipWithNext()) {
            val h = (b.timeMs - a.timeMs) / 3_600_000.0
            if (h < 0.1) kwh += a.powerKw * h  // one-minute samples; don't bridge gaps
        }
        return Session(
            id = id,
            startMs = Instant.parse(str("start")).toEpochMilli(),
            endMs = str("end")?.let { Instant.parse(it).toEpochMilli() },
            energyKwh = totals?.get("energyKwh")?.asDouble ?: 0.0,
            costGbp = totals?.get("costInclTax")?.takeIf { !it.isJsonNull }?.asDouble,
            powerOnMs = on.firstOrNull()?.timeMs,
            powerOffMs = on.lastOrNull()?.timeMs,
            peakKw = on.maxOfOrNull { it.powerKw },
            telemetryKwh = if (samples.isEmpty()) null else kwh,
        )
    }
}
