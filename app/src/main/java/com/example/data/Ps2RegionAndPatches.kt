package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

enum class GameRegion(
    val shortLabel: String,
    val displayLabel: String,
    val targetVsyncHz: Double,
    val internalFpsHint: String
) {
    NTSC_U(
        shortLabel = "NTSC-U",
        displayLabel = "USA (NTSC-U • 59.94 Hz)",
        targetVsyncHz = 59.94,
        internalFpsHint = "~30 FPS game / 59.94 Hz VSync"
    ),
    PAL(
        shortLabel = "PAL",
        displayLabel = "Europe (PAL • 50.00 Hz)",
        targetVsyncHz = 50.00,
        internalFpsHint = "~25 FPS game / 50.00 Hz VSync"
    ),
    NTSC_J(
        shortLabel = "NTSC-J",
        displayLabel = "Japan (NTSC-J • 59.94 Hz)",
        targetVsyncHz = 59.94,
        internalFpsHint = "~30 FPS game / 59.94 Hz VSync"
    )
}

data class GameRegionProfile(
    val serial: String,
    val region: GameRegion,
    val title: String
) {
    val vsyncLabel: String get() = "%.2f Hz".format(region.targetVsyncHz)
    val isPal: Boolean get() = region == GameRegion.PAL
}

data class PnachPatchEntry(
    val fileName: String,
    val path: String,
    val displayTitle: String,
    val serialHint: String,
    val sizeBytes: Long,
    val enabled: Boolean,
    val lineCount: Int
)

object Ps2RegionDetector {

    fun detectFromNameAndFile(fileName: String, filePath: String? = null): GameRegionProfile {
        val check = if (!filePath.isNullOrBlank()) {
            val f = File(filePath)
            if (f.exists()) LegoBatmanValidator.validateFile(f, fileName) else null
        } else {
            null
        }
        val detectedSerial = (check as? LegoBatmanCheck.Valid)?.discId.orEmpty()
        val combined = "$detectedSerial $fileName".uppercase().replace("_", "").replace("-", "").replace(".", "")

        return when {
            combined.contains("SLES55135") ||
                combined.contains("SLES55136") ||
                combined.contains("SLES55137") ||
                combined.contains("SLES") ||
                combined.contains("PAL") ||
                combined.contains("EUROPE") ||
                combined.contains("EUR") -> GameRegionProfile(
                serial = detectedSerial.takeIf { it.startsWith("SLES", ignoreCase = true) } ?: "SLES-55135",
                region = GameRegion.PAL,
                title = "LEGO Batman: The Videogame"
            )
            combined.contains("SLPS25908") ||
                combined.contains("SLPS") ||
                combined.contains("JAPAN") ||
                combined.contains("JAP") -> GameRegionProfile(
                serial = detectedSerial.takeIf { it.startsWith("SLPS", ignoreCase = true) } ?: "SLPS-25908",
                region = GameRegion.NTSC_J,
                title = "LEGO Batman: The Videogame"
            )
            else -> GameRegionProfile(
                serial = detectedSerial.takeIf { it.startsWith("SLUS", ignoreCase = true) } ?: "SLUS-21785",
                region = GameRegion.NTSC_U,
                title = "LEGO Batman: The Videogame"
            )
        }
    }
}

class PnachPatchManager(private val context: Context) {

    fun getPatchesDir(): File = File(context.filesDir, "system/pcsx2/patches").apply { mkdirs() }

