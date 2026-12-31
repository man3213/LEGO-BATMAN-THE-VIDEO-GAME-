package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ColorPreset
import com.example.data.GraphicsSettings
import com.example.data.PnachPatchEntry
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamGoldContainer
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamOutline
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess

@Composable
fun PnachPatchManagerCard(
    patches: List<PnachPatchEntry>,
    onImportPatch: () -> Unit,
    onTogglePatch: (PnachPatchEntry, Boolean) -> Unit,
    onDeletePatchRequest: (PnachPatchEntry) -> Unit
) {
    GothamCard(borderColor = if (patches.any { it.enabled }) StatusInfo.copy(alpha = 0.5f) else GothamOutline) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Extension,
                    contentDescription = null,
                    tint = GothamGold,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Manajer Patch .pnach Per-Region",
                        style = MaterialTheme.typography.titleSmall,
                        color = GothamGold
                    )
                    Text(
                        text = "Widescreen, no-interlacing & perbaikan visual per CRC/Serial (system/pcsx2/patches/).",
                        style = MaterialTheme.typography.bodySmall,
                        color = GothamTextMuted
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(
                label = "${patches.count { it.enabled }}/${patches.size} Aktif",
                color = if (patches.any { it.enabled }) StatusSuccess else StatusInfo
            )
        }

        if (patches.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                patches.forEach { entry ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("patch_item_${entry.fileName}"),
                        shape = RoundedCornerShape(10.dp),
                        color = if (entry.enabled) GothamGoldContainer.copy(alpha = 0.45f) else GothamSurfaceElevated.copy(alpha = 0.8f),
                        border = BorderStroke(1.dp, if (entry.enabled) GothamGoldBorder else GothamOutline.copy(alpha = 0.6f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.displayTitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = GothamTextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${entry.serialHint} • ${entry.lineCount} patch • ${entry.sizeBytes / 1024L} KB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = GothamTextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = entry.enabled,
                                onCheckedChange = { onTogglePatch(entry, it) },
                                modifier = Modifier.testTag("toggle_patch_${entry.fileName}"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = GothamNavy,
                                    checkedTrackColor = GothamGold
                                )
                            )
                            IconButton(
                                onClick = { onDeletePatchRequest(entry) },
                                modifier = Modifier.testTag("delete_patch_${entry.fileName}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = StatusError,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onImportPatch,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, GothamGoldBorder),
            modifier = Modifier
                .height(48.dp)
                .testTag("import_patch_button")
        ) {
            Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = GothamGold, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_import_patch), color = GothamGold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorCorrectionCard(
    settings: GraphicsSettings,
    chipColors: SelectableChipColors,
    onSave: (GraphicsSettings) -> Unit,
    onApplyPreset: (ColorPreset) -> Unit,
    onResetColor: () -> Unit
) {
    GothamCard(borderColor = GothamGoldBorder.copy(alpha = 0.7f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Rounded.Palette,
                    contentDescription = null,
                    tint = GothamGold,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Koreksi Warna, Gamma & Rentang TV",
                        style = MaterialTheme.typography.titleSmall,
                        color = GothamGold
                    )
                    Text(
                        text = "Berjalan di GPU (Vulkan shader / GLES 3.2) untuk mencegah warna gelap, pudar, atau R/B tertukar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GothamTextMuted
                    )
                }
            }
            TextButton(
                onClick = onResetColor,
                modifier = Modifier.testTag("reset_color_button")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = GothamGold, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Reset", color = GothamGold)
            }
        }

        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                ColorPreset.PS2_STANDARD,
                ColorPreset.VIVID_AMOLED,
                ColorPreset.BRIGHT_GOTHAM
            ).forEach { preset ->
                FilterChip(
                    selected = settings.colorPreset == preset,
                    onClick = { onApplyPreset(preset) },
                    label = { Text(preset.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("color_preset_${preset.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        ColorSliderRow(
            label = "Kecerahan (Brightness)",
            valueText = "%+.0f%%".format(settings.brightness * 100f),
            value = settings.brightness,
            range = -0.25f..0.25f,
            onValueChange = { onSave(settings.copy(brightness = it, colorPreset = ColorPreset.CUSTOM)) },
            testTag = "color_brightness_slider"
        )
        ColorSliderRow(
            label = "Kontras (Contrast)",
            valueText = "%.2fx".format(settings.contrast),
            value = settings.contrast,
            range = 0.70f..1.40f,
            onValueChange = { onSave(settings.copy(contrast = it, colorPreset = ColorPreset.CUSTOM)) },
            testTag = "color_contrast_slider"
        )
        ColorSliderRow(
            label = "Gamma",
            valueText = "%.2f".format(settings.gamma),
            value = settings.gamma,
            range = 0.70f..1.60f,
            onValueChange = { onSave(settings.copy(gamma = it, colorPreset = ColorPreset.CUSTOM)) },
            testTag = "color_gamma_slider"
        )
        ColorSliderRow(
            label = "Saturasi (Saturation)",
            valueText = "%.2fx".format(settings.saturation),
            value = settings.saturation,
            range = 0.50f..1.60f,
            onValueChange = { onSave(settings.copy(saturation = it, colorPreset = ColorPreset.CUSTOM)) },
            testTag = "color_saturation_slider"
        )

        Spacer(Modifier.height(4.dp))
        SettingSwitchRow(
            title = "Ekspansi Rentang TV → Full (16–235 → 0–255)",
            subtitle = "Bikin area hitam lebih pekat & detail terang lebih jelas jika gambar terlihat abu-abu pudar.",
            checked = settings.expandTvRange,
            onCheckedChange = { onSave(settings.copy(expandTvRange = it, colorPreset = ColorPreset.CUSTOM)) },
            testTag = "switch_expand_tv_range"
        )
        SettingSwitchRow(
            title = "Tukar Kanal Merah / Biru (Swap R/B)",
            subtitle = "Aktifkan hanya jika warna terlihat kebiruan/oranye terbalik di driver GPU tertentu.",
            checked = settings.swapRedBlue,
            onCheckedChange = { onSave(settings.copy(swapRedBlue = it)) },
            testTag = "switch_swap_rb"
        )
    }
}

@Composable
private fun ColorSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    testTag: String
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = GothamTextSecondary)
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = GothamGold, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.testTag(testTag),
            colors = SliderDefaults.colors(
                thumbColor = GothamGold,
                activeTrackColor = GothamGold
            )
        )
    }
}
