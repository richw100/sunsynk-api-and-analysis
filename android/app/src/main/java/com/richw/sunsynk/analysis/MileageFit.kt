package com.richw.sunsynk.analysis

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** Energy that went into one car's battery at one moment (kWh, battery side). */
data class PackEnergy(val car: String?, val timeMs: Long, val packKwh: Double)

/** One stretch between two odometer readings of a car, and what its charging says it should have driven. */
data class OdoGap(
    val car: String, val fromMs: Long, val toMs: Long,
    val odoMiles: Double,
    /** Battery energy used: charged in the gap less any rise in the battery's state of charge. */
    val usedKwh: Double,
    /** Charging in the gap with no car assigned (left out; a big share makes the gap doubtful). */
    val unassignedKwh: Double,
    /** Both ends had a state of charge, so the battery's change is allowed for. */
    val socKnown: Boolean,
    /** Miles the current settings give it. */
    val estMiles: Double,
    /** Miles the fitted values give it. */
    val fitMiles: Double = 0.0,
)

/** The mi/kWh and seasonal swing that make one car's charging match its odometer, and how well. */
data class CarFit(
    val car: String,
    val milesPerKwh: Double,
    val seasonalSwing: Double,
    /** False when the gaps don't span enough of the year to tell the swing apart: it's kept as set. */
    val swingFitted: Boolean,
    val gaps: List<OdoGap>,
    /** Root-mean-square gap error, % of the odometer miles, with the current settings and the fit. */
    val rmsPctNow: Double,
    val rmsPctFit: Double,
) {
    val odoMiles get() = gaps.sumOf { it.odoMiles }
    val estMiles get() = gaps.sumOf { it.estMiles }
    val fitMiles get() = gaps.sumOf { it.fitMiles }
}

/**
 * Fits each car's battery-side mi/kWh and seasonal swing to the gaps between its own odometer
 * readings: miles = Σ (kWh into the battery × mi/kWh × (1 + swing × cos(season))) over the gap,
 * with the battery's own change across the gap (where both readings have a state of charge) taken
 * off. Linear in mi/kWh and mi/kWh × swing, so a weighted least-squares solve.
 */
object MileageFit {
    /** Usable battery, kWh, for turning a change in state of charge into energy. */
    val USABLE_KWH = mapOf("kona" to 64.0, "fiat500e" to 37.3)
    /**
     * Public charging, kWh paid for to kWh in the battery, by kind. Rapid (DC) skips the car's own
     * charger: ~95%. AC goes through it as at home: ~90% at 7-11 kW (the Kona at home: 6.86 kW in from
     * 7.46 at the wall, unheated), less on slow, long sessions where its fixed load counts for more
     * (~86% at 4-5 kW; home charges at 3.3 kW came out 81-85%). kWh worked out from the car's own charge
     * level are battery-side already.
     */
    const val DC_TO_BATTERY = 0.95
    const val AC_TO_BATTERY = 0.90
    const val SLOW_AC_TO_BATTERY = 0.86
    /** AC of unknown speed (a custom charge marked AC). */
    const val AC_UNKNOWN_TO_BATTERY = 0.88
    /** Average power at or above which a receipt was a rapid (DC) charge, and below which AC was slow (kW). */
    private const val DC_MIN_KW = 20.0
    private const val SLOW_AC_KW = 6.0

    /** A receipt's share into the battery, from its average power (the Kona can't take more than 11 kW on AC). */
    fun receiptToBattery(kwh: Double, start: java.time.Instant, end: java.time.Instant?): Double {
        val h = end?.let { (it.toEpochMilli() - start.toEpochMilli()) / 3_600_000.0 }?.takeIf { it > 0 } ?: return DC_TO_BATTERY
        val kw = kwh / h
        return when { kw >= DC_MIN_KW -> DC_TO_BATTERY; kw >= SLOW_AC_KW -> AC_TO_BATTERY; else -> SLOW_AC_TO_BATTERY }
    }

    /** A custom charge's share into the battery from its [CustomCharge.chargeType]. */
    fun customToBattery(type: String?) = when (type?.lowercase()) {
        "ac" -> AC_UNKNOWN_TO_BATTERY; "battery" -> 1.0; else -> DC_TO_BATTERY
    }
    /** Readings closer together than this are merged into one gap. */
    const val MIN_GAP_DAYS = 14
    /** Gaps with more than this share of their charging unassigned are left out. */
    private const val MAX_UNASSIGNED = 0.1
    private const val DAY_MS = 86_400_000L

    /** The season factor's cosine on [ms]: 1 in mid-July, −1 in mid-January (as [EvSavings.milesPerKwhOn]). */
    fun season(ms: Long, zone: ZoneId = EvSavings.ZONE): Double {
        val day = Instant.ofEpochMilli(ms).atZone(zone).dayOfYear
        return cos(2 * Math.PI * (day - EvSavings.SEASON_PEAK_DAY) / 365.25)
    }

