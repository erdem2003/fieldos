@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.fieldos.feature.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.HtmlElementView
import kotlinx.browser.document
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.w3c.dom.HTMLDivElement
import org.w3c.dom.HTMLElement

// Implemented in webApp/src/webMain/resources/fieldos-map.js on top of MapLibre GL JS.
@JsFun("(el, onSelect, onOpen) => window.fosMap.init(el, onSelect, onOpen)")
private external fun fosMapInit(el: HTMLElement, onSelect: (String) -> Unit, onOpen: (String) -> Unit)

@JsFun("(el, markers) => window.fosMap.setMarkers(el, markers)")
private external fun fosMapSetMarkers(el: HTMLElement, markersJson: String)

@JsFun("(el, key, fly) => window.fosMap.select(el, key, fly)")
private external fun fosMapSelect(el: HTMLElement, key: String, fly: Boolean)

@JsFun("(el, legend) => window.fosMap.setLegend(el, legend)")
private external fun fosMapSetLegend(el: HTMLElement, legendJson: String)

@JsFun("(el) => window.fosMap.destroy(el)")
private external fun fosMapDestroy(el: HTMLElement)

@Serializable
private data class MarkerJs(
    val key: String, val kind: String, val lat: Double, val lng: Double, val color: String,
    val label: String, val faded: Boolean, val popup: String,
)

@Serializable
private data class LegendJs(val color: String, val label: String, val square: Boolean)

private val json = Json { encodeDefaults = true }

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
    val select by rememberUpdatedState(onSelect)
    val open by rememberUpdatedState(onOpen)
    val element = remember {
        (document.createElement("div") as HTMLDivElement).apply {
            style.width = "100%"
            style.height = "100%"
            // Opaque while tiles load; otherwise the previous screen shows through the empty element.
            style.background = "#F2F1EE"
            fosMapInit(this, { key -> select(key.ifEmpty { null }) }, { key -> open(key) })
        }
    }
    HtmlElementView(factory = { element }, modifier = modifier, onRelease = { fosMapDestroy(it) })

    val markersJson = remember(markers) {
        json.encodeToString(markers.map { MarkerJs(it.key, it.kind.name, it.lat, it.lng, it.color, it.label, it.faded, it.popupHtml) })
    }
    LaunchedEffect(markersJson) { fosMapSetMarkers(element, markersJson) }
    LaunchedEffect(legend) { fosMapSetLegend(element, json.encodeToString(legend.map { LegendJs(it.color, it.label, it.square) })) }
    // A list click bumps focusTick: fly there. A map click only changes `selected`: keep the camera.
    LaunchedEffect(focusTick) { if (focusTick > 0) selected?.let { fosMapSelect(element, it, true) } }
    LaunchedEffect(selected) { fosMapSelect(element, selected.orEmpty(), false) }
}

private operator fun <T> androidx.compose.runtime.State<T>.getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): T = value
