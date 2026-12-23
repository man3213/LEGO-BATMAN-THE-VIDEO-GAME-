package com.example.data

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

sealed interface LegoBatmanCheck {
    data class Valid(val discId: String, val title: String) : LegoBatmanCheck
    data class Rejected(val reason: String, val detectedId: String? = null, val detectedTitle: String? = null) : LegoBatmanCheck
    data object Unknown : LegoBatmanCheck
}

object LegoBatmanValidator {

    // Known official & alternate PlayStation 2 serial IDs for LEGO Batman
    private val KNOWN_LEGO_BATMAN_PS2_IDS = listOf(
        "SLUS21785", // USA
        "SLES55135", // Europe / PAL
        "SLES55136", // Europe alt
        "SLES55137", // Europe alt
        "SLUS21786", // USA alt
        "SLPS25908", // Japan
        "SCUS97449"  // Variant reference if repacked
    )

    private val GENERIC_VOLUME_TOKENS = listOf(
        "lego", "batman", "gotham", "ttgames", "warner", "wb",
        "ps2", "dvd", "cdrom", "cd", "disc", "disk", "game", "iso", "rom",
        "new", "my", "mod", "repack", "patch", "rip", "unofficial", "custom",
        "indo", "bahasa", "usa", "eur", "pal", "ntsc", "jp", "jap", "asia",
        "boot", "data", "vol", "test", "backup", "play", "copy", "nonori", "fix"
    )

    private const val ISO_SECTOR_SIZE = 2048
    private const val RAW_SECTOR_SIZE = 2352
    private const val RAW_MODE2_DATA_OFFSET = 24
    private const val RAW_MODE1_DATA_OFFSET = 16

    fun isLegoBatmanFile(file: File, originalName: String = file.name): Boolean {
        return validateFile(file, originalName) is LegoBatmanCheck.Valid
    }

