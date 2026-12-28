package no.lionflow.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** EV Remote: fast-charging power from the battery level (usable 42.78 kWh). */
class QuickKwTest {
    private fun s(vararg p: Pair<Int, Int>) = p.map { (min, pct) -> min * 60_000L to pct / 100.0 * 42.78 }

    @Test fun fromTheLevel() = assertEquals(36.0, ChargePower.quickKw(s(0 to 42, 5 to 49), 42.78)!!, 0.1)

    @Test fun onlyTheLastTenMinutes() = assertEquals(25.7, ChargePower.quickKw(s(0 to 42, 10 to 60, 20 to 70), 42.78)!!, 0.1)

    @Test fun notFromTooLittle() {
        assertNull(ChargePower.quickKw(s(0 to 42, 2 to 50), 42.78))
        assertNull(ChargePower.quickKw(s(0 to 42, 5 to 45), 42.78))
        assertNull(ChargePower.quickKw(emptyList(), 42.78))
    }
}
