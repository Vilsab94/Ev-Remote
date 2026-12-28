package no.lionflow.app.model

import org.json.JSONArray

/**
 * EV Remote: the battery levels (%) the car reported, each with the time the level itself was read (the energy's own
 * updatedAt, which can be older than the report's odometer). Used for a trip's level at its start and end when the
 * server's trip has none.
 */
object LevelLog {
    /** [open] = plugged in or charging: the level may have gone up after this reading. */
    class Sample(val t: Long, val pct: Double, val open: Boolean)

    private const val MAX = 1500
    private const val MIN = 60_000L

    private fun load(): List<Sample> = try {
        val a = JSONArray(ChargePower.store()?.getString(ChargePower.key("levels"), "[]") ?: "[]")
        (0 until a.length()).map { a.getJSONArray(it).let { x -> Sample(x.getLong(0), x.getDouble(1), x.getInt(2) == 1) } }
    } catch (_: Exception) { emptyList() }

    /** Call with every fresh car report. */
    @Synchronized
    fun record(st: VehicleStatus) {
        if (st.energyType != "Electric") return
        val pct = st.batteryPct?.takeIf { it in 0.0..100.0 } ?: return
        val t = st.energyAtMillis ?: return
        val list = load()
        if (list.any { it.t == t }) return
        val keep = (list + Sample(t, pct, st.plugged || st.isCharging)).sortedBy { it.t }.takeLast(MAX)
        ChargePower.store()?.edit()?.putString(ChargePower.key("levels"),
            JSONArray(keep.map { JSONArray().put(it.t).put(it.pct).put(if (it.open) 1 else 0) }).toString())?.apply()
    }

    /** All readings, oldest first. */
    fun list(): List<Sample> = load()

    /** The level when a trip started: the last reading before it, if the car can't have been charged since. */
    fun atStart(all: List<Sample>, start: Long): Double? =
        all.lastOrNull { it.t <= start + 2 * MIN }?.takeIf { start - it.t <= if (it.open) 10 * MIN else 120 * MIN }?.pct

    /** The level when a trip ended: the first reading after it (before any charging), else one from its last minutes. */
    fun atEnd(all: List<Sample>, end: Long): Double? =
        all.firstOrNull { it.t >= end - MIN }?.takeIf { it.t <= end + 15 * MIN && !it.open }?.pct
            ?: all.lastOrNull { it.t <= end }?.takeIf { end - it.t <= 3 * MIN && !it.open }?.pct
}