    fun validateFile(file: File, originalName: String = file.name): LegoBatmanCheck {
        if (!file.exists() || file.length() < 64L) {
            return LegoBatmanCheck.Rejected("File rusak atau terlalu kecil.")
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                validateChannel(raf.channel, file.length(), originalName)
            }
        } catch (_: Exception) {
            // Fallback to filename check if random-access fails on unusual SAF/storage nodes
            validateByNameFallback(originalName, "File game")
        }
    }

    /**
     * Fast pre-flight check directly on a seekable FileChannel (e.g. from SAF ContentResolver).
     * Accepts official PS2 dumps AND non-original, modded, repacked, custom-ELF, raw-BIN,
     * UDF-only, and compressed LEGO Batman images.
     */
    fun validateChannel(ch: FileChannel, fileLength: Long, originalName: String): LegoBatmanCheck {
        val ext = originalName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "iso", "bin", "img" -> validateDiscOrContainer(ch, fileLength, originalName, ext)
            "chd" -> validateChd(ch, fileLength, originalName)
            "gz", "cso", "zso" -> validateByNameFallback(originalName, "Format .$ext")
            else -> LegoBatmanCheck.Rejected(
                "Format .$ext tidak didukung. Pilih file LEGO Batman (.iso / .chd / .bin / .cso / .zso / .gz)."
            )
        }
    }

    private fun validateDiscOrContainer(
        ch: FileChannel,
        fileLength: Long,
        originalName: String,
        ext: String
    ): LegoBatmanCheck {
        // Detect compressed/container images even if renamed to .iso / .bin / .img
        val magic = readBytesAt(ch, 0L, 16)
        if (magic != null && magic.size >= 4) {
            val head8 = if (magic.size >= 8) ascii(magic, 0, 8) else ""
            val head4 = ascii(magic, 0, 4)
            val isGzip = (magic[0].toInt() and 0xFF) == 0x1F && (magic[1].toInt() and 0xFF) == 0x8B
            if (head8 == "MComprHD") return validateByNameFallback(originalName, "Format CHD (.$ext)")
            if (head4 == "CISO") return validateByNameFallback(originalName, "Format CSO (.$ext)")
            if (head4 == "ZISO") return validateByNameFallback(originalName, "Format ZSO (.$ext)")
            if (isGzip) return validateByNameFallback(originalName, "Format GZIP (.$ext)")
        }

        // Try standard 2048-byte ISO layout and raw 2352-byte Mode 2 / Mode 1 layouts
        val readers = listOf(
            RandomAccessIsoReader(ch, fileLength),
            RawBinSectorReader(ch, fileLength, RAW_MODE2_DATA_OFFSET),
            RawBinSectorReader(ch, fileLength, RAW_MODE1_DATA_OFFSET)
        )
        for (reader in readers) {
            for (pvdSector in listOf(16L, 17L)) {
                val pvd = reader.readSector(pvdSector)
                if (pvd != null && isValidPvd(pvd)) {
                    return validateIsoReader(reader, pvd, originalName)
                }
            }
        }

        // Non-standard / UDF-only / rebuilt / trimmed ISO without classic ISO-9660 PVD at sector 16/17:
        // Accept automatically if filename clearly identifies LEGO Batman.
        return validateByNameFallback(originalName, "Image .$ext")
    }

    private fun isValidPvd(pvd: ByteArray): Boolean {
        if (pvd.size < 190) return false
        val type = pvd[0].toInt() and 0xFF
        val magic = ascii(pvd, 1, 5)
        return type == 1 && magic == "CD001"
    }

    private fun validateIsoReader(
        reader: SectorReader,
        pvd: ByteArray,
        originalName: String
    ): LegoBatmanCheck {
        val volumeId = ascii(pvd, 40, 32).trim()
        val systemId = ascii(pvd, 8, 32).trim()

        val rootLba = readLeUInt32(pvd, 158)
        val rootLen = readLeUInt32(pvd, 166).coerceAtMost(512L * 1024L).toInt()
        val rootEntries = if (rootLba > 0L && rootLen > 0) {
            readDirectory(reader, rootLba, rootLen)
        } else {
            emptyList()
        }

        // Explicitly notify if this is a PSP UMD image (cannot boot inside a PS2 core)
        val isPspDisc = rootEntries.any {
            it.name.equals("UMD_DATA.BIN", ignoreCase = true) ||
                (it.isDir && it.name.equals("PSP_GAME", ignoreCase = true))
        }
        if (isPspDisc) {
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: File ini adalah disc PSP, bukan PS2. Emulator PS2 hanya dapat menjalankan file LEGO Batman PS2.",
                detectedTitle = "PSP Game ($volumeId)"
            )
        }

        var detectedId: String? = null
        var hasPs2BootKey = false

        // 1. Parse SYSTEM.CNF if present (handles BOOT2 and modified/custom BOOT entries)
        val sysCnfEntry = rootEntries.firstOrNull { !it.isDir && it.name.equals("SYSTEM.CNF", ignoreCase = true) }
        if (sysCnfEntry != null && sysCnfEntry.size in 4..16384) {
            val cnfBytes = readFileSlice(reader, sysCnfEntry.lba, sysCnfEntry.size)
            if (cnfBytes != null) {
                val parsed = parseSystemCnf(ascii(cnfBytes, 0, cnfBytes.size))
                if (parsed != null) {
                    detectedId = parsed.serial
                    hasPs2BootKey = parsed.isBoot2
                }
            }
        }

        // 2. Fallback: look for PS2 serial executable or any .ELF in root
        if (detectedId.isNullOrBlank()) {
            val exeEntry = rootEntries.firstOrNull { entry ->
                !entry.isDir && (
                    Regex("^(SLUS|SLES|SLPS|SLPM|SCUS|SCES|SCPS|SLKA|SLAJ)[_-]\\d{3}\\.?\\d{2}$", RegexOption.IGNORE_CASE)
                        .matches(entry.name) ||
                        entry.name.endsWith(".ELF", ignoreCase = true)
                    )
            }
            if (exeEntry != null) {
                detectedId = exeEntry.name
                hasPs2BootKey = systemId.contains("PLAYSTATION", ignoreCase = true) ||
                    isLegoBatmanText(volumeId) ||
                    isLegoBatmanText(originalName) ||
                    isKnownLegoBatmanId(exeEntry.name)
            }
        }

        return evaluateMetadata(
            rawId = detectedId,
            rawVolumeId = volumeId,
            originalName = originalName,
            hasPs2BootKey = hasPs2BootKey
        )
    }

    private fun validateChd(ch: FileChannel, fileLength: Long, originalName: String): LegoBatmanCheck {
        if (fileLength < 16L) return LegoBatmanCheck.Rejected("Header file .chd tidak valid.")
        val header = readBytesAt(ch, 0L, 16) ?: return validateByNameFallback(originalName, "Format .chd")
        if (ascii(header, 0, 8) != "MComprHD") {
            return LegoBatmanCheck.Rejected("File .chd rusak atau bukan format CHD MAME/Libretro yang sah.")
        }
        return validateByNameFallback(originalName, "Format .chd")
    }

    private fun validateByNameFallback(originalName: String, sourceLabel: String): LegoBatmanCheck {
        val norm = normalizeText(originalName)
        val isPsp = norm.contains("ulus10380") || norm.contains("ules01151") || norm.contains("uljs00159")
        if (isPsp) {
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: $sourceLabel terdeteksi sebagai versi PSP, bukan PS2."
            )
        }
        val matchedKnownId = KNOWN_LEGO_BATMAN_PS2_IDS.firstOrNull { norm.contains(it.lowercase()) }
        if (matchedKnownId != null || isLegoBatmanText(originalName)) {
            val discId = matchedKnownId?.let { formatSerial(it) } ?: "PS2-CUSTOM"
            val title = if (matchedKnownId != null) {
                "LEGO Batman: The Videogame"
            } else {
                "LEGO Batman (Custom / Non-Ori)"
            }
            return LegoBatmanCheck.Valid(discId = discId, title = title)
        }
        return LegoBatmanCheck.Rejected(
            reason = "Diblokir: $sourceLabel tidak terdeteksi sebagai game LEGO Batman."
        )
    }

    private fun evaluateMetadata(
        rawId: String?,
        rawVolumeId: String?,
        originalName: String,
        hasPs2BootKey: Boolean
    ): LegoBatmanCheck {
        val cleanId = normalizeId(rawId)
        val idMatched = isKnownLegoBatmanId(cleanId)
        val cleanVol = rawVolumeId?.trim().orEmpty()
        val volMatchesBatman = isLegoBatmanText(cleanVol)
        val nameMatchesBatman = isLegoBatmanText(originalName)

        // 1. Known official/alternate LEGO Batman PS2 serial (works with any filename)
        if (idMatched) {
            return LegoBatmanCheck.Valid(
                discId = formatSerial(cleanId),
                title = "LEGO Batman: The Videogame"
            )
        }

        // 2. Disc internal volume label clearly identifies LEGO Batman (accepts non-ori, modded, custom ELF, BOOT=)
        if (volMatchesBatman) {
            val displayId = if (cleanId.isNotEmpty()) formatSerial(cleanId) else "PS2-CUSTOM"
            val title = if (hasPs2BootKey) "LEGO Batman (Mod/Custom PS2)" else "LEGO Batman (Non-Ori/Custom)"
            return LegoBatmanCheck.Valid(discId = displayId, title = title)
        }

        // 3. Filename identifies LEGO Batman (accepts rebuilt/modded/repacked ISOs with blank, numeric, or generic volume ID)
        if (nameMatchesBatman) {
            if (isGenericOrEmptyVolumeId(cleanVol)) {
                val displayId = if (cleanId.isNotEmpty()) formatSerial(cleanId) else "PS2-CUSTOM"
                return LegoBatmanCheck.Valid(discId = displayId, title = "LEGO Batman (Non-Ori/Custom)")
            }
            val detected = if (cleanVol.isNotBlank() && rawId != null) "$cleanVol [$rawId]"
            else cleanVol.ifBlank { rawId ?: "Unknown" }
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: Isi disc '$detected' terdeteksi sebagai game lain, bukan LEGO Batman.",
                detectedId = rawId,
                detectedTitle = cleanVol.ifBlank { null }
            )
        }

        // 4. Neither ID, volume label, nor filename matches LEGO Batman
        val detail = if (cleanVol.isNotBlank() && rawId != null) {
            "Diblokir: '$cleanVol [$rawId]' bukan game LEGO Batman."
        } else if (cleanVol.isNotBlank()) {
            "Diblokir: '$cleanVol' bukan game LEGO Batman."
        } else {
            "Diblokir: File disc ini tidak terdeteksi sebagai game LEGO Batman."
        }
        return LegoBatmanCheck.Rejected(
            reason = detail,
            detectedId = rawId,
            detectedTitle = cleanVol.ifBlank { null }
        )
    }

    private fun isKnownLegoBatmanId(rawOrCleanId: String?): Boolean {
        val clean = normalizeId(rawOrCleanId)
        return clean.isNotEmpty() && KNOWN_LEGO_BATMAN_PS2_IDS.any { clean.startsWith(it) }
    }

    private fun isLegoBatmanText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val norm = normalizeText(text)
        return (norm.contains("lego") && norm.contains("batman")) ||
            norm.contains("legobat") ||
            norm.contains("lbatman")
    }

    private fun isGenericOrEmptyVolumeId(volumeId: String): Boolean {
        val trimmed = volumeId.trim()
        if (trimmed.isEmpty()) return true
        val lower = trimmed.lowercase()
        // Rebuilt ISOs from ImgBurn/UltraISO/mkisofs often have date/number-only labels like "20261223_1100"
        if (!lower.any { it in 'a'..'z' }) return true
        return GENERIC_VOLUME_TOKENS.any { lower.contains(it) }
    }

    private data class SystemCnfInfo(val serial: String?, val isBoot2: Boolean)

    private fun parseSystemCnf(text: String): SystemCnfInfo? {
        var boot2Serial: String? = null
        var boot1Serial: String? = null
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("BOOT2", ignoreCase = true) && line.contains("=")) {
                val rhs = line.substringAfter("=").trim()
                val filePart = rhs.substringAfterLast('\\').substringAfterLast('/').substringBefore(';').trim()
                if (filePart.isNotEmpty()) boot2Serial = filePart
            } else if (line.startsWith("BOOT", ignoreCase = true) && line.contains("=")) {
                val rhs = line.substringAfter("=").trim()
                val filePart = rhs.substringAfterLast('\\').substringAfterLast('/').substringBefore(';').trim()
                if (filePart.isNotEmpty()) boot1Serial = filePart
            }
        }
        return when {
            boot2Serial != null -> SystemCnfInfo(boot2Serial, isBoot2 = true)
            boot1Serial != null -> SystemCnfInfo(boot1Serial, isBoot2 = false)
            else -> null
        }
    }

    private fun normalizeText(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun normalizeId(raw: String?): String =
        raw?.uppercase()?.replace(Regex("[^A-Z0-9]"), "").orEmpty()

    private fun formatSerial(cleanId: String): String {
        return if (cleanId.length >= 9 && cleanId.take(4).all { it.isLetter() } && cleanId.substring(4, 9).all { it.isDigit() }) {
            "${cleanId.substring(0, 4)}-${cleanId.substring(4, 9)}"
        } else cleanId
    }

    private data class DirEntry(val name: String, val lba: Long, val size: Int, val isDir: Boolean)

    private fun readDirectory(reader: SectorReader, startLba: Long, totalBytes: Int): List<DirEntry> {
        val result = ArrayList<DirEntry>(16)
        val sectors = ((totalBytes + ISO_SECTOR_SIZE - 1) / ISO_SECTOR_SIZE).coerceIn(1, 32)
        for (s in 0 until sectors) {
            val buf = reader.readSector(startLba + s) ?: break
            var pos = 0
            while (pos < ISO_SECTOR_SIZE) {
                val recLen = buf[pos].toInt() and 0xFF
                if (recLen == 0) break
                if (pos + recLen > ISO_SECTOR_SIZE || recLen < 34) break
                val idLen = buf[pos + 32].toInt() and 0xFF
                if (pos + 33 + idLen <= ISO_SECTOR_SIZE && idLen > 0) {
                    val rawName = ascii(buf, pos + 33, idLen).substringBefore(';')
                    val lba = readLeUInt32(buf, pos + 2)
                    val size = readLeUInt32(buf, pos + 10).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val flags = buf[pos + 25].toInt() and 0xFF
                    val isDir = (flags and 0x02) != 0
                    if (rawName != "\u0000" && rawName != "\u0001") {
                        result.add(DirEntry(rawName, lba, size, isDir))
                    }
                }
                pos += recLen
            }
        }
        return result
    }

    private fun readFileSlice(reader: SectorReader, startLba: Long, byteLen: Int): ByteArray? {
        if (byteLen <= 0) return null
        val out = ByteArray(byteLen)
        var written = 0
        var lba = startLba
        while (written < byteLen) {
            val sec = reader.readSector(lba++) ?: return if (written > 0) out.copyOf(written) else null
            val copy = (byteLen - written).coerceAtMost(ISO_SECTOR_SIZE)
            System.arraycopy(sec, 0, out, written, copy)
            written += copy
        }
        return out
    }

    private interface SectorReader : Closeable {
        fun readSector(lba: Long): ByteArray?
        override fun close() {}
    }

    private class RandomAccessIsoReader(
        private val ch: FileChannel,
        private val fileLength: Long
    ) : SectorReader {
        override fun readSector(lba: Long): ByteArray? {
            val offset = lba * ISO_SECTOR_SIZE
            if (offset < 0L || offset + 64L > fileLength) return null
            return readBytesAt(ch, offset, ISO_SECTOR_SIZE.coerceAtMost((fileLength - offset).toInt()))
                ?.let { if (it.size == ISO_SECTOR_SIZE) it else it.copyOf(ISO_SECTOR_SIZE) }
        }
    }

    private class RawBinSectorReader(
        private val ch: FileChannel,
        private val fileLength: Long,
        private val dataOffset: Int
    ) : SectorReader {
        override fun readSector(lba: Long): ByteArray? {
            val offset = lba * RAW_SECTOR_SIZE + dataOffset
            if (offset < 0L || offset + 64L > fileLength) return null
            return readBytesAt(ch, offset, ISO_SECTOR_SIZE.coerceAtMost((fileLength - offset).toInt()))
                ?.let { if (it.size == ISO_SECTOR_SIZE) it else it.copyOf(ISO_SECTOR_SIZE) }
        }
    }

    private fun readBytesAt(ch: FileChannel, offset: Long, len: Int): ByteArray? {
        if (offset < 0L || len <= 0) return null
        return try {
            val buf = ByteBuffer.allocate(len)
            var total = 0
            while (total < len) {
                val n = ch.read(buf, offset + total)
                if (n <= 0) break
                total += n
            }
            if (total == 0) null
            else if (total == len) buf.array()
            else buf.array().copyOf(total)
        } catch (_: Exception) {
            null
        }
    }

    private fun readLeUInt32(b: ByteArray, off: Int): Long {
        return (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)
    }

    private fun ascii(b: ByteArray, off: Int, len: Int): String {
        val end = (off + len).coerceAtMost(b.size)
        return String(b, off, (end - off).coerceAtLeast(0), Charsets.ISO_8859_1)
    }
}

