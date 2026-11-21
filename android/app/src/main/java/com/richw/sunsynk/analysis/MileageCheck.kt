package com.richw.sunsynk.analysis

import java.time.YearMonth
import java.time.ZoneId

/**
 * An odometer reading shared by the OBD app. [source]: "start" = the car arrived then (no miles
 * before it), "manual" = read off the dash or a photo, "obd" = read from the car.
 */
data class OdoPoint(val car: String, val timeMs: Long, val miles: Double, val source: String,
                    val note: String = "", val socPct: Double? = null)

/**
 * Miles actually driven in a month, both cars together. [complete] = every car's odometer is
 * known across the whole month (or the car hadn't arrived); [interpolated] = part of it is a
 * straight line across readings more than [MileageCheck.MAX_GAP_DAYS] apart, so the split
 * between months is a guess even though the total over the gap is right.
 */
data class MonthMiles(val month: String, val miles: Double, val complete: Boolean, val interpolated: Boolean)

/** Estimated (charging-based) vs odometer miles over the [months] whose odometers are complete. */
data class MileageComparison(val byMonth: Map<String, MonthMiles>, val from: String?, val to: String?,
                             val odometer: Double, val estimated: Double) {
    val diffPct get() = if (odometer > 0) (estimated - odometer) * 100 / odometer else null
}

object MileageCheck {
    const val MAX_GAP_DAYS = 45
    private const val DAY_MS = 86_400_000L

    /** The odometer of one car's sorted [pts] at [t], on a straight line between readings; null outside them. */
    fun at(pts: List<OdoPoint>, t: Long): Double? {
        if (pts.isEmpty() || t < pts.first().timeMs || t > pts.last().timeMs) return null
        val i = pts.indexOfFirst { it.timeMs >= t }
        val b = pts[i]
        if (b.timeMs == t || i == 0) return b.miles
        val a = pts[i - 1]
        return a.miles + (b.miles - a.miles) * (t - a.timeMs).toDouble() / (b.timeMs - a.timeMs)
    }

    private fun gapAround(pts: List<OdoPoint>, t: Long): Long {
        val i = pts.indexOfFirst { it.timeMs >= t }
        if (i <= 0) return 0
        return pts[i].timeMs - pts[i - 1].timeMs
    }

    /** Odometer miles for each of [months] ("yyyy-MM"), up to [nowMs] for the current month. */
    fun monthly(points: List<OdoPoint>, months: List<String>, zone: ZoneId, nowMs: Long): Map<String, MonthMiles> {
        val byCar = points.groupBy { it.car }.mapValues { (_, p) -> p.sortedBy { it.timeMs } }
        return months.associateWith { m ->
            val ym = YearMonth.parse(m)
            val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli(), nowMs)
            var miles = 0.0; var complete = byCar.isNotEmpty(); var interp = false
            for (pts in byCar.values) {
                val first = pts.first(); val last = pts.last()
                val started = first.source == "start"
                if (started && first.timeMs >= end) continue          // not arrived yet: no miles, nothing missing
                if (!started && first.timeMs > start) complete = false
                if (last.timeMs < end) complete = false
                val a = maxOf(start, first.timeMs); val b = minOf(end, last.timeMs)
                if (b <= a) continue
                miles += (at(pts, b) ?: continue) - (at(pts, a) ?: continue)
                if (gapAround(pts, a) > MAX_GAP_DAYS * DAY_MS || gapAround(pts, b) > MAX_GAP_DAYS * DAY_MS) interp = true
            }
            MonthMiles(m, miles, complete, interp)
        }
    }

    /**
     * Charging-based miles from [months] against the odometers, over the months both cover.
     * The first month with any charging is left out: charging records almost always start part
     * way through it, so its estimate is short. [fromMonth] ("yyyy-MM") sets the first month instead.
     */
    fun compare(months: List<EvMonth>, points: List<OdoPoint>, zone: ZoneId, nowMs: Long,
                fromMonth: String? = null): MileageComparison {
        val by = monthly(points, months.map { it.month }, zone, nowMs)
        val firstCharged = months.filter { it.kwh > 0 }.minOfOrNull { it.month }
        val full = months.filter { m ->
            by[m.month]?.complete == true && when {
                fromMonth != null -> m.month >= fromMonth
                else -> firstCharged == null || m.month > firstCharged
            }
        }
        return MileageComparison(by, full.firstOrNull()?.month, full.lastOrNull()?.month,
            full.sumOf { by.getValue(it.month).miles }, full.sumOf { it.miles })
    }
}
