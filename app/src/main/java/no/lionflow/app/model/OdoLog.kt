package no.lionflow.app.model

import org.json.JSONArray

/**
 * EV Remote: tells whether the car was driven after a route the phone recorded, so the spot where that route ended is
 * no longer where the car is (someone else drove, or the phone stayed at home). Uses the odometer in the car's own
 * reports and the start times of the server's trips. The Mokka-e sends no position, so this is the only check there is.
 */
object OdoLog {
    /** The odometer read [km] from [from] to [to] (times of the first and last report with it). */
    class Span(val km: Double, val from: Long, val to: Long)

    private const val MAX = 400
    private const val MIN = 60_000L

    private fun spans(): List<Span> = try {
        val a = JSONArray(ChargePower.store()?.getString(ChargePower.key("odo"), "[]") ?: "[]")
        (0 until a.length()).map { a.getJSONArray(it).let { x -> Span(x.getDouble(0), x.getLong(1), x.getLong(2)) } }
    } catch (_: Exception) { emptyList() }

    private fun tripStarts(): List<Long> = try {
        val a = JSONArray(ChargePower.store()?.getString(ChargePower.key("tripStarts"), "[]") ?: "[]")
        (0 until a.length()).map { a.getLong(it) }
    } catch (_: Exception) { emptyList() }

    /** Call with every fresh car report. */
    @Synchronized
    fun record(st: VehicleStatus) {
        val km = st.odometerKm?.takeIf { it > 0 } ?: return
        val t = st.updatedAtMillis ?: return
        val list = spans()
        val last = list.lastOrNull()
        if (last != null && t <= last.to) return
        val next = if (last != null && kotlin.math.abs(km - last.km) < 0.2) list.dropLast(1) + Span(last.km, last.from, t) else list + Span(km, t, t)
        ChargePower.store()?.edit()?.putString(ChargePower.key("odo"),
            JSONArray(next.takeLast(MAX).map { JSONArray().put(it.km).put(it.from).put(it.to) }).toString())?.apply()
    }

    /** The server's trips, each time they are loaded. */
    fun noteTrips(trips: List<Trip>) {
        val starts = trips.filter { it.distanceKm >= 0.5 }.mapNotNull { it.startMillis }.sorted().takeLast(100)
        if (starts.isNotEmpty()) ChargePower.store()?.edit()?.putString(ChargePower.key("tripStarts"), JSONArray(starts).toString())?.apply()
    }

    /** True when the car is known to have been driven between the end of the phone's route and [until]. */
    fun movedSince(start: Long, end: Long, km: Double, until: Long): Boolean = moved(spans(), tripStarts(), start, end, km, until)

    internal fun moved(spans: List<Span>, tripStarts: List<Long>, start: Long, end: Long, km: Double, until: Long): Boolean {
        if (tripStarts.any { it > end + MIN && it < until }) return true
        val now = spans.lastOrNull { it.from <= until } ?: return false
        // The first report after the route: the odometer has gone up since then.
        val after = spans.firstOrNull { it.to >= end }
        if (after != null && now.km - after.km > 1) return true
        // No report until after the next drive: the odometer rose clearly more than the route is long.
        val before = spans.lastOrNull { it.from <= start }?.takeIf { it.to >= start - 60 * MIN }
        return before != null && now.km - before.km > km * 1.15 + 5
    }
}
