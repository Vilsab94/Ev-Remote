package no.lionflow.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import no.lionflow.app.LionFlowApp
import no.lionflow.app.MainActivity
import no.lionflow.app.R
import no.lionflow.app.ui.l10n.tr

/**
 * EV Remote: the small home-screen widget. Battery %, charging / plugged in, a pre-heating light
 * (orange = off, green = on) and refresh. Uses the same data and refresh as the big widget (CarWidget);
 * tapping anywhere else opens the app.
 */
class MiniWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        no.lionflow.app.work.Waker.schedule(context.applicationContext as LionFlowApp)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        render(context, appWidgetManager, appWidgetIds)
        if (WidgetData.load(context) == null) CarWidget.refresh(context)
    }

    companion object {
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
            val snap = WidgetData.load(ctx)
            val refreshing = WidgetData.isRefreshing(ctx)
            val signedIn = app.api.isSignedIn
            val v = RemoteViews(ctx.packageName, R.layout.widget_mini)

            v.setViewVisibility(R.id.m_refresh_icon, if (refreshing) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.m_spinner, if (refreshing) View.VISIBLE else View.GONE)

            if (snap == null || !signedIn) {
                v.setTextViewText(R.id.m_battery, "—")
                v.setTextViewText(R.id.m_state, tr("No data yet"))
                v.setImageViewResource(R.id.m_state_icon, R.drawable.ic_w_plug)
                v.setImageViewResource(R.id.m_heat_icon, R.drawable.ic_w_fan_on)
            } else {
                val battery = snap.optDouble("battery", -1.0)
                val charging = snap.optBoolean("charging")
                val plugged = snap.optBoolean("plugged")
                val kw = snap.optString("kw").takeIf { it.isNotBlank() }
                v.setTextViewText(R.id.m_battery, if (battery >= 0) withSmall("${battery.toInt()}", "%", 0.5f) else "—")
                v.setImageViewResource(R.id.m_state_icon, if (charging) R.drawable.ic_w_bolt else R.drawable.ic_w_plug)
                v.setTextViewText(R.id.m_state, tr(when {
                    charging -> "Charging" + (kw?.let { " $it" } ?: "")
                    plugged -> "Plugged in"
                    else -> "Not plugged in"
                }))
                v.setTextColor(R.id.m_state, ctx.getColor(if (charging || plugged) R.color.widget_text else R.color.widget_muted))
                v.setImageViewResource(R.id.m_heat_icon, if (snap.optBoolean("precond")) R.drawable.ic_w_fan_green else R.drawable.ic_w_fan_on)
            }
            v.setTextViewText(R.id.m_updated, tr(WidgetData.status(ctx) ?: CarWidget.updatedLine(snap, signedIn, short = true)))

            v.setOnClickPendingIntent(R.id.m_root, PendingIntent.getActivity(
                ctx, 11, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.m_refresh, PendingIntent.getBroadcast(
                ctx, 12, Intent(ctx, CarWidget::class.java).setAction(CarWidget.ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }

        private fun withSmall(big: String, small: String, f: Float): CharSequence =
            android.text.SpannableString(big + small).apply {
                setSpan(android.text.style.RelativeSizeSpan(f), big.length, big.length + small.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
    }
}