    /**
     * Each car's gaps between readings from [fromMs] (when the charging records start) to [toMs],
     * merged so each spans at least [MIN_GAP_DAYS]; [mpkNow] gives the current settings' mi/kWh for
     * a car on a day, for the comparison.
     */
    fun gaps(points: List<OdoPoint>, energy: List<PackEnergy>, fromMs: Long, toMs: Long,
             mpkNow: (String, Long) -> Double): Map<String, List<OdoGap>> =
        points.filter { it.car in USABLE_KWH }.groupBy { it.car }.mapValues { (car, all) ->
            val pts = all.filter { it.timeMs in fromMs..toMs }.sortedBy { it.timeMs }
            // Keep hand-entered readings; thin OBD ones to the gap length.
            val kept = ArrayList<OdoPoint>()
            for (p in pts) {
                val last = kept.lastOrNull()
                if (last == null || p.timeMs - last.timeMs >= MIN_GAP_DAYS * DAY_MS) kept += p
                else if (p.source != "obd" && last.source == "obd" && kept.size > 1 &&
                    p.timeMs - kept[kept.size - 2].timeMs >= MIN_GAP_DAYS * DAY_MS) kept[kept.size - 1] = p
            }
            kept.zipWithNext().mapNotNull { (a, b) ->
                val inGap = energy.filter { it.timeMs > a.timeMs && it.timeMs <= b.timeMs }
                val mine = inGap.filter { it.car == car }
                val unassigned = inGap.filter { it.car == null }.sumOf { it.packKwh }
                val charged = mine.sumOf { it.packKwh }
                val socA = a.socPct; val socB = b.socPct
                val stored = if (socA != null && socB != null) (socB - socA) / 100 * USABLE_KWH.getValue(car) else 0.0
                val odo = b.miles - a.miles
                if (odo <= 0) return@mapNotNull null
                val mid = (a.timeMs + b.timeMs) / 2
                OdoGap(car, a.timeMs, b.timeMs, odo, charged - stored, unassigned, socA != null && socB != null,
                    mine.sumOf { it.packKwh * mpkNow(car, it.timeMs) } - stored * mpkNow(car, mid))
            }
        }

    /**
     * The best mi/kWh and swing for [car]'s [gaps] and [energy]; [swingNow] is kept when the gaps
     * don't spread across the seasons enough to fit it. Null without at least two usable gaps.
     */
    fun fit(car: String, gaps: List<OdoGap>, energy: List<PackEnergy>, swingNow: Double): CarFit? {
        val usable = gaps.filter { g ->
            val total = g.usedKwh + g.unassignedKwh
            total > 0 && g.unassignedKwh <= MAX_UNASSIGNED * total
        }
        if (usable.size < 2) return null
        // Per gap: A = Σ kWh, B = Σ kWh·cos(season), each less the battery's change at mid-gap.
        val rows = usable.map { g ->
            val mine = energy.filter { it.car == car && it.timeMs > g.fromMs && it.timeMs <= g.toMs }
            val stored = mine.sumOf { it.packKwh } - g.usedKwh
            val midCos = season((g.fromMs + g.toMs) / 2)
            val a = g.usedKwh
            val b = mine.sumOf { it.packKwh * season(it.timeMs) } - stored * midCos
            // Uncertainty in miles: 2% plus the state-of-charge rounding, or half a battery without one.
            val sigma = 0.02 * g.odoMiles + 10 + (if (g.socKnown) 0.03 else 0.25) * USABLE_KWH.getValue(car) * 3.7
            Triple(a, b, sigma)
        }
        val y = usable.map { it.odoMiles }
        var saa = 0.0; var sab = 0.0; var sbb = 0.0; var say = 0.0; var sby = 0.0
        rows.forEachIndexed { i, (a, b, s) ->
            val w = 1 / (s * s)
            saa += w * a * a; sab += w * a * b; sbb += w * b * b; say += w * a * y[i]; sby += w * b * y[i]
        }
        // Can the swing be told apart? Only if the gaps' seasonal mixes differ enough.
        val ratios = rows.map { (a, b, _) -> b / a }
        val spread = (ratios.maxOrNull() ?: 0.0) - (ratios.minOrNull() ?: 0.0)
        val det = saa * sbb - sab * sab
        var m: Double; var swing: Double; var fitted: Boolean
        if (spread >= MIN_SEASON_SPREAD && abs(det) > 1e-9) {
            m = (say * sbb - sby * sab) / det
            val c = (sby * saa - say * sab) / det
            swing = (c / m).coerceIn(0.0, MAX_SWING)
            fitted = true
            // If the swing hit a bound, refit mi/kWh with it fixed there.
            if (swing != c / m) m = fixedSwingMpk(rows, y, swing)
        } else {
            swing = swingNow; fitted = false
            m = fixedSwingMpk(rows, y, swing)
        }
        val out = usable.mapIndexed { i, g -> g.copy(fitMiles = m * (rows[i].first + swing * rows[i].second)) }
        fun rms(f: (OdoGap) -> Double) = sqrt(out.sumOf { val e = (f(it) - it.odoMiles) / it.odoMiles * 100; e * e } / out.size)
        return CarFit(car, m, swing, fitted, out, rms { it.estMiles }, rms { it.fitMiles })
    }

    private fun fixedSwingMpk(rows: List<Triple<Double, Double, Double>>, y: List<Double>, swing: Double): Double {
        var num = 0.0; var den = 0.0
        rows.forEachIndexed { i, (a, b, s) -> val x = a + swing * b; val w = 1 / (s * s); num += w * x * y[i]; den += w * x * x }
        return num / den
    }

    /** The gaps' seasonal mixes (Σ kWh·cos ÷ Σ kWh) must differ by this much to fit the swing. */
    private const val MIN_SEASON_SPREAD = 0.6
    private const val MAX_SWING = 0.3

    /** Noon on a "yyyy-MM-dd" date, epoch ms. */
    fun noon(date: String, zone: ZoneId = EvSavings.ZONE): Long =
        LocalDate.parse(date.take(10)).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
}
