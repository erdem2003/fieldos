package com.fieldos.feature.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.fieldos.designsystem.component.FosStateBlock
import com.fieldos.designsystem.component.FosStateType
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.map_unavailable_body
import fieldos.shared.generated.resources.map_unavailable_title
import org.jetbrains.compose.resources.stringResource

/** One point on the operations map. Colors are CSS hex strings so the web map can use them directly. */
data class MapMarker(
    /** "wo:<id>" or "m:<uid>"; reported back on click. */
    val key: String,
    val kind: Kind,
    val lat: Double,
    val lng: Double,
    val color: String,
    /** Short text drawn inside member markers (team or person initials). */
    val label: String = "",
    /** Stale or paused positions are drawn faded. */
    val faded: Boolean = false,
    /** Card shown when the marker is selected; already escaped HTML. */
    val popupHtml: String = "",
) {
    enum class Kind { WorkOrder, Member }
}

data class LegendItem(val color: String, val label: String, val square: Boolean = false)

/**
 * Interactive map (MapLibre, OpenStreetMap data). [onSelect] gets a marker key, [onOpen] the key of a
 * popup's action button. Platforms without a map implementation show a short notice instead.
 */
@Composable
expect fun OpsMap(
    markers: List<MapMarker>,
    selected: String?,
    focusTick: Int,
    legend: List<LegendItem>,
    onSelect: (String?) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
)

internal fun String.html(): String =
    replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

/** Shown where the interactive map is not implemented yet (mobile map arrives with the technician map). */
@Composable
internal fun MapUnavailable(modifier: Modifier) {
    Box(modifier.background(FosTheme.colors.bgSunken), contentAlignment = Alignment.Center) {
        FosStateBlock(FosStateType.Empty, stringResource(Res.string.map_unavailable_title), stringResource(Res.string.map_unavailable_body))
    }
}
