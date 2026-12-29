package no.lionflow.app.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** EV Remote: was the car driven after the route the phone recorded? Times in minutes; the route is 100–120, 10 km. */
class OdoLogTest {
    private val m = 60_000L
    private fun span(km: Double, from: Int, to: Int) = OdoLog.Span(km, from * m, to * m)
    private fun moved(spans: List<OdoLog.Span>, trips: List<Int> = emptyList()) =
        OdoLog.moved(spans, trips.map { it * m }, 100 * m, 120 * m, 10.0, 1000 * m)

    @Test fun parkedSince() = assertFalse(moved(listOf(span(500.0, 0, 95), span(510.0, 121, 990)), listOf(99)))
    @Test fun parkedButSeenLate() = assertFalse(moved(listOf(span(500.0, 0, 95), span(510.4, 900, 990))))
    @Test fun someoneElseDrove() = assertTrue(moved(listOf(span(500.0, 0, 95), span(510.0, 121, 500), span(646.0, 900, 990))))
    @Test fun droveBeforeAnyReport() = assertTrue(moved(listOf(span(500.0, 0, 95), span(646.0, 900, 990))))
    @Test fun aNewerTrip() = assertTrue(moved(emptyList(), listOf(99, 800)))
    @Test fun nothingKnown() = assertFalse(moved(emptyList()))
}
