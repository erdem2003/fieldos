package com.fieldos.feature.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun OpsMap(
    markers: List<MapMarker>,
    selected: String?,
    focusTick: Int,
    legend: List<LegendItem>,
    onSelect: (String?) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier,
) = MapUnavailable(modifier)
