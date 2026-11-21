package com.richw.sunsynk.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant

class IndraShareTest {
    private val id = "7c3a6c7c-2acb-4d04-a338-888fc97fb168"

    private fun dir() = Files.createTempDirectory("indra").toFile().apply {
        resolve("session-$id.json").writeText(
            """{"id":"$id","start":"2026-11-08T17:44:10.195Z","end":"2026-11-09T07:58:56.092Z",
               "totals":{"costInclTax":0.74,"energyKwh":18.5}}""")
        resolve("telemetry-$id.json").writeText(
            """[{"time":"2026-11-09T00:15:39Z","powerKw":0},
                {"time":"2026-11-09T00:16:39Z","powerKw":7.4},
                {"time":"2026-11-09T00:17:39.5Z","powerKw":7.5},
                {"time":"2026-11-09T00:18:39Z","powerKw":0}]""")
        resolve("session-not-an-id.json").writeText("{}")
        resolve("month-2026-11.json").writeText("{}")
    }

    @Test
    fun sessionWithPowerOnAndOffFromTelemetry() {
        val s = IndraShare.sessions(dir()).single()
        assertEquals(id, s.id)
        assertEquals(Instant.parse("2026-11-08T17:44:10.195Z").toEpochMilli(), s.startMs)
        assertEquals(18.5, s.energyKwh, 0.0)
        assertEquals(0.74, s.costGbp!!, 0.0)
        assertEquals(Instant.parse("2026-11-09T00:16:39Z").toEpochMilli(), s.powerOnMs)
        assertEquals(Instant.parse("2026-11-09T00:17:39.5Z").toEpochMilli(), s.powerOffMs)
        assertEquals(7.5, s.peakKw!!, 0.0)
        assertEquals((7.4 * 60.5 + 7.5 * 59.5) / 3600, s.telemetryKwh!!, 1e-9)
    }

    @Test
    fun openSessionAndNoTelemetry() {
        val d = Files.createTempDirectory("indra").toFile()
        d.resolve("session-$id.json").writeText("""{"id":"$id","start":"2026-11-09T18:41:17Z","totals":{"energyKwh":0}}""")
        val s = IndraShare.sessions(d).single()
        assertNull(s.endMs)
        assertNull(s.powerOnMs)
        assertNull(s.telemetryKwh)
    }

    @Test
    fun telemetryRefusesPathTricks() {
        assertTrue(IndraShare.telemetry(dir(), "../shared_prefs/x").isEmpty())
        assertEquals(4, IndraShare.telemetry(dir(), id).size)
    }
}
