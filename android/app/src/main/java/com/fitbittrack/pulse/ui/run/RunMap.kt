package com.fitbittrack.pulse.ui.run

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fitbittrack.pulse.run.GeoPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/*
 * The route on a street map. Map pictures come from OpenFreeMap (free, no account), drawn by MapLibre.
 * The route itself is never sent anywhere: the map service only sees which area is being looked at.
 * Without internet (or if the service is down) the route is drawn on its own.
 */

private const val LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK = "https://tiles.openfreemap.org/styles/dark"
private const val ROUTE = "pulse-route"
private const val HERE = "pulse-here"

/** The route. [follow]: keep the newest point in view while recording. */
@Composable
fun RunMap(route: List<List<GeoPoint>>, modifier: Modifier = Modifier, follow: Boolean = false) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val description = if (follow) "Map of where you are" else "Map of the route"
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer).semantics { contentDescription = description }) {
        // Changing light and dark builds the map again with the other style.
        key(dark) { StreetMap(route, if (dark) DARK else LIGHT, follow) }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.StreetMap(route: List<List<GeoPoint>>, styleUrl: String, follow: Boolean) {
    val context = LocalContext.current
    val view = remember {
        MapLibre.getInstance(context.applicationContext)
        // A texture view can be clipped to round corners and scrolls with the page.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true))
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var started = false
        var resumed = false
        var alive = true
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        view.onCreate(null)
        view.addOnDidFailLoadingMapListener { if (alive) style = null }
        view.getMapAsync { m ->
            if (!alive) return@getMapAsync
            // The page scrolls; a finger on the map must not catch it.
            m.uiSettings.setAllGesturesEnabled(false)
            m.uiSettings.isLogoEnabled = false
            // The "i" button with the full credits.
            m.uiSettings.attributionGravity = Gravity.TOP or Gravity.END
            map = m
            m.setStyle(Style.Builder().fromUri(styleUrl)) { loaded -> if (alive) style = loaded }
        }
        lifecycle.addObserver(observer)
        onDispose {
            alive = false
            lifecycle.removeObserver(observer)
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }

    AndroidView(factory = { view })

    val loaded = style
    if (loaded == null) {
        // Loading, offline, or the service is down: the shape of the route on its own.
        RouteSketch(route, Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainer))
    } else {
        Text(
            "OpenFreeMap © OpenMapTiles · Data from OpenStreetMap",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)).padding(horizontal = 6.dp),
        )
    }

    val points = route.sumOf { it.size }
    LaunchedEffect(loaded, points) {
        val m = map ?: return@LaunchedEffect
        val s = loaded?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        draw(s, route)
        frame(m, route, follow, view)
    }
}

private fun draw(style: Style, route: List<List<GeoPoint>>) {
    val lines = FeatureCollection.fromFeatures(
        route.filter { it.size > 1 }.map { part -> Feature.fromGeometry(LineString.fromLngLats(part.map { Point.fromLngLat(it.lon, it.lat) })) },
    )
    val last = route.lastOrNull { it.isNotEmpty() }?.last()
    val here = FeatureCollection.fromFeatures(listOfNotNull(last?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) }))
    val oldLines = style.getSourceAs<GeoJsonSource>(ROUTE)
    if (oldLines != null) {
        oldLines.setGeoJson(lines)
        style.getSourceAs<GeoJsonSource>(HERE)?.setGeoJson(here)
        return
    }
    style.addSource(GeoJsonSource(ROUTE, lines))
    style.addLayer(
        LineLayer(ROUTE, ROUTE).withProperties(
            PropertyFactory.lineColor("#14B87A"), PropertyFactory.lineWidth(5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    style.addSource(GeoJsonSource(HERE, here))
    style.addLayer(
        CircleLayer(HERE, HERE).withProperties(
            PropertyFactory.circleColor("#14B87A"), PropertyFactory.circleRadius(7f),
            PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(3f),
        ),
    )
}

private fun frame(map: MapLibreMap, route: List<List<GeoPoint>>, follow: Boolean, view: MapView) {
    val all = route.flatten()
    val last = all.lastOrNull() ?: return
    val spread = all.any { kotlin.math.abs(it.lat - last.lat) > 0.0005 || kotlin.math.abs(it.lon - last.lon) > 0.0005 }
    if (follow || !spread || view.width == 0 || view.height == 0) {
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(last.lat, last.lon), 15.5))
    } else {
        val bounds = LatLngBounds.Builder().apply { all.forEach { include(LatLng(it.lat, it.lon)) } }.build()
        val edge = (minOf(view.width, view.height) * 0.12).toInt()
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, edge))
    }
}
