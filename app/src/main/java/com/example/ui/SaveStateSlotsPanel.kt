package com.example.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.LauncherRepository
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamGoldContainer
import com.example.ui.theme.GothamMidnight
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SaveStateSlotsPanel(
    slots: List<LauncherRepository.SaveStateSlotInfo>,
    selectedSlot: Int,
    onSelectSlot: (Int) -> Unit,
    onSave: (Int) -> Unit,
    onLoad: (Int) -> Unit,
    onDelete: (Int) -> Unit
) {
    var pendingDeleteSlot by remember { mutableStateOf<Int?>(null) }
    val activeInfo = slots.firstOrNull { it.slot == selectedSlot }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.label_save_slots_title),
            style = MaterialTheme.typography.labelMedium,
            color = GothamGold,
            fontWeight = FontWeight.SemiBold
        )

        // 2x2 grid so thumbnails stay legible on both compact landscape and portrait phones
        val rows = remember(slots) { slots.chunked(2) }
        rows.forEach { rowSlots ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowSlots.forEach { info ->
                    SlotCard(
                        info = info,
                        selected = info.slot == selectedSlot,
                        onClick = { onSelectSlot(info.slot) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (rowSlots.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = { onSave(selectedSlot) },
                border = BorderStroke(1.dp, GothamGoldBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("save_state_button")
            ) {
                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp), tint = GothamGold)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Simpan S$selectedSlot",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = GothamGold
                )
            }
            OutlinedButton(
                onClick = { onLoad(selectedSlot) },
                enabled = activeInfo?.exists == true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("load_state_button")
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Muat S$selectedSlot",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = {
                    if (activeInfo?.exists == true) pendingDeleteSlot = selectedSlot
                },
                enabled = activeInfo?.exists == true,
                modifier = Modifier.testTag("delete_state_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_delete_slot),
                    tint = if (activeInfo?.exists == true) StatusError else GothamTextMuted
                )
            }
        }
    }

    pendingDeleteSlot?.let { slotToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSlot = null },
            containerColor = GothamSurfaceElevated,
            title = {
                Text(
                    text = "Hapus Save State Slot $slotToDelete?",
                    color = GothamGold,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "File save state dan thumbnail pada slot ini akan dihapus permanen.",
                    color = GothamTextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteSlot = null
                        onDelete(slotToDelete)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_delete_slot_button")
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSlot = null }) {
                    Text(stringResource(R.string.action_cancel), color = GothamTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SlotCard(
    info: LauncherRepository.SaveStateSlotInfo,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbBitmap = remember(info.thumbFile.absolutePath, info.lastModifiedMs, info.hasThumb) {
        if (!info.hasThumb) return@remember null
        try {
            BitmapFactory.decodeFile(info.thumbFile.absolutePath)?.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }
    val timeText = remember(info.lastModifiedMs, info.exists) {
        if (!info.exists || info.lastModifiedMs <= 0L) ""
        else SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(info.lastModifiedMs))
    }
    val sizeText = remember(info.sizeBytes, info.exists) {
        if (!info.exists) "Kosong"
        else "%.1f MB".format(Locale.US, info.sizeBytes / (1024f * 1024f))
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) GothamGoldContainer else GothamNavy,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) GothamGold else GothamGoldBorder.copy(alpha = 0.35f)
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("save_slot_${info.slot}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(GothamMidnight)
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap,
                        contentDescription = "Thumbnail Slot ${info.slot}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, GothamMidnight.copy(alpha = 0.65f))
                                )
                            )
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkBorder,
                            contentDescription = null,
                            tint = if (info.exists) StatusSuccess else GothamTextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (info.exists) "Tanpa pratinjau" else "Slot Kosong",
                            style = MaterialTheme.typography.labelSmall,
                            color = GothamTextMuted
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = GothamMidnight.copy(alpha = 0.82f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                ) {
                    Text(
                        text = "S${info.slot}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) GothamGold else GothamTextPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (timeText.isNotEmpty()) timeText else "Siap simpan",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (info.exists) GothamTextPrimary else GothamTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = sizeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (info.exists) StatusSuccess else GothamTextMuted,
                    maxLines = 1
                )
            }
        }
    }
}
