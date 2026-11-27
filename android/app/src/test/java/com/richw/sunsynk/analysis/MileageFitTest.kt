package com.richw.sunsynk.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MileageFitTest {
    private fun ms(date: String) = MileageFit.noon(date)

    /** A car charging 10 kWh every 2 days for a year, driving at [mpk] with [swing]; readings every ~2 months. */
    private fun world(car: String, mpk: Double, swing: Double, soc: Boolean = true): Pair<List<OdoPoint>, List<PackEnergy>> {
        val start = LocalDate.of(2025, 4, 1)
        val energy = (0 until 365 step 2).map { PackEnergy(car, ms(start.plusDays(it.toLong()).toString()), 10.0) }
        val points = ArrayList<OdoPoint>()
        var miles = 10_000.0
        var last = ms(start.toString()) - 1
        for (k in 0..6) {
            val t = ms(start.plusDays(k * 60L).toString()) + 3_600_000
            miles += energy.filter { it.timeMs in (last + 1)..t }.sumOf { it.packKwh * mpk * (1 + swing * MileageFit.season(it.timeMs)) }
            points += OdoPoint(car, t, miles, "manual", socPct = if (soc) 50.0 else null)
            last = t
        }
        return points to energy
    }

    @Test fun recoversTheMilesPerKwhAndTheSwing() {
        val (points, energy) = world("kona", 3.9, 0.12)
        val gaps = MileageFit.gaps(points, energy, 0, Long.MAX_VALUE) { _, _ -> 3.6 }.getValue("kona")
        val f = MileageFit.fit("kona", gaps, energy, 0.0)!!
        assertTrue(f.swingFitted)
        assertEquals(3.9, f.milesPerKwh, 0.01)
        assertEquals(0.12, f.seasonalSwing, 0.01)
        assertTrue(f.rmsPctFit < 0.5)
        assertTrue(f.rmsPctNow > 3)
    }

    @Test fun aRiseInChargeLevelIsTakenOff() {
        // 100 kWh charged, the battery 20% fuller at the end: 100 - 0.2 × 64 = 87.2 kWh driven.
        val e = listOf(PackEnergy("kona", ms("2026-01-10"), 100.0))
        val pts = listOf(OdoPoint("kona", ms("2026-01-01"), 1000.0, "manual", socPct = 30.0),
            OdoPoint("kona", ms("2026-02-01"), 1000.0 + 87.2 * 4, "manual", socPct = 50.0))
        val g = MileageFit.gaps(pts, e, 0, Long.MAX_VALUE) { _, _ -> 4.0 }.getValue("kona").single()
        assertEquals(87.2, g.usedKwh, 1e-9)
        assertEquals(87.2 * 4, g.estMiles, 1e-6)
    }

    @Test fun keepsTheSwingWhenTheGapsAreAllOneSeason() {
        val e = (0 until 60).map { PackEnergy("fiat500e", ms(LocalDate.of(2026, 6, 1).plusDays(it.toLong()).toString()), 5.0) }
        val pts = listOf("2026-05-31", "2026-06-20", "2026-07-10", "2026-07-31").mapIndexed { i, d ->
            OdoPoint("fiat500e", ms(d) + 7_200_000, 20_000.0 + i * 100 * 3.5, "manual", socPct = 60.0)
        }
        val gaps = MileageFit.gaps(pts, e, 0, Long.MAX_VALUE) { _, _ -> 3.5 }.getValue("fiat500e")
        val f = MileageFit.fit("fiat500e", gaps, e, 0.1)!!
        assertFalse(f.swingFitted)
        assertEquals(0.1, f.seasonalSwing, 1e-12)
    }

    @Test fun eachCarUsesItsOwnFigures() {
        val cfg = EvSavingsConfig(milesPerKwh = 3.6, perCarMileage = true,
            cars = listOf(CarMileage("kona", 4.0, 0.0), CarMileage("fiat500e", 3.5, 0.0)))
        val day = EvDay("2026-03-01", 10.0, 1.0, cars = mapOf("kona" to 0.5, "fiat500e" to 0.25, "" to 0.25))
        assertEquals(0.5 * 4.0 + 0.25 * 3.5 + 0.25 * 3.6, EvSavings.dayMilesPerKwh(cfg, day), 1e-12)
        // Measured months win when switched on.
        val m = mapOf("kona" to mapOf("2026-03" to 4.2))
        assertEquals(0.5 * 4.2 + 0.25 * 3.5 + 0.25 * 3.6, EvSavings.dayMilesPerKwh(cfg.copy(measuredMilesPerKwh = true), day, m), 1e-12)
        // Off: the shared figure.
        assertEquals(3.6, EvSavings.dayMilesPerKwh(cfg.copy(perCarMileage = false), day), 1e-12)
    }

    @Test fun theNewSettingsSurviveSavingAndLoading() {
        val cfg = EvSavingsConfig(perCarMileage = true, measuredMilesPerKwh = true,
            cars = listOf(CarMileage("kona", 3.8, 0.05, 37.8), CarMileage("fiat500e", 3.6, 0.15)), mpgSwing = 0.06,
            beforeCharger = listOf(ExtraCharge("2026-08", 42.9, 3.99, "kona", "2026-08-25"), ExtraCharge("2025-01", 75.0, 24.18)))
        assertEquals(cfg, com.richw.sunsynk.parseEvSavings(com.richw.sunsynk.evSavingsToJson(cfg)))
    }

    @Test fun publicChargesReachTheBatteryByKind() {
        val t0 = java.time.Instant.parse("2026-08-08T10:00:00Z")
        fun after(min: Long) = t0.plusSeconds(min * 60)
        assertEquals(0.95, MileageFit.receiptToBattery(45.9, t0, after(50)), 1e-12)     // 55 kW: rapid
        assertEquals(0.90, MileageFit.receiptToBattery(27.1, t0, after(150)), 1e-12)    // 10.8 kW: AC
        assertEquals(0.86, MileageFit.receiptToBattery(39.7, t0, after(632)), 1e-12)    // 3.8 kW: slow AC
        assertEquals(0.95, MileageFit.receiptToBattery(20.0, t0, null), 1e-12)          // no end: assume rapid
        assertEquals(1.0, MileageFit.customToBattery("battery"), 1e-12)
        assertEquals(0.88, MileageFit.customToBattery("AC"), 1e-12)
        assertEquals(0.95, MileageFit.customToBattery(null), 1e-12)
    }

    @Test fun eachMileIsComparedWithThePetrolCarItReplaced() {
        // 10 kWh at 90%: Kona half (4.0 mi/kWh, vs a 38 mpg i30), Fiat half (3.5, vs a 47.7 mpg i10).
        val cfg = EvSavingsConfig(mpg = 45.0, chargeEfficiency = 0.9, perCarMileage = true,
            cars = listOf(CarMileage("kona", 4.0, 0.0, 38.0), CarMileage("fiat500e", 3.5, 0.0, 47.7)))
        val day = EvDay("2026-04-15", 10.0, 1.0, cars = mapOf("kona" to 0.5, "fiat500e" to 0.5))
        val (mi, l) = EvSavings.homeMilesAndLitres(cfg, day)
        assertEquals(18.0 + 15.75, mi, 1e-9)
        assertEquals((18.0 / 38.0 + 15.75 / 47.7) * EvSavings.LITRES_PER_GALLON, l, 1e-9)
        // The petrol swing: worse in mid-January, better in mid-July.
        val swung = cfg.copy(mpgSwing = 0.06)
        assertEquals(38.0 * 0.94, EvSavings.mpgFor(swung, "kona", "2026-01-15"), 0.05)
        assertEquals(38.0 * 1.06, EvSavings.mpgFor(swung, "kona", "2026-07-15"), 0.05)
    }

    @Test fun aMonthsChargesAddUpToTheMonth() {
        val national = listOf(LocalDate.of(2026, 3, 1) to 150.0)
        val days = listOf(
            EvDay("2026-03-02", 20.0, 1.0, cars = mapOf("kona" to 1.0)),
            EvDay("2026-03-05", 12.0, 0.6, cars = mapOf("kona" to 0.5, "fiat500e" to 0.5)),
            EvDay("2026-03-09", 30.0, 12.0, public = true, toBattery = 0.95, label = "Somewhere services"))
        val cfg = EvSavingsConfig(perCarMileage = true, cars = listOf(CarMileage("kona", 3.8, 0.0, 38.0), CarMileage("fiat500e", 3.6, 0.0, 47.7)))
        val r = EvSavings.calculate(days, cfg, national, emptyMap(), 0, today = LocalDate.of(2026, 3, 31))
        val m = r.months.single(); val d = r.details.getValue("2026-03")
        assertEquals(3, d.size)
        assertEquals(m.miles, d.sumOf { it.miles }, 1e-9)
        assertEquals(m.petrolCost, d.sumOf { it.petrolCost }, 1e-9)
        assertEquals(m.evCost, d.sumOf { it.cost }, 1e-9)
        assertEquals("Somewhere services", d.last().label)
        assertTrue(d.last().public)
    }
}