    fun listPatches(): List<PnachPatchEntry> {
        val dir = getPatchesDir()
        return dir.listFiles()
            ?.filter { file ->
                file.isFile && (
                    file.name.endsWith(".pnach", ignoreCase = true) ||
                        file.name.endsWith(".pnach.disabled", ignoreCase = true)
                    )
            }
            ?.sortedBy { it.name.lowercase() }
            ?.map { file ->
                val enabled = file.name.endsWith(".pnach", ignoreCase = true)
                val baseName = file.name
                    .removeSuffix(".disabled")
                    .removeSuffix(".DISABLED")
                    .removeSuffix(".pnach")
                    .removeSuffix(".PNACH")
                val lines = try {
                    file.readLines()
                } catch (_: Exception) {
                    emptyList()
                }
                val titleFromComment = lines
                    .firstOrNull { it.trimStart().startsWith("gametitle=", ignoreCase = true) }
                    ?.substringAfter('=')
                    ?.trim()
                    .orEmpty()
                val patchLineCount = lines.count { it.trimStart().startsWith("patch=", ignoreCase = true) }
                val serialHint = when {
                    baseName.contains("SLUS", ignoreCase = true) || baseName.uppercase().startsWith("A") -> "NTSC-U"
                    baseName.contains("SLES", ignoreCase = true) -> "PAL"
                    baseName.contains("SLPS", ignoreCase = true) -> "NTSC-J"
                    else -> "CRC: ${baseName.take(8).uppercase()}"
                }
                PnachPatchEntry(
                    fileName = file.name,
                    path = file.absolutePath,
                    displayTitle = titleFromComment.ifBlank { baseName },
                    serialHint = serialHint,
                    sizeBytes = file.length(),
                    enabled = enabled,
                    lineCount = patchLineCount
                )
            }
            ?: emptyList()
    }

    fun togglePatch(entry: PnachPatchEntry, enable: Boolean): Boolean {
        val src = File(entry.path)
        if (!src.exists()) return false
        val targetName = if (enable) {
            src.name.removeSuffix(".disabled").removeSuffix(".DISABLED")
        } else {
            if (src.name.endsWith(".disabled", ignoreCase = true)) src.name else "${src.name}.disabled"
        }
        if (targetName == src.name) return true
        val dst = File(src.parentFile, targetName)
        return src.renameTo(dst)
    }

    fun deletePatch(entry: PnachPatchEntry): Boolean {
        return File(entry.path).delete()
    }

    fun importPatchFromUri(uri: Uri): ImportResult {
        val rawName = resolveDisplayName(uri)
        val cleanName = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        if (!cleanName.endsWith(".pnach", ignoreCase = true)) {
            return ImportResult.Error("Format tidak didukung. Pilih file patch PCSX2 berekstensi .pnach.")
        }
        val destDir = getPatchesDir()
        var tempFile: File? = null
        return try {
            val finalFile = File(destDir, cleanName)
            val part = File(destDir, "$cleanName.part")
            tempFile = part
            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error("Tidak dapat membuka file patch .pnach.")
            var totalBytes = 0L
            input.use { ins ->
                BufferedOutputStream(FileOutputStream(part), 32 * 1024).use { outs ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        totalBytes += n
                        if (totalBytes > 2L * 1024L * 1024L) {
                            part.delete()
                            return ImportResult.Error("File .pnach terlalu besar (maks. 2 MB).")
                        }
                        outs.write(buf, 0, n)
                    }
                    outs.flush()
                }
            }
            val text = part.readText(Charsets.UTF_8)
            val hasValidDirective = text.lineSequence().any { line ->
                val t = line.trim()
                t.startsWith("patch=", ignoreCase = true) ||
                    t.startsWith("gametitle=", ignoreCase = true) ||
                    t.startsWith("comment=", ignoreCase = true) ||
                    t.startsWith("//") ||
                    t.startsWith("[")
            }
            if (text.isBlank() || !hasValidDirective) {
                part.delete()
                return ImportResult.Error("Isi file .pnach tidak berisi baris patch PCSX2 yang valid.")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            tempFile = null
            ImportResult.Success(finalFile.name, finalFile.length(), detail = "Patch .pnach siap digunakan")
        } catch (e: Exception) {
            tempFile?.delete()
            ImportResult.Error("Gagal mengimpor .pnach: ${e.localizedMessage ?: "error"}")
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) {
                val n = c.getString(idx)
                if (!n.isNullOrBlank()) return n
            }
        }
        return "custom_patch_${System.currentTimeMillis()}.pnach"
    }
}
