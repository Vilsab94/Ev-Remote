package no.lionflow.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** EV Remote: trip energy from the battery level (Mokka-e, 46 kWh × 93 % = 42.78 kWh). */
class TripLevelTest {
    private val battery = 42.78
    private val min = 60_000L
    private fun trip(km: Double, kwh: Double?, from: Double?, to: Double?) =
        Trip("t", 1000 * min, 1060 * min, km, 3600.0, kwh, kwh?.let { it / km * 100 }, null, batteryStartPct = from, batteryEndPct = to)
    private fun fill(t: Trip, levels: List<LevelLog.Sample> = emptyList()) = TripEnergy.fill(listOf(t), battery, electric = true, levels = levels).first()

    @Test fun longTripUsesTheLevel() {
        assertEquals(12.41, fill(trip(63.0, 10.4, 100.0, 71.0)).kwh!!, 0.01)
        // The same with and without the server's figure: no jump.
        assertEquals(12.41, fill(trip(63.0, null, 100.0, 71.0)).kwh!!, 0.01)
    }

    @Test fun shortTripKeepsTheServersFigure() {
        assertEquals(0.9, fill(trip(5.0, 0.9, 81.0, 79.0)).kwh!!, 0.001)
        // 4 % gone means at least 3 %: 0.8 kWh leaves something out.
        assertEquals(1.283, fill(trip(5.0, 0.8, 81.0, 77.0)).kwh!!, 0.001)
    }

    @Test fun chargedOnTheWayIgnoresTheLevel() {
        val f = fill(trip(100.0, 18.0, 90.0, 80.0))
        assertEquals(18.0, f.kwh!!, 0.001)
        assertNull(f.batteryStartPct)
    }

    @Test fun levelsFromTheCarsReports() {
        val s = listOf(LevelLog.Sample(990 * min, 100.0, false), LevelLog.Sample(1030 * min, 80.0, false), LevelLog.Sample(1061 * min, 58.0, false))
        val f = fill(trip(91.0, 15.0, null, null), s)
        assertEquals(17.97, f.kwh!!, 0.01)
        assertEquals(58.0, f.batteryEndPct!!, 0.0)
    }

    @Test fun levelsWhileChargingAreNotUsed() {
        val s = listOf(LevelLog.Sample(900 * min, 40.0, true), LevelLog.Sample(1064 * min, 60.0, true))
        assertNull(fill(trip(91.0, 15.0, null, null), s).batteryStartPct)
    }
}
