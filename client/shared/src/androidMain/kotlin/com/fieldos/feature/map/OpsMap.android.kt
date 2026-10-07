package com.fieldos.feature.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

// Same free OpenStreetMap style as the web map (no API key, no usage fee).
private const val STYLE = "https://tiles.openfreemap.org/styles/positron"
private const val SOURCE = "fos-markers"
private const val LAYER = "fos-markers"
private const val HALO = "fos-markers-halo"

/** MapLibre Native (Figma: Mobile · Harita). Popups are drawn by the screen, so only keys are reported. */
@Composable
actual fun OpsMap(
    markers: List<MapMarker>,
    selected: String?,
    focusTick: Int,
    legend: List<LegendItem>,
    onSelect: (String?) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val select by rememberUpdatedState(onSelect)
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    LaunchedEffect(Unit) {
        mapView.getMapAsync { m ->
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isAttributionEnabled = true
            m.cameraPosition = org.maplibre.android.camera.CameraPosition.Builder().target(LatLng(40.99, 29.03)).zoom(11.0).build()
            m.setStyle(Style.Builder().fromUri(STYLE)) { s ->
                s.addSource(GeoJsonSource(SOURCE))
                s.addLayer(
                    CircleLayer(HALO, SOURCE).withProperties(
                        PropertyFactory.circleRadius(18f),
                        PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                        PropertyFactory.circleOpacity(0.25f),
                    ).withFilter(Expression.eq(Expression.get("selected"), true)),
                )
                s.addLayer(
                    CircleLayer(LAYER, SOURCE).withProperties(
                        PropertyFactory.circleRadius(Expression.switchCase(Expression.eq(Expression.get("selected"), true), Expression.literal(10f), Expression.literal(7f))),
                        PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                        PropertyFactory.circleOpacity(Expression.switchCase(Expression.eq(Expression.get("faded"), true), Expression.literal(0.45f), Expression.literal(1f))),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2f),
                    ),
                )
                // Own position, only with the location permission (asked on the location sharing flow).
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching {
                        m.locationComponent.activateLocationComponent(LocationComponentActivationOptions.builder(context, s).build())
                        @Suppress("MissingPermission")
                        m.locationComponent.isLocationComponentEnabled = true
                        m.locationComponent.renderMode = RenderMode.NORMAL
                    }
                }
                m.addOnMapClickListener { point ->
                    val hit = m.queryRenderedFeatures(m.projection.toScreenLocation(point), LAYER, HALO).firstOrNull()
                    select(hit?.getStringProperty("key"))
                    true
                }
                map = m
                style = s
            }
        }
    }

    LaunchedEffect(markers, selected, style) {
        val s = style ?: return@LaunchedEffect
        val features = markers.map { mk ->
            Feature.fromGeometry(Point.fromLngLat(mk.lng, mk.lat)).apply {
                addStringProperty("key", mk.key)
                addStringProperty("color", mk.color)
                addBooleanProperty("selected", mk.key == selected)
                addBooleanProperty("faded", mk.faded)
            }
        }
        (s.getSource(SOURCE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    // Frame the jobs when they first arrive and whenever the screen asks (focusTick).
    LaunchedEffect(focusTick, style, markers.isNotEmpty()) {
        val m = map ?: return@LaunchedEffect
        if (markers.isEmpty()) return@LaunchedEffect
        val target = markers.firstOrNull { it.key == selected }
        if (target != null && focusTick > 0) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.lat, target.lng), 14.0))
        } else if (markers.size == 1) {
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(markers[0].lat, markers[0].lng), 13.0))
        } else {
            val bounds = LatLngBounds.Builder().apply { markers.forEach { include(LatLng(it.lat, it.lng)) } }.build()
            m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 120))
        }
    }

    AndroidView({ mapView }, modifier)
}
