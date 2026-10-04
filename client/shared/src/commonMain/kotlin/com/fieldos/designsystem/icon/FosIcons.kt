package com.fieldos.designsystem.icon

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** The 42 stroke icons of the design system (Figma page "Icons"), generated as vector drawables. */
object FosIcons {
    val Home = Res.drawable.ic_home
    val List = Res.drawable.ic_list
    val Map = Res.drawable.ic_map
    val User = Res.drawable.ic_user
    val Users = Res.drawable.ic_users
    val Bell = Res.drawable.ic_bell
    val BellOff = Res.drawable.ic_bell_off
    val Search = Res.drawable.ic_search
    val Scan = Res.drawable.ic_scan
    val Plus = Res.drawable.ic_plus
    val Minus = Res.drawable.ic_minus
    val ChevronRight = Res.drawable.ic_chevron_right
    val ChevronLeft = Res.drawable.ic_chevron_left
    val ChevronDown = Res.drawable.ic_chevron_down
    val ArrowRight = Res.drawable.ic_arrow_right
    val Close = Res.drawable.ic_x
    val Clock = Res.drawable.ic_clock
    val Alert = Res.drawable.ic_alert
    val Check = Res.drawable.ic_check
    val CheckDouble = Res.drawable.ic_check_double
    val Navigation = Res.drawable.ic_navigation
    val Filter = Res.drawable.ic_filter
    val Layers = Res.drawable.ic_layers
    val Settings = Res.drawable.ic_settings
    val Box = Res.drawable.ic_box
    val Truck = Res.drawable.ic_truck
    val Sparkle = Res.drawable.ic_sparkle
    val Chart = Res.drawable.ic_chart
    val Sync = Res.drawable.ic_sync
    val Phone = Res.drawable.ic_phone
    val Camera = Res.drawable.ic_camera
    val Pin = Res.drawable.ic_pin
    val Doc = Res.drawable.ic_doc
    val Dots = Res.drawable.ic_dots
    val Grid = Res.drawable.ic_grid
    val Inbox = Res.drawable.ic_inbox
    val Message = Res.drawable.ic_message
    val Send = Res.drawable.ic_send
    val Paperclip = Res.drawable.ic_paperclip
    val WifiOff = Res.drawable.ic_wifi_off
    val Checklist = Res.drawable.ic_checklist
    val Calendar = Res.drawable.ic_calendar
}

/**
 * Renders a design-system icon. Decorative by default; pass [contentDescription] when the icon is
 * the only label of an interactive element.
 */
@Composable
fun FosIcon(
    icon: DrawableResource,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    contentDescription: String? = null,
) {
    Image(
        painter = painterResource(icon),
        contentDescription = contentDescription,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size),
    )
}
