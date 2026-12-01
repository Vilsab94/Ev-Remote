package no.lionflow.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import no.lionflow.app.ui.theme.LocalLf

/** A recorded route drawn as a line, with a start dot and a chequered finish dot. */
@Composable
fun RouteMap(points: List<Triple<Double, Double, Long>>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val dark = LocalLf.current.isDark
    val mapView = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx).apply { onCreate(null); onStart(); onResume() }
    }
    DisposableEffect(Unit) { onDispose { mapView.onPause(); mapView.onStop(); mapView.onDestroy() } }

    val line = remember(points) {
        val coords = points.joinToString(",") { "[${it.second},${it.first}]" }
        """{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]},"properties":{}}"""
    }
    val ends = remember(points) {
        if (points.isEmpty()) """{"type":"FeatureCollection","features":[]}""" else {
            val a = points.first(); val b = points.last()
            """{"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[${a.second},${a.first}]},"properties":{"k":"start"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[${b.second},${b.first}]},"properties":{"k":"end"}}]}"""
        }
    }

    Box(modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(18.dp))) {
        AndroidView(factory = {
            mapView.getMapAsync { m ->
                m.uiSettings.isAttributionEnabled = false
                m.uiSettings.isLogoEnabled = false
                m.uiSettings.isCompassEnabled = false
                val url = if (dark) "https://tiles.openfreemap.org/styles/dark" else "https://tiles.openfreemap.org/styles/positron"
                m.setStyle(Style.Builder().fromUri(url)) { st ->
                    st.addSource(GeoJsonSource("route-src", line))
                    st.addLayer(LineLayer("route", "route-src").withProperties(
                        PropertyFactory.lineColor("#2F7CF6"), PropertyFactory.lineWidth(5f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                    st.addSource(GeoJsonSource("route-ends", ends))
                    st.addLayer(CircleLayer("route-ends-l", "route-ends").withProperties(
                        PropertyFactory.circleRadius(6f), PropertyFactory.circleColor("#FFFFFF"),
                        PropertyFactory.circleStrokeColor("#2F7CF6"), PropertyFactory.circleStrokeWidth(3f))
                        .withFilter(Expression.eq(Expression.get("k"), Expression.literal("start"))))
                    // EV Remote: the end is a chequered finish dot, drawn on top.
                    st.addImage("route-finish", finishDot(ctx.resources.displayMetrics.density))
                    st.addLayer(SymbolLayer("route-finish-l", "route-ends").withProperties(
                        PropertyFactory.iconImage("route-finish"), PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true))
                        .withFilter(Expression.eq(Expression.get("k"), Expression.literal("end"))))
                    if (points.size >= 2) {
                        val b = LatLngBounds.Builder()
                        points.forEach { b.include(LatLng(it.first, it.second)) }
                        try { m.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 60)) } catch (_: Exception) {}
                    } else points.firstOrNull()?.let { m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.first, it.second), 14.0)) }
                }
            }
            mapView
        })
    }
}

/** EV Remote: a round chequered finish marker (black and white squares, white rim, dark outline). */
private fun finishDot(density: Float): android.graphics.Bitmap {
    val size = (22 * density).toInt().coerceAtLeast(16)
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val cv = android.graphics.Canvas(bmp)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val r = size / 2f
    p.color = 0xFF1A1A1A.toInt(); cv.drawCircle(r, r, r, p)                 // outline
    p.color = 0xFFFFFFFF.toInt(); cv.drawCircle(r, r, r - 1.2f * density, p) // white rim
    val inner = r - 3f * density
    cv.save()
    cv.clipPath(android.graphics.Path().apply { addCircle(r, r, inner, android.graphics.Path.Direction.CW) })
    val n = 4
    val cell = inner * 2 / n
    val left = r - inner
    p.color = 0xFF1A1A1A.toInt()
    for (i in 0 until n) for (j in 0 until n) if ((i + j) % 2 == 0)
        cv.drawRect(left + i * cell, left + j * cell, left + (i + 1) * cell, left + (j + 1) * cell, p)
    cv.restore()
    return bmp
}
