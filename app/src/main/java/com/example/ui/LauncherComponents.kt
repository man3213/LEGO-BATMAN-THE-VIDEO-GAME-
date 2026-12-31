package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.DeviceHardwareProfile
import com.example.data.EngineStatus
import com.example.data.GamepadLiveState
import com.example.data.GpuFamily
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamOutline
import com.example.ui.theme.GothamSurface
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun GothamCard(
    modifier: Modifier = Modifier,
    borderColor: Color = GothamOutline.copy(alpha = 0.65f),
    backgroundColor: Color = GothamSurface.copy(alpha = 0.88f),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            content = content
        )
    }
}

@Composable
fun StatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun SettingSectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    GothamCard {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = GothamGold
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = GothamTextMuted
            )
        }
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = GothamTextPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = GothamTextMuted
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
            colors = SwitchDefaults.colors(
                checkedThumbColor = GothamNavy,
                checkedTrackColor = GothamGold
            )
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EngineStatusBanner(status: EngineStatus) {
    val isReady = status.isPlayable
    val isHleWithoutBios = isReady && status.usesHleFallback && !status.biosReady
    val accent = when {
        !isReady -> StatusWarning
        isHleWithoutBios -> StatusWarning
        else -> StatusSuccess
    }
    GothamCard(
        borderColor = accent.copy(alpha = 0.45f),
        backgroundColor = if (isReady && !isHleWithoutBios) GothamSurface.copy(alpha = 0.85f) else GothamSurfaceElevated.copy(alpha = 0.90f)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = when {
                    !isReady -> Icons.Rounded.Info
                    isHleWithoutBios -> Icons.Rounded.Warning
                    else -> Icons.Rounded.CheckCircle
                },
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isReady) "Engine PS2 ARM64 Siap (${status.coreFileName})" else "Mode Preview Launcher PS2 — Siap Push GitHub",
                    style = MaterialTheme.typography.titleSmall,
                    color = accent
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isReady) {
                        if (isHleWithoutBios) {
                            "Core cadangan PLAY! HLE aktif tanpa BIOS PS2 — warna & FPS LEGO Batman jauh lebih akurat di PCEE2 setelah impor BIOS PS2 asli (.bin 4 MB)."
                        } else {
                            "Bridge native & ${status.coreFileName} (%.1f MB) aktif • ${status.vulkanVersionLabel} • GLES %s • Audio 48kHz".format(
                                status.coreSizeMb,
                                status.glesVersion
                            )
                        }
                    } else {
                        "UI landscape, impor LEGO Batman PS2, BIOS PS2, patch .pnach, koreksi warna & gamepad aktif. Push repo ke GitHub agar Actions merakit core PS2 ARM64 + Vulkan bridge ke APK."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isHleWithoutBios) StatusWarning else GothamTextSecondary
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(
                        label = if (status.bridgeLoaded) "Bridge OK" else "Bridge: CI Build",
                        color = if (status.bridgeLoaded) StatusSuccess else StatusWarning
                    )
                    StatusPill(
                        label = if (status.corePresent) "Core PS2 OK" else "Core: CI Download",
                        color = if (status.corePresent) StatusSuccess else StatusInfo
                    )
                    StatusPill(
                        label = if (status.supportsVulkan) "Vulkan OK" else "GLES Only",
                        color = if (status.supportsVulkan) StatusSuccess else StatusInfo
                    )
                    StatusPill(
                        label = if (status.biosReady) "BIOS OK" else "Wajib BIOS (PCEE2)",
                        color = if (status.biosReady) StatusSuccess else StatusWarning
                    )
                    StatusPill(
                        label = if (status.assetsReady) "GameDB OK" else "Assets: CI Bundle",
                        color = if (status.assetsReady) StatusSuccess else StatusInfo
                    )
                    StatusPill(
                        label = "Cache %.1f MB".format(status.shaderCacheMb),
                        color = StatusInfo
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveGamepadTesterCard(liveState: GamepadLiveState) {
    GothamCard(borderColor = GothamGoldBorder) {
        Text(
            text = "Live Gamepad Tester",
            style = MaterialTheme.typography.titleSmall,
            color = GothamGold
        )
        Text(
            text = "Tekan tombol atau gerakkan analog di controller Bluetooth untuk menguji input real-time.",
            style = MaterialTheme.typography.bodySmall,
            color = GothamTextMuted
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Analog Stick Visualizer
            Box(
                modifier = Modifier.size(88.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(88.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension / 2f - 4f
                    drawCircle(color = GothamNavy, radius = r, center = c)
                    drawCircle(color = GothamOutline, radius = r, center = c, style = Stroke(width = 3f))
                    drawLine(
                        color = GothamOutline.copy(alpha = 0.5f),
                        start = Offset(c.x - r, c.y),
                        end = Offset(c.x + r, c.y),
                        strokeWidth = 2f
                    )
                    drawLine(
                        color = GothamOutline.copy(alpha = 0.5f),
                        start = Offset(c.x, c.y - r),
                        end = Offset(c.x, c.y + r),
                        strokeWidth = 2f
                    )
                    val dot = Offset(
                        c.x + liveState.analogX.coerceIn(-1f, 1f) * (r - 12f),
                        c.y + liveState.analogY.coerceIn(-1f, 1f) * (r - 12f)
                    )
                    drawCircle(color = GothamGold, radius = 10f, center = dot)
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Analog Kiri: X=%.2f  Y=%.2f".format(liveState.analogX, liveState.analogY),
                    style = MaterialTheme.typography.labelSmall,
                    color = GothamTextSecondary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Analog Kanan: X=%.2f  Y=%.2f".format(liveState.analogRx, liveState.analogRy),
                    style = MaterialTheme.typography.labelSmall,
                    color = GothamTextSecondary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "D-Pad Hat: X=%.1f  Y=%.1f".format(liveState.hatX, liveState.hatY),
                    style = MaterialTheme.typography.labelSmall,
                    color = GothamTextSecondary
                )
                Spacer(Modifier.height(8.dp))
                if (liveState.pressedButtons.isEmpty()) {
                    Text(
                        text = "Menunggu tekanan tombol...",
                        style = MaterialTheme.typography.bodySmall,
                        color = GothamTextMuted
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        liveState.pressedButtons.forEach { btn ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GothamGold)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = btn,
                                    color = GothamNavy,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GpuDriverInfoCard(profile: DeviceHardwareProfile) {
    val vkNote = if (profile.supportsVulkan11) {
        "${profile.vulkanVersionLabel} siap (zero-copy)."
    } else {
        "${profile.vulkanVersionLabel} — menggunakan OpenGL ES ${profile.glesVersion}."
    }
    val (accent, icon, message) = when (profile.gpuFamily) {
        GpuFamily.ADRENO -> Triple(
            StatusSuccess,
            Icons.Rounded.CheckCircle,
            "GPU ${profile.gpuName} (${profile.gpuFamily.displayLabel}) • $vkNote Driver sistem stabil dan perangkat Adreno juga mendukung custom driver Turnip (.zip/.adpkg)."
        )
        GpuFamily.MALI -> Triple(
            StatusWarning,
            Icons.Rounded.Warning,
            "GPU ${profile.gpuName} (${profile.gpuFamily.displayLabel}) • $vkNote Gunakan 'System GPU Driver (Default)' agar Vulkan & OpenGL ES ${profile.glesVersion} stabil. Driver Turnip hanya untuk Snapdragon Adreno."
        )
        else -> Triple(
            StatusInfo,
            Icons.Rounded.Info,
            "GPU ${profile.gpuName} • $vkNote Gunakan 'System GPU Driver (Default)' agar Vulkan & OpenGL ES ${profile.glesVersion} berjalan optimal."
        )
    }
    GothamCard(
        borderColor = accent.copy(alpha = 0.5f),
        backgroundColor = GothamSurfaceElevated.copy(alpha = 0.90f)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = GothamTextSecondary
            )
        }
    }
}

@Composable
fun GameInitialCircle(label: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(GothamGold)
    ) {
        Text(text = label, fontSize = 8.sp, color = GothamNavy, fontWeight = FontWeight.Bold)
    }
}
