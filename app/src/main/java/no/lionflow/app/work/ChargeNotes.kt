package no.lionflow.app.work

import android.content.Context
import no.lionflow.app.LionFlowApp
import no.lionflow.app.model.VehicleStatus

/**
 * EV Remote: "Charging complete" / "Charging stopped" notices. They used to come only from the ~30 min background check
 * (Android can push that back further), while ChargeWake already read the charging car every 15 min, so the notice
 * came late. Now every fresh status from either place goes through here, and the last charging state is kept here,
 * so each change is told once, by whichever check sees it first.
 */
object ChargeNotes {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("charge_notes", Context.MODE_PRIVATE)

    /** [fallback]: the last state from the older notice snapshot, for the first check after an update. */
    @Synchronized
    fun check(app: LionFlowApp, st: VehicleStatus, fallback: String? = null, notify: (Int, String, String) -> Unit) {
        val now = st.chargingStatus ?: return
        val p = prefs(app)
        val prev = p.getString("last", null) ?: fallback
        p.edit().putString("last", now).commit()
        if (prev != "InProgress" || now == prev) return
        val s = app.settings.value
        val pct = st.batteryPct?.toInt()?.toString() ?: "?"
        if (s.notifyChargeDone && now == "Finished")
            notify(1, "Charging complete", "Battery at $pct %.")
        if (s.notifyChargeStopped && (now == "Stopped" || now == "Failure"))
            notify(2, "Charging stopped", "Charging was interrupted at $pct %.")
    }
}
