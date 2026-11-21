package com.richw.sunsynk.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class MileageCheckTest {
    private val zone = ZoneId.of("Europe/London")
    private fun t(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun month(m: String, miles: Double, kwh: Double = miles / 4) = EvMonth(m, kwh, miles, 0.0, 0.0, 0.0, 0, 0)

    @Test
    fun interpolatesBetweenReadingsAndNotOutsideThem() {
        val pts = listOf(OdoPoint("fiat", t("2026-01-01T00:00"), 1000.0, "manual"),
            OdoPoint("fiat", t("2026-01-11T00:00"), 1100.0, "manual"))
        assertEquals(1050.0, MileageCheck.at(pts, t("2026-01-06T00:00"))!!, 1e-9)
        assertNull(MileageCheck.at(pts, t("2025-12-31T00:00")))
        assertNull(MileageCheck.at(pts, t("2026-01-12T00:00")))
    }

    @Test
    fun aCarCountsNothingBeforeItArrivedAndBothCarsAddUp() {
        val pts = listOf(
            OdoPoint("fiat", t("2026-02-01T00:00"), 720.0, "manual"),
            OdoPoint("fiat", t("2026-03-01T00:00"), 1000.0, "manual"),
            OdoPoint("fiat", t("2026-06-01T00:00"), 1920.0, "manual"),        // 92 days, 10 mi/day
            OdoPoint("kona", t("2026-04-25T12:00"), 19469.0, "start"),
            OdoPoint("kona", t("2026-05-01T00:00"), 19569.0, "manual"),
            OdoPoint("kona", t("2026-06-01T00:00"), 20569.0, "manual"),
        )
        val now = t("2026-12-01T00:00")
        val m = MileageCheck.monthly(pts, listOf("2026-03", "2026-04", "2026-05", "2026-06"), zone, now)
        assertTrue(m.getValue("2026-03").complete)                      // the Kona hadn't arrived: nothing missing
        assertEquals(310.0, m.getValue("2026-03").miles, 0.5)
        assertEquals(300.0 + 100.0, m.getValue("2026-04").miles, 0.5)
        assertEquals(310.0 + 1000.0, m.getValue("2026-05").miles, 0.5)
        assertTrue(m.getValue("2026-05").interpolated)                  // the Fiat's readings are 92 days apart
        assertFalse(m.getValue("2026-06").complete)                     // no readings after 1 Jun

        // February is the first month charged (part month), so the totals start in March.
        val c = MileageCheck.compare(listOf(month("2026-02", 50.0, 10.0), month("2026-03", 300.0), month("2026-04", 420.0),
            month("2026-05", 1300.0), month("2026-06", 900.0)), pts, zone, now)
        assertEquals("2026-03", c.from); assertEquals("2026-05", c.to)
        assertEquals(2020.0, c.estimated, 1e-9)
        assertEquals(2020.0, c.odometer, 1.5)
        assertEquals("2026-04", MileageCheck.compare(listOf(month("2026-03", 300.0), month("2026-04", 420.0)),
            pts, zone, now, fromMonth = "2026-04").from)
    }
}
