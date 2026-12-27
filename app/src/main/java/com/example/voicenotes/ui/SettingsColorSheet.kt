package com.example.voicenotes.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.voicenotes.R
import com.example.voicenotes.data.AppColor
import com.example.voicenotes.data.AppColorPreference
import com.example.voicenotes.ui.theme.BrandAccentSeedColor
import java.util.Locale

@get:StringRes
internal val AppColor.labelRes: Int
    get() = when (this) {
        AppColor.DEFAULT -> R.string.settings_accent_default
        AppColor.RED -> R.string.settings_accent_red
        AppColor.GOLD -> R.string.settings_accent_gold
        AppColor.GREEN -> R.string.settings_accent_green
        AppColor.TEAL -> R.string.settings_accent_teal
        AppColor.BLUE -> R.string.settings_accent_blue
        AppColor.VIOLET -> R.string.settings_accent_violet
        AppColor.GRAY -> R.string.settings_accent_gray
        AppColor.MONOCHROME -> R.string.settings_accent_monochrome
        AppColor.CUSTOM -> R.string.settings_accent_custom
    }

private val appColorGridOrder =
    AppColor.entries.filter { it != AppColor.CUSTOM && it != AppColor.MONOCHROME } +
        listOf(AppColor.MONOCHROME, AppColor.CUSTOM)

private val appColorHexPattern = Regex("#[0-9A-Fa-f]{6}")

internal fun parseHexColorArgb(raw: String): Int? {
    val normalized = raw.trim()
    return if (appColorHexPattern.matches(normalized)) {
        normalized.substring(1).toInt(16) or 0xFF000000.toInt()
    } else {
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsColorSheet(
    preference: AppColorPreference,
    supportsSystemColor: Boolean,
    onUseSystem: (Boolean) -> Unit,
    onSelectColor: (AppColor, Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editCustom by rememberSaveable { mutableStateOf(false) }
    val systemOn = preference.useSystem && supportsSystemColor
    val canChoose = !systemOn
    val manual = preference.manual.takeUnless { systemOn }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_accent_color),
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            ListItem(
                modifier = Modifier.toggleable(
                    value = systemOn,
                    enabled = supportsSystemColor,
                    role = Role.Switch,
                    onValueChange = onUseSystem
                ),
                headlineContent = { Text(stringResource(R.string.settings_accent_use_system)) },
                supportingContent = if (supportsSystemColor) null else ({
                    Text(stringResource(R.string.settings_accent_system_unavailable))
                }),
                leadingContent = { Icon(Icons.Outlined.Devices, null) },
                trailingContent = {
                    Switch(checked = systemOn, onCheckedChange = null, enabled = supportsSystemColor)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .selectableGroup(),
                maxItemsInEachRow = 5,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                appColorGridOrder.forEach { option ->
                    val name = if (option == AppColor.CUSTOM) {
                        stringResource(R.string.details_custom_color_description, String.format(Locale.ROOT, "#%06X", preference.customArgb and 0xFFFFFF))
                    } else stringResource(option.labelRes)
                    val selected = option == manual
                    val isCustom = option == AppColor.CUSTOM
                    val click = {
                        if (isCustom) editCustom = true else onSelectColor(option, null)
                    }
                    val interaction = if (isCustom) {
                        val selectedLabel = stringResource(R.string.settings_accent_selected)
                        Modifier
                            .clickable(enabled = canChoose, role = Role.Button, onClick = click)
                            .semantics { if (selected) stateDescription = selectedLabel }
                    } else {
                        Modifier.selectable(
                            selected = selected,
                            enabled = canChoose,
                            role = Role.RadioButton,
                            onClick = click
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .then(interaction)
                            .semantics { contentDescription = name }
                            .alpha(if (systemOn) 0.6f else 1f),
                        contentAlignment = Alignment.Center
                    ) {
                        when (option) {
                            AppColor.MONOCHROME -> MonochromeSwatch(Modifier.size(36.dp))
                            AppColor.CUSTOM -> {
                                AppColorSwatch(
                                    color = if (selected) cs.primary else cs.surfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(if (selected) 24.dp else 36.dp)
                                        .background(cs.surfaceVariant, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Colorize,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = cs.onSurfaceVariant
                                    )
                                }
                            }
                            else -> AppColorSwatch(
                                color = option.argb?.let(::Color) ?: BrandAccentSeedColor,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        if (selected && !isCustom) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .background(cs.surface, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = cs.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (editCustom && !systemOn) {
        CustomAppColorDialog(
            initial = preference.customArgb,
            onApply = { argb ->
                onSelectColor(AppColor.CUSTOM, argb)
                editCustom = false
            },
            onDismiss = { editCustom = false }
        )
    }
}

@Composable
private fun CustomAppColorDialog(
    initial: Int,
    onApply: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var value by rememberSaveable(initial) {
        mutableStateOf(String.format(Locale.ROOT, "#%06X", initial and 0xFFFFFF))
    }
    val normalized = value.trim()
    val parsedColor = parseHexColorArgb(normalized)
    val invalid = parsedColor == null
    val errorMessage = stringResource(R.string.settings_accent_hex_error)
    val apply: () -> Unit = { if (parsedColor != null) onApply(parsedColor) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_accent_custom)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth().semantics { if (invalid) error(errorMessage) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                label = { Text(stringResource(R.string.settings_accent_hex)) },
                isError = invalid,
                supportingText = if (invalid) ({ Text(errorMessage) }) else null,
                leadingIcon = {
                    if (parsedColor != null) {
                        AppColorSwatch(Color(parsedColor), Modifier.size(22.dp))
                    } else {
                        Icon(Icons.Outlined.Colorize, null, Modifier.size(20.dp))
                    }
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { apply() })
            )
        },
        confirmButton = {
            TextButton(onClick = apply, enabled = parsedColor != null) {
                Text(stringResource(R.string.settings_accent_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = cs.surfaceContainerHigh
    )
}

@Composable
internal fun AppColorSwatch(color: Color, modifier: Modifier) {
    Box(
        modifier
            .background(color, CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
    )
}

@Composable
internal fun MonochromeSwatch(modifier: Modifier) {
    Canvas(
        modifier
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
    ) {
        val halfWidth = size.width / 2f
        val half = Size(halfWidth, size.height)
        drawRect(Color.Black, size = half)
        drawRect(Color.White, topLeft = Offset(halfWidth, 0f), size = half)
    }
}
