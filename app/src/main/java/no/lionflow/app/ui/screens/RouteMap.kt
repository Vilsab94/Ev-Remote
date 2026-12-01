package no.lionflow.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import no.lionflow.app.ui.theme.Type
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
import org.maplibre.android.style.sources.GeoJsonSource
import no.lionflow.app.ui.theme.LocalLf

/** A recorded route drawn as a line, with start (green) and end (red) dots. */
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
                    // EV Remote: start = bigger green dot, end = red dot on top (a round trip shows both).
                    st.addLayer(CircleLayer("route-start-l", "route-ends").withProperties(
                        PropertyFactory.circleRadius(9f), PropertyFactory.circleColor(START),
                        PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(3f))
                        .withFilter(Expression.eq(Expression.get("k"), Expression.literal("start"))))
                    st.addLayer(CircleLayer("route-end-l", "route-ends").withProperties(
                        PropertyFactory.circleRadius(6f), PropertyFactory.circleColor(END),
                        PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(2.5f))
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
        // EV Remote: what the two dots mean.
        if (points.size >= 2) Row(Modifier.align(Alignment.BottomStart).padding(10.dp)
            .background(Color(if (dark) 0xCC1B1D21 else 0xCCFFFFFF), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(10.dp).background(Color(0xFF2FB344), CircleShape))
            Text("Start", style = Type.tiny, color = LocalLf.current.text)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(10.dp).background(Color(0xFFE5484D), CircleShape))
            Text("End", style = Type.tiny, color = LocalLf.current.text)
        }
    }
}

private const val START = "#2FB344"
private const val END = "#E5484D"
