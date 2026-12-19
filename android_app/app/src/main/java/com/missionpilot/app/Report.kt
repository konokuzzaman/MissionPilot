package com.missionpilot.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the rover was doing at a moment of the mission. */
object Phase {
    const val SEARCH = 0
    const val APPROACH = 1
    const val BACKOFF = 2
    const val STOPPED = 3
    val names = listOf("Searching", "Approaching", "Backing off", "Stopped")
}

/** One sample, recorded 5 times a second during a mission. */
data class Sample(
    val tMs: Long,
    val state: Int,
    val usL: Float,
    val usR: Float,
    val vBat: Float,
    val gyroZ: Float,
    val left: Int,
    val right: Int,
    val phase: Int,
    val area: Float
)

data class WaypointHit(val markerId: Int, val tMs: Long, val how: String)
data class MissionEvent(val tMs: Long, val text: String)

data class MissionReport(
    val id: String,
    val startedAt: Long,
    val durationMs: Long,
    val result: String,
    val planned: List<Int>,
    val hits: List<WaypointHit>,
    val events: List<MissionEvent>,
    val samples: List<Sample>
) {
    val reached: Int get() = hits.size
    val complete: Boolean get() = hits.size >= planned.size && planned.isNotEmpty()
    val safeStops: Int get() = events.count { it.text.startsWith("Safe stop") }
    val minDistance: Float
        get() = samples.map { minOf(it.usL, it.usR) }.filter { it > 0f }.minOrNull() ?: 0f
    val batteryStart: Float get() = samples.firstOrNull { it.vBat > 1f }?.vBat ?: 0f
    val batteryEnd: Float get() = samples.lastOrNull { it.vBat > 1f }?.vBat ?: 0f
    val avgSpeedPct: Float
        get() = if (samples.isEmpty()) 0f
        else samples.map { (kotlin.math.abs(it.left) + kotlin.math.abs(it.right)) / 2f }.average().toFloat() / 255f * 100f

    /** Milliseconds spent in each phase. */
    fun phaseTimes(): LongArray {
        val out = LongArray(Phase.names.size)
        for (i in 1 until samples.size) {
            val dt = samples[i].tMs - samples[i - 1].tMs
            out[samples[i - 1].phase.coerceIn(0, out.size - 1)] += dt
        }
        return out
    }

    val title: String
        get() = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(startedAt))

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id); o.put("startedAt", startedAt); o.put("durationMs", durationMs); o.put("result", result)
        o.put("planned", JSONArray(planned))
        o.put("hits", JSONArray().apply {
            hits.forEach { put(JSONObject().put("id", it.markerId).put("t", it.tMs).put("how", it.how)) }
        })
        o.put("events", JSONArray().apply {
            events.forEach { put(JSONObject().put("t", it.tMs).put("text", it.text)) }
        })
        // Samples stored as compact arrays
        o.put("samples", JSONArray().apply {
            samples.forEach {
                put(JSONArray().put(it.tMs).put(it.state).put(it.usL.toDouble()).put(it.usR.toDouble())
                    .put(it.vBat.toDouble()).put(it.gyroZ.toDouble()).put(it.left).put(it.right)
                    .put(it.phase).put(it.area.toDouble()))
            }
        })
        return o
    }

    fun toCsv(): String {
        val sb = StringBuilder()
        sb.append("# Mission Pilot report, ").append(title).append('\n')
        sb.append("# Result: ").append(result).append(", reached ").append(reached).append('/').append(planned.size)
            .append(", duration ").append(durationMs / 1000).append(" s\n")
        hits.forEach { sb.append("# Marker ").append(it.markerId).append(" at ").append(it.tMs / 1000.0).append(" s (").append(it.how).append(")\n") }
        sb.append("time_s,state,us_left_cm,us_right_cm,battery_v,gyro_z_dps,left_pwm,right_pwm,phase,marker_area\n")
        samples.forEach {
            sb.append(it.tMs / 1000.0).append(',').append(it.state).append(',').append(it.usL).append(',')
                .append(it.usR).append(',').append(it.vBat).append(',').append(it.gyroZ).append(',')
                .append(it.left).append(',').append(it.right).append(',').append(Phase.names[it.phase.coerceIn(0, 3)])
                .append(',').append(it.area).append('\n')
        }
        return sb.toString()
    }

    companion object {
        fun fromJson(o: JSONObject): MissionReport {
            val planned = o.getJSONArray("planned").let { a -> List(a.length()) { a.getInt(it) } }
            val hits = o.getJSONArray("hits").let { a ->
                List(a.length()) { val h = a.getJSONObject(it); WaypointHit(h.getInt("id"), h.getLong("t"), h.optString("how")) }
            }
            val events = o.getJSONArray("events").let { a ->
                List(a.length()) { val e = a.getJSONObject(it); MissionEvent(e.getLong("t"), e.getString("text")) }
            }
            val samples = o.getJSONArray("samples").let { a ->
                List(a.length()) {
                    val s = a.getJSONArray(it)
                    Sample(s.getLong(0), s.getInt(1), s.getDouble(2).toFloat(), s.getDouble(3).toFloat(),
                        s.getDouble(4).toFloat(), s.getDouble(5).toFloat(), s.getInt(6), s.getInt(7),
                        s.getInt(8), s.getDouble(9).toFloat())
                }
            }
            return MissionReport(o.getString("id"), o.getLong("startedAt"), o.getLong("durationMs"),
                o.getString("result"), planned, hits, events, samples)
        }
    }
}

/** Saves reports as JSON files in the app's private storage. */
class ReportStore(private val context: Context) {
    private val dir: File get() = File(context.filesDir, "reports").apply { mkdirs() }

    fun save(r: MissionReport) {
        File(dir, "${r.id}.json").writeText(r.toJson().toString())
    }

    fun list(): List<MissionReport> =
        (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f -> try { MissionReport.fromJson(JSONObject(f.readText())) } catch (e: Exception) { null } }
            .sortedByDescending { it.startedAt }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }

    /** Writes a CSV for sharing and returns the file (in cache/exports, shared through FileProvider). */
    fun exportCsv(r: MissionReport): File {
        val out = File(context.cacheDir, "exports").apply { mkdirs() }
        val f = File(out, "mission_${r.id}.csv")
        f.writeText(r.toCsv())
        return f
    }
}
