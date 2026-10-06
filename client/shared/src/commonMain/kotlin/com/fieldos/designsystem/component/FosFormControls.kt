package com.fieldos.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme

/**
 * Figma: Form Controls / Text Field. The label always sits above the field; the placeholder is
 * never used as a label. [error] replaces the helper text and switches the field to the error style.
 */
@Composable
fun FosTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    helper: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    isPassword: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val c = FosTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(FosTheme.radius.md)
    val (borderColor, borderWidth) = when {
        error != null -> c.borderDanger to FosTheme.stroke.strong
        focused -> c.borderFocus to FosTheme.stroke.strong
        else -> c.borderInput to FosTheme.stroke.default
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Text(label, style = FosTheme.typography.bodySmall, color = if (enabled) c.textSecondary else c.textDisabled)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            interactionSource = interaction,
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = if (isPassword) keyboardOptions.copy(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else keyboardOptions,
            keyboardActions = keyboardActions,
            textStyle = FosTheme.typography.body.copy(color = if (enabled) c.textPrimary else c.textDisabled),
            cursorBrush = SolidColor(c.borderFocus),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .background(if (enabled) c.bgSurface else c.bgDisabled, shape)
                        .border(borderWidth, if (enabled) borderColor else c.borderDefault, shape)
                        .padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s12),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) Text(placeholder, style = FosTheme.typography.body, color = c.textTertiary)
                    inner()
                }
            },
        )
        val message = error ?: helper
        if (message != null) Text(message, style = FosTheme.typography.caption, color = if (error != null) c.textDanger else c.textTertiary)
    }
}

/** Figma: Form Controls / Search Field. */
@Composable
fun FosSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, shortcut: String? = "Ctrl K") {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(FosTheme.radius.md)
    Row(
        modifier.background(c.bgCanvas, shape).border(FosTheme.stroke.default, c.borderInput, shape).padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FosIcon(FosIcons.Search, tint = c.iconMuted, size = 16.dp)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = FosTheme.typography.bodySmall.copy(color = c.textPrimary),
            cursorBrush = SolidColor(c.borderFocus),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box { if (value.isEmpty()) Text(placeholder, style = FosTheme.typography.bodySmall, color = c.textTertiary, maxLines = 1); inner() }
            },
        )
        if (shortcut != null) {
            Text(
                shortcut,
                style = FosTheme.typography.monoSmall,
                color = c.textTertiary,
                modifier = Modifier.background(c.bgSurface, RoundedCornerShape(FosTheme.radius.sm))
                    .border(FosTheme.stroke.default, c.borderDefault, RoundedCornerShape(FosTheme.radius.sm))
                    .padding(horizontal = FosTheme.space.s4),
            )
        }
    }
}

enum class FosCheckboxSize { Large, Small }

/**
 * Figma: Form Controls / Checkbox. Large is the field checklist variant: the whole 56dp row is the
 * touch target.
 */
@Composable
fun FosCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    size: FosCheckboxSize = FosCheckboxSize.Small,
    enabled: Boolean = true,
) {
    val c = FosTheme.colors
    val large = size == FosCheckboxSize.Large
    val box = if (large) 28.dp else 18.dp
    val shape = RoundedCornerShape(if (large) FosTheme.radius.lg else FosTheme.radius.sm)
    Row(
        modifier
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .defaultMinSize(minHeight = if (large) 56.dp else 32.dp),
        horizontalArrangement = Arrangement.spacedBy(if (large) FosTheme.space.s12 else FosTheme.space.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(box)
                .background(if (checked) c.bgBrand else if (enabled) c.bgSurface else c.bgDisabled, shape)
                .then(if (!checked) Modifier.border(FosTheme.stroke.strong, if (enabled) c.borderInput else c.borderDefault, shape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) FosIcon(FosIcons.Check, tint = c.iconOnBrand, size = box * 0.65f)
        }
        Text(label, style = if (large) FosTheme.typography.bodyLarge else FosTheme.typography.body, color = if (enabled) c.textPrimary else c.textDisabled)
    }
}

/** Figma: Form Controls / Segmented Control. */
@Composable
fun <T> FosSegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    /** Segments share the full width equally (e.g. a two-way choice in a form). */
    fill: Boolean = false,
) {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(FosTheme.radius.md)
    Row(
        modifier.background(c.bgSurface, shape).border(FosTheme.stroke.default, c.borderDefault, shape).padding(FosTheme.space.s2),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s2),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Text(
                label(option),
                style = FosTheme.typography.bodySmall.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal),
                color = if (isSelected) c.textBrand else c.textSecondary,
                textAlign = if (fill) TextAlign.Center else null,
                modifier = (if (fill) Modifier.weight(1f) else Modifier)
                    .background(if (isSelected) c.bgBrandSubtle else c.bgSurface, RoundedCornerShape(FosTheme.radius.sm))
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(option) })
                    .padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s4),
            )
        }
    }
}

/** Figma: Form Controls / Toggle. */
@Composable
fun FosToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = FosTheme.colors
    Box(
        modifier
            .size(width = 36.dp, height = 20.dp)
            .background(if (checked) c.bgBrand else c.trackDefault, RoundedCornerShape(10.dp))
            .then(if (!checked) Modifier.border(FosTheme.stroke.default, c.borderInput, RoundedCornerShape(10.dp)) else Modifier)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(16.dp).background(c.bgSurface, RoundedCornerShape(8.dp)))
    }
}
