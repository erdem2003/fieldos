package com.fieldos.feature.assets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fieldos.core.assets.Asset
import com.fieldos.core.assets.AssetStatus
import com.fieldos.core.assets.MaintenanceState
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.designsystem.component.FosBadge
import com.fieldos.designsystem.component.FosBadgeTone
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

fun AssetStatus.labelRes(): StringResource = when (this) {
    AssetStatus.Active -> Res.string.asset_status_active
    AssetStatus.Faulty -> Res.string.asset_status_faulty
    AssetStatus.Maintenance -> Res.string.asset_status_maintenance
    AssetStatus.Inactive -> Res.string.asset_status_inactive
}

@Composable
fun AssetStatusBadge(status: AssetStatus) = FosBadge(
    stringResource(status.labelRes()),
    when (status) {
        AssetStatus.Active -> FosBadgeTone.Success
        AssetStatus.Faulty -> FosBadgeTone.Critical
        AssetStatus.Maintenance -> FosBadgeTone.Warning
        AssetStatus.Inactive -> FosBadgeTone.Neutral
    },
)

/** dd.MM.yyyy */
fun LocalDate.display(): String = "${day.toString().padStart(2, '0')}.${(month.ordinal + 1).toString().padStart(2, '0')}.$year"

/** Accepts dd.MM.yyyy (also with / or -) or yyyy-MM-dd; null when blank or invalid. */
fun parseDisplayDate(text: String): LocalDate? {
    val t = text.trim()
    if (t.isEmpty()) return null
    runCatching { return LocalDate.parse(t) }
    val parts = t.split('.', '/', '-').map { it.trim() }
    if (parts.size != 3) return null
    return runCatching { LocalDate(parts[2].toInt(), parts[1].toInt(), parts[0].toInt()) }.getOrNull()
}

@OptIn(ExperimentalTime::class)
fun today(): LocalDate = Clock.System.now().toLocalDateTime(DisplayTimeZone).date

/** "39 gün" / "3 gün kaldı" / "5 gün gecikti" and its color. */
@Composable
fun maintenanceHint(asset: Asset): Pair<String, Color>? {
    val next = asset.nextMaintenanceAt ?: return null
    val days = (next.toEpochDays() - today().toEpochDays()).toInt()
    val c = FosTheme.colors
    return when (asset.maintenance) {
        MaintenanceState.Overdue -> stringResource(Res.string.asset_days_late, -days) to c.textDanger
        MaintenanceState.Due -> (if (days == 0) stringResource(Res.string.asset_due_today) else stringResource(Res.string.asset_days_left, days)) to c.textWarning
        else -> stringResource(Res.string.asset_days, days) to c.textTertiary
    }
}

/** QR code drawn from the platform encoder (web); nothing where none exists. */
@Composable
fun QrImage(text: String, size: Dp = 88.dp, modifier: Modifier = Modifier) {
    val rows = remember(text) { qrModules(text) } ?: return
    val n = rows.size
    Box(modifier.size(size).background(Color.White, RoundedCornerShape(4.dp)).border(1.dp, FosTheme.colors.borderDefault, RoundedCornerShape(4.dp)).padding(6.dp)) {
        Canvas(Modifier.size(size - 12.dp)) {
            val cell = this.size.width / n
            rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, ch ->
                    if (ch == '1') drawRect(Color.Black, Offset(c * cell, r * cell), Size(cell + 0.5f, cell + 0.5f))
                }
            }
        }
    }
}