sealed interface Ps2BiosCheck {
    data class Valid(val regionHint: String, val isMainRom: Boolean) : Ps2BiosCheck
    data class Rejected(val reason: String) : Ps2BiosCheck
}

object Ps2BiosValidator {
    val SUPPORTED_EXTENSIONS = setOf("bin", "rom", "rom0", "rom1", "rom2", "erom", "mec", "nvm")
    private val AUX_EXTENSIONS = setOf("mec", "nvm", "rom1", "rom2", "erom")

    fun validateFile(file: File, originalName: String = file.name): Ps2BiosCheck {
        val ext = originalName.substringAfterLast('.', "").lowercase()
        if (ext !in SUPPORTED_EXTENSIONS) {
            return Ps2BiosCheck.Rejected("Format .$ext bukan file BIOS PS2. Gunakan .bin / .rom / .nvm / .mec.")
        }
        val size = file.length()
        if (size <= 0L) {
            return Ps2BiosCheck.Rejected("File BIOS kosong atau rusak.")
        }
        if (ext in AUX_EXTENSIONS) {
            return Ps2BiosCheck.Valid(regionHint = "Aux (${ext.uppercase()})", isMainRom = false)
        }
        // Standard PS2 main ROM0 BIOS dump is 4 MB (4,194,304 bytes), allow 512 KB–16 MB range for variants
        if (size < 512L * 1024L || size > 16L * 1024L * 1024L) {
            return Ps2BiosCheck.Rejected("Ukuran file BIOS PS2 tidak valid (${size / 1024} KB). BIOS PS2 utama umumnya 4 MB.")
        }
        val nameLower = originalName.lowercase()
        val region = when {
            nameLower.contains("usa") || nameLower.contains("us") || nameLower.contains("39001") || nameLower.contains("70012") -> "USA (NTSC-U)"
            nameLower.contains("eur") || nameLower.contains("eu") || nameLower.contains("39004") || nameLower.contains("70004") || nameLower.contains("77004") -> "Europe (PAL)"
            nameLower.contains("jap") || nameLower.contains("jp") || nameLower.contains("10000") || nameLower.contains("39000") || nameLower.contains("70000") -> "Japan (NTSC-J)"
            nameLower.contains("asia") || nameLower.contains("hk") -> "Asia"
            else -> detectRegionFromHeader(file)
        }
        return Ps2BiosCheck.Valid(regionHint = region, isMainRom = true)
    }

    private fun detectRegionFromHeader(file: File): String {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val sampleSize = raf.length().coerceAtMost(512L * 1024L).toInt()
                val buf = ByteArray(sampleSize)
                raf.readFully(buf)
                val text = String(buf, Charsets.ISO_8859_1)
                when {
                    text.contains("ROMVER") || text.contains("PS2") || text.contains("RESET") -> {
                        when {
                            Regex("0[12]\\d{2}A").containsMatchIn(text) -> "USA (NTSC-U)"
                            Regex("0[12]\\d{2}E").containsMatchIn(text) -> "Europe (PAL)"
                            Regex("0[12]\\d{2}J").containsMatchIn(text) -> "Japan (NTSC-J)"
                            Regex("0[12]\\d{2}H").containsMatchIn(text) -> "Asia"
                            else -> "PS2 BIOS"
                        }
                    }
                    else -> "PS2 BIOS"
                }
            }
        } catch (_: Exception) {
            "PS2 BIOS"
        }
    }
}
