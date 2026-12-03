package no.lionflow.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import no.lionflow.app.LionFlowApp
import no.lionflow.app.MainActivity
import no.lionflow.app.R
import no.lionflow.app.api.CommandResult
import no.lionflow.app.ui.l10n.tr

/**
 * EV Remote: the small home-screen widget (3×1, light). Top: plug (green = plugged in), bolt (green = charging),
 * battery bar, % and range. Bottom: when updated (tap to refresh), pre-heating on (green while running) and
 * off (red while the request is sent). Same data and refresh as the big widget (CarWidget); tapping
 * anywhere else opens the app.
 */
class MiniWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        no.lionflow.app.work.Waker.schedule(context.applicationContext as LionFlowApp)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        render(context, appWidgetManager, appWidgetIds)
        if (WidgetData.load(context) == null) CarWidget.refresh(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_HEAT_ON -> preheat(context, true)
            ACTION_HEAT_OFF -> preheat(context, false)
        }
    }

    companion object {
        const val ACTION_HEAT_ON = "no.lionflow.app.MINI_HEAT_ON"
        const val ACTION_HEAT_OFF = "no.lionflow.app.MINI_HEAT_OFF"
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("lf_widget_mini", Context.MODE_PRIVATE)

        /** "on" / "off" while a pre-heating request is on its way, else null. */
        internal fun sending(ctx: Context): String? = prefs(ctx).getString("sending", null)?.let { v ->
            // A request never takes more than a few minutes; don't stay red if the app was killed meanwhile.
            if (System.currentTimeMillis() - prefs(ctx).getLong("sendingAt", 0) > 5 * 60_000) null else v
        }
        internal fun setSending(ctx: Context, v: String?) {
            prefs(ctx).edit().putString("sending", v).putLong("sendingAt", System.currentTimeMillis()).apply()
            CarWidget.updateAll(ctx)
        }

        /** After a pre-heating command the car takes a while to report it: show the new state for 5 minutes. */
        internal fun hold(ctx: Context, on: Boolean) {
            prefs(ctx).edit().putBoolean("hold", on).putLong("holdUntil", System.currentTimeMillis() + 5 * 60_000).apply()
            CarWidget.updateAll(ctx)
        }
        private fun held(ctx: Context): Boolean? =
            if (System.currentTimeMillis() < prefs(ctx).getLong("holdUntil", 0)) prefs(ctx).getBoolean("hold", false) else null

        private fun preheat(ctx: Context, on: Boolean) {
            val app = ctx.applicationContext as LionFlowApp
            if (!app.remote.isSetUp) { toast(ctx, "Set up remote control first (Settings › Security)"); return }
            if (sending(ctx) != null) return
            setSending(ctx, if (on) "on" else "off")
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "widget-preheat", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<MiniPreheatWorker>().setInputData(workDataOf("on" to on)).build(),
            )
        }

        internal fun toast(ctx: Context, text: String) = android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(ctx, tr(text), android.widget.Toast.LENGTH_LONG).show()
        }

        /** "177" bold and dark with a smaller grey " km" after it. */
        private fun unitText(number: String, unit: String, grey: Int): CharSequence =
            android.text.SpannableString(number + unit).apply {
                val s = number.length; val e = s + unit.length; val f = android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                setSpan(android.text.style.RelativeSizeSpan(0.47f), s, e, f)
                setSpan(android.text.style.ForegroundColorSpan(grey), s, e, f)
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), s, e, f)
            }

        /** "Updated 10 min ago" as in the app (or "Asleep · 3 h ago" when the car hasn't reported for a while). */
        private fun updatedAt(snap: org.json.JSONObject?, signedIn: Boolean): String =
            CarWidget.updatedLine(snap, signedIn, short = true)

        /** While charging: when it reaches the limit (or full), e.g. "To 80% by 21:15"; null when the car gives no time. */
        private fun chargeEnd(ctx: Context, snap: org.json.JSONObject): String? {
            val min = snap.optInt("remaining", -1)
            if (!snap.optBoolean("charging") || min < 0) return null
            val end = snap.optLong("carTime", snap.optLong("fetched", 0L)) + min * 60_000L
            if (end < System.currentTimeMillis()) return null
            val at = android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(end))
            val to = snap.optInt("remainingTo", -1)
            return if (to in 1..99) tr("To $to% by") + " $at" else tr("Full by") + " $at"
        }

        /** The car hasn't reported for over 3 hours: the "Updated" line turns orange. */
        private fun stale(snap: org.json.JSONObject?): Boolean {
            val t = snap?.optLong("carTime", snap.optLong("fetched", 0L)) ?: return false
            return t > 0 && System.currentTimeMillis() - t > 3 * 60 * 60_000L
        }

        private val BARS = intArrayOf(R.id.m_bar, R.id.m_bar_orange, R.id.m_bar_red)

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, MiniWidget::class.java))
            if (ids.isNotEmpty()) render(ctx, mgr, ids)
        }

        fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val views = build(ctx)
            for (id in ids) mgr.updateAppWidget(id, views)
        }

        private fun build(ctx: Context): RemoteViews {
            val app = ctx.applicationContext as LionFlowApp
            val s = app.settings.value
            val snap = WidgetData.load(ctx)
            val refreshing = WidgetData.isRefreshing(ctx)
            val signedIn = app.api.isSignedIn
            // Look (Settings → Widgets): 0 light, 1 light see-through, 2 dark see-through, 3 dark, more see-through.
            val look = s.miniStyle.coerceIn(0, 3)
            val dark = look >= 2
            val v = RemoteViews(ctx.packageName, if (dark) R.layout.widget_mini_dark else R.layout.widget_mini)
            val muted = ctx.getColor(when { dark -> R.color.mini_d_muted; look == 1 -> R.color.mini_muted_glass; else -> R.color.mini_muted })
            if (look > 0) {
                v.setInt(R.id.m_root, "setBackgroundResource", when (look) { 1 -> R.drawable.widget_mini_bg_glass; 2 -> R.drawable.widget_mini_bg_dark; else -> R.drawable.widget_mini_bg_dark2 })
                v.setInt(R.id.m_panel, "setBackgroundResource", when (look) { 1 -> R.drawable.widget_mini_panel_glass; 2 -> R.drawable.widget_mini_panel_dark; else -> R.drawable.widget_mini_panel_dark2 })
                v.setInt(R.id.m_refresh, "setBackgroundResource", when (look) { 1 -> R.drawable.widget_mini_round_glass; 2 -> R.drawable.widget_mini_round_dark; else -> R.drawable.widget_mini_round_dark2 })
                if (look == 1) v.setInt(R.id.m_divider, "setBackgroundColor", ctx.getColor(R.color.mini_divider_glass))
                v.setTextColor(R.id.m_name, muted)
            }

            v.setTextViewText(R.id.m_name, tr(s.carName))
            v.setViewVisibility(R.id.m_refresh_icon, if (refreshing) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.m_spinner, if (refreshing) View.VISIBLE else View.GONE)

            var charging = false; var plugged = false; var precond = false; var delayed = false
            if (snap == null || !signedIn) {
                v.setTextViewText(R.id.m_pct, "—")
                v.setTextViewText(R.id.m_km, "—")
                v.setProgressBar(R.id.m_bar, 100, 0, false)
                v.setViewVisibility(R.id.m_bar, View.VISIBLE)
                v.setViewVisibility(R.id.m_bar_orange, View.GONE)
                v.setViewVisibility(R.id.m_bar_red, View.GONE)
            } else {
                val battery = snap.optDouble("battery", -1.0)
                val range = snap.optDouble("range", -1.0)
                charging = snap.optBoolean("charging")
                plugged = snap.optBoolean("plugged") || charging
                precond = held(ctx) ?: snap.optBoolean("precond")
                delayed = !charging && snap.optBoolean("delayed")
                // Number (green while charging), smaller grey % sign, as with km.
                v.setTextViewText(R.id.m_pct, if (battery >= 0) android.text.SpannableString("${battery.toInt()}%").apply {
                    val n = length - 1; val f = android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    if (charging) setSpan(android.text.style.ForegroundColorSpan(ctx.getColor(R.color.mini_green)), 0, n, f)
                    setSpan(android.text.style.RelativeSizeSpan(0.67f), n, length, f)
                    setSpan(android.text.style.ForegroundColorSpan(muted), n, length, f)
                } else "—")
                // Bar colour: green, orange below 20 %, red below 10 %.
                val bar = when { battery in 0.0..9.99 -> R.id.m_bar_red; battery in 0.0..19.99 -> R.id.m_bar_orange; else -> R.id.m_bar }
                for (id in BARS) v.setViewVisibility(id, if (id == bar) View.VISIBLE else View.GONE)
                v.setProgressBar(bar, 100, battery.coerceIn(0.0, 100.0).toInt(), false)
                // EV Remote's own charge limit, when it's on and the car is plugged in: light green from the battery level up to the limit.
                val limit = if (s.chargeLimitOn && plugged && battery >= 0 && s.chargeLimitPct > battery) s.chargeLimitPct else 0
                v.setInt(bar, "setSecondaryProgress", limit)
                val mi = s.distanceUnit == "mi"
                // Bold number, smaller grey unit, as in the classic EV app widgets.
                v.setTextViewText(R.id.m_km, if (range >= 0) unitText("${Math.round(if (mi) range * 0.621371 else range)}", " " + tr(if (mi) "mi" else "km"), muted) else "—")
            }
            v.setImageViewResource(R.id.m_plug, if (plugged) R.drawable.ic_m_plug_green else R.drawable.ic_m_plug_grey)
            // Bolt: green charging, blue plugged in and waiting for the delayed start, grey otherwise.
            v.setImageViewResource(R.id.m_bolt, when { charging -> R.drawable.ic_m_bolt_green; delayed -> R.drawable.ic_m_bolt_blue; else -> R.drawable.ic_m_bolt_grey })
            v.setContentDescription(R.id.m_plug, tr(if (plugged) "Plugged in" else "Not plugged in"))
            v.setContentDescription(R.id.m_bolt, tr(when { charging -> "Charging"; delayed -> "Waiting for the scheduled start"; else -> "Not charging" }))

            // Pre-heating: the "on" fan turns green while running (or being started), the "off" fan red while the stop is sent.
            val sending = sending(ctx)
            val onLit = sending == "on" || (precond && sending != "off")
            val offLit = sending == "off"
            v.setImageViewResource(R.id.m_heat_on_icon, if (onLit) R.drawable.ic_m_fan_green else if (dark) R.drawable.ic_m_fan_light else R.drawable.ic_m_fan_dark)
            v.setImageViewResource(R.id.m_heat_off_icon, if (offLit) R.drawable.ic_m_fan_off_red else if (dark) R.drawable.ic_m_fan_off_light else R.drawable.ic_m_fan_off_dark)

            val status = WidgetData.status(ctx)
            val end = if (status == null && snap != null && signedIn) chargeEnd(ctx, snap) else null
            val line = status?.let { tr(it) } ?: end ?: tr(updatedAt(snap, signedIn))
            v.setTextViewText(R.id.m_updated, when (sending) {
                "on" -> tr("Starting pre-heating…")
                "off" -> tr("Stopping pre-heating…")
                else -> line
            })
            // Old data (no report for over 3 h): orange, so it's clear a refresh is worth it.
            val old = sending == null && status == null && end == null && signedIn && stale(snap)
            v.setTextColor(R.id.m_updated, if (old) ctx.getColor(R.color.mini_orange_text) else muted)

            v.setOnClickPendingIntent(R.id.m_root, PendingIntent.getActivity(
                ctx, 11, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.m_refresh, PendingIntent.getBroadcast(
                ctx, 12, Intent(ctx, CarWidget::class.java).setAction(CarWidget.ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.m_heat_on, PendingIntent.getBroadcast(
                ctx, 13, Intent(ctx, MiniWidget::class.java).setAction(ACTION_HEAT_ON),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.m_heat_off, PendingIntent.getBroadcast(
                ctx, 14, Intent(ctx, MiniWidget::class.java).setAction(ACTION_HEAT_OFF),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}

/**
 * EV Remote: starts or stops pre-heating from the small widget, the same way as the app's button. A plugged-in
 * car that isn't charging gets charging switched on first when "grid power for schedules" is on (the widget
 * can't ask), so the heater doesn't drain the battery.
 */
class MiniPreheatWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as LionFlowApp
        val on = inputData.getBoolean("on", true)
        val label = if (on) "Pre-heating" else "Stop pre-heating"
        var stopSentAt = 0L
        var stopPrograms = org.json.JSONObject()
        try {
            val vehicle = app.api.cachedVehicle() ?: run { MiniWidget.toast(app, "Open EV Remote to finish setup"); return Result.success() }
            val st = app.api.readStatus(vehicle)
            if (on && st.energyType == "Hybrid" && (st.batteryPct ?: 100.0) < 50 && !st.plugged) {
                MiniWidget.toast(app, "Plug-in hybrids can only pre-heat with at least 50 % battery. Charge the car first.")
                return Result.success()
            }
            val gp = no.lionflow.app.work.GridPreheat
            if (on && gp.wouldUseBattery(st) && gp.forSchedules(app)) {
                val c = gp.startChargingNow(app, st)
                if (c is CommandResult.Failed) app.remote.addLog("widget pre-heating: couldn't start charging (${c.reason}), from the battery")
            }
            val sentAt = System.currentTimeMillis()
            val r = app.remote.preconditioning(on, st.programsJson())
            if (!on && r !is CommandResult.Failed) { stopSentAt = sentAt; stopPrograms = st.programsJson() }
            val already = r is CommandResult.Failed && r.reason.contains(if (on) "already running" else "wasn't running")
            if (r !is CommandResult.Failed || already) no.lionflow.app.model.ChargePower.rememberPrecond(on)
            val ended = if (on) r is CommandResult.Failed && !already else r !is CommandResult.Failed || already
            if (ended && gp.active(app)) gp.stopCharging(app, if (on) "pre-heating didn't start" else "pre-heating stopped")
            app.remote.addLog("widget $label: " + when (r) { is CommandResult.Failed -> r.reason; else -> "sent" })
            if (r is CommandResult.Failed && !already) MiniWidget.toast(app, "$label didn't go through: ${r.reason}")
            else {
                // Show the new state straight away; the car's own report follows.
                MiniWidget.hold(app, on)
                MiniWidget.toast(app, if (on) "Pre-heating on" else "Pre-heating off")
            }
        } catch (e: Exception) {
            app.remote.addLog("widget $label failed: ${e.javaClass.simpleName}")
            MiniWidget.toast(app, "$label didn't go through — try again in the app")
        } finally {
            MiniWidget.setSending(app, null)
        }
        // After a stop: make sure it really stopped; sent once more if the car keeps going (LionFlow 46fb80d).
        if (stopSentAt > 0) try {
            if (!app.remote.confirmPreconditioningStopped(stopSentAt) { stopPrograms })
                MiniWidget.toast(app, "The car still reports pre-heating. Try again, or stop it in the car.")
        } catch (_: Exception) { }
        // Read the car's status a little later so the widget shows what the car really does.
        try {
            if (stopSentAt == 0L) delay(20_000)
            app.api.cachedVehicle()?.let { v -> WidgetData.save(app, no.lionflow.app.model.ChargePower.record(app.api.readStatus(v))) }
        } catch (_: Exception) { }
        return Result.success()
    }
}
