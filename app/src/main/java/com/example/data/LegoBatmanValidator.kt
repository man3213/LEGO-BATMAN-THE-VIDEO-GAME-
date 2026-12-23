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

    // Official PlayStation 2 serial IDs for LEGO Batman: The Videogame
    private val ALLOWED_PS2_IDS = listOf("SLUS21785", "SLES55135", "SLPS25908")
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
            LegoBatmanCheck.Rejected("Tidak dapat membaca header file game PS2.")
        }
    }

    /**
     * Fast pre-flight check directly on a seekable FileChannel (e.g. from SAF ContentResolver)
     * so wrong games are blocked in milliseconds before copying gigabytes of data.
     */
    fun validateChannel(ch: FileChannel, fileLength: Long, originalName: String): LegoBatmanCheck {
        val ext = originalName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "iso" -> validateIsoReader(RandomAccessIsoReader(ch, fileLength))
            "bin", "img" -> validateBinOrIso(ch, fileLength)
            "chd" -> validateChd(ch, fileLength, originalName)
            "gz", "cso" -> validateByNameFallback(originalName, "Format .$ext")
            else -> LegoBatmanCheck.Rejected(
                "Diblokir: Format .$ext tidak didukung untuk PS2. Pilih LEGO Batman PS2 (.iso / .chd / .bin)."
            )
        }
    }

    private fun validateBinOrIso(ch: FileChannel, fileLength: Long): LegoBatmanCheck {
        // Detect standard 2048-byte ISO layout vs raw 2352-byte CD/DVD Mode 1/2 BIN layout
        val isoReader = RandomAccessIsoReader(ch, fileLength)
        val isoPvd = isoReader.readSector(16L)
        if (isoPvd != null && isValidPvd(isoPvd)) {
            return validateIsoReader(isoReader)
        }
        val mode2Reader = RawBinSectorReader(ch, fileLength, RAW_MODE2_DATA_OFFSET)
        val m2Pvd = mode2Reader.readSector(16L)
        if (m2Pvd != null && isValidPvd(m2Pvd)) {
            return validateIsoReader(mode2Reader)
        }
        val mode1Reader = RawBinSectorReader(ch, fileLength, RAW_MODE1_DATA_OFFSET)
        val m1Pvd = mode1Reader.readSector(16L)
        if (m1Pvd != null && isValidPvd(m1Pvd)) {
            return validateIsoReader(mode1Reader)
        }
        return LegoBatmanCheck.Rejected("File .bin/.iso ini bukan image disc PS2 (ISO-9660) yang sah.")
    }

    private fun isValidPvd(pvd: ByteArray): Boolean {
        if (pvd.size < 190) return false
        val type = pvd[0].toInt() and 0xFF
        val magic = ascii(pvd, 1, 5)
        return type == 1 && magic == "CD001"
    }

    private fun validateIsoReader(reader: SectorReader): LegoBatmanCheck {
        val pvd = reader.readSector(16L)
            ?: return LegoBatmanCheck.Rejected("Struktur disc ISO PS2 tidak valid.")
        if (!isValidPvd(pvd)) {
            return LegoBatmanCheck.Rejected("File ini bukan image disc PS2 (ISO-9660) yang sah.")
        }

        val volumeId = ascii(pvd, 40, 32).trim()
        val systemId = ascii(pvd, 8, 32).trim()

        // Root directory record lives at offset 156 of Primary Volume Descriptor
        val rootLba = readLeUInt32(pvd, 158)
        val rootLen = readLeUInt32(pvd, 166).coerceAtMost(512L * 1024L).toInt()
        if (rootLba <= 0L || rootLen <= 0) {
            return LegoBatmanCheck.Rejected("Direktori root disc PS2 tidak ditemukan.")
        }

        val rootEntries = readDirectory(reader, rootLba, rootLen)

        // Explicitly reject PSP UMD images so only PS2 builds are allowed
        val isPspDisc = rootEntries.any {
            it.name.equals("UMD_DATA.BIN", ignoreCase = true) ||
                (it.isDir && it.name.equals("PSP_GAME", ignoreCase = true))
        }
        if (isPspDisc) {
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: File ini adalah game PSP, bukan PS2. Port ini khusus LEGO Batman PS2 (SLUS-21785 / SLES-55135 / SLPS-25908).",
                detectedTitle = "PSP Game ($volumeId)"
            )
        }

        var detectedId: String? = null
        var hasPs2BootKey = false

        // 1. Parse PS2 SYSTEM.CNF (contains definitive BOOT2 = cdrom0:\SLUS_217.85;1)
        val sysCnfEntry = rootEntries.firstOrNull { !it.isDir && it.name.equals("SYSTEM.CNF", ignoreCase = true) }
        if (sysCnfEntry != null && sysCnfEntry.size in 4..8192) {
            val cnfBytes = readFileSlice(reader, sysCnfEntry.lba, sysCnfEntry.size)
            if (cnfBytes != null) {
                val cnfText = ascii(cnfBytes, 0, cnfBytes.size)
                val parsed = parseSystemCnf(cnfText)
                if (parsed != null) {
                    detectedId = parsed.serial
                    hasPs2BootKey = parsed.isBoot2
                }
            }
        }

        // 2. Fallback: look for executable directly in root matching PS2 serial pattern (e.g. SLUS_217.85)
        if (detectedId.isNullOrBlank()) {
            val exeEntry = rootEntries.firstOrNull { entry ->
                !entry.isDir && Regex("^(SLUS|SLES|SLPS|SLPM|SCUS|SCES|SCPS|SLKA|SLAJ)[_-]\\d{3}\\.?\\d{2}$", RegexOption.IGNORE_CASE)
                    .matches(entry.name)
            }
            if (exeEntry != null) {
                detectedId = exeEntry.name
                hasPs2BootKey = systemId.contains("PLAYSTATION", ignoreCase = true) ||
                    volumeId.contains("LEGO", ignoreCase = true) ||
                    ALLOWED_PS2_IDS.any { normalizeId(exeEntry.name).startsWith(it) }
            }
        }

        // Block PS1 discs that have BOOT = instead of BOOT2 =
        if (!hasPs2BootKey && detectedId != null && sysCnfEntry != null) {
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: File ini bukan disc PS2 (kemungkinan PS1) [$detectedId]. Port ini khusus LEGO Batman PS2 (SLUS-21785 / SLES-55135 / SLPS-25908).",
                detectedId = detectedId,
                detectedTitle = volumeId.ifBlank { null }
            )
        }

        return evaluateMetadata(detectedId, volumeId, hasPs2BootKey)
    }

    private fun validateChd(ch: FileChannel, fileLength: Long, originalName: String): LegoBatmanCheck {
        if (fileLength < 16L) return LegoBatmanCheck.Rejected("Header file .chd tidak valid.")
        val header = readBytesAt(ch, 0L, 16) ?: return LegoBatmanCheck.Unknown
        if (ascii(header, 0, 8) != "MComprHD") {
            return LegoBatmanCheck.Rejected("File .chd rusak atau bukan format CHD MAME/Libretro yang sah.")
        }
        return validateByNameFallback(originalName, "Format .chd")
    }

    private fun validateByNameFallback(originalName: String, sourceLabel: String): LegoBatmanCheck {
        val norm = originalName.lowercase().replace(Regex("[^a-z0-9]"), "")
        val isSequel = norm.contains("batman2") || norm.contains("batman3") ||
            norm.contains("dcsuperheroes") || norm.contains("beyondgotham")
        val isPsp = norm.contains("ulus10380") || norm.contains("ules01151") || norm.contains("psp")
        if (isPsp) {
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: $sourceLabel terdeteksi sebagai versi PSP. Port ini khusus LEGO Batman PS2 (SLUS-21785 / SLES-55135 / SLPS-25908)."
            )
        }
        val idMatched = ALLOWED_PS2_IDS.any { norm.contains(it.lowercase()) }
        val nameMatched = norm.contains("lego") && norm.contains("batman") && !isSequel
        return if (idMatched || nameMatched) {
            val matchedId = ALLOWED_PS2_IDS.firstOrNull { norm.contains(it.lowercase()) }
                ?.let { formatSerial(it) } ?: "SLUS-21785"
            LegoBatmanCheck.Valid(discId = matchedId, title = "LEGO Batman: The Videogame (PS2)")
        } else {
            LegoBatmanCheck.Rejected(
                reason = "Diblokir: $sourceLabel bukan LEGO Batman: The Videogame PS2 (SLUS-21785 / SLES-55135 / SLPS-25908)."
            )
        }
    }

    private fun evaluateMetadata(rawId: String?, rawVolumeId: String?, hasPs2BootKey: Boolean): LegoBatmanCheck {
        val cleanId = normalizeId(rawId)
        val idMatched = cleanId.isNotEmpty() && ALLOWED_PS2_IDS.any { cleanId.startsWith(it) }

        val cleanVol = rawVolumeId?.trim().orEmpty()
        val lowerVol = cleanVol.lowercase()
        val isSequel = lowerVol.contains("batman 2") || lowerVol.contains("batman2") ||
            lowerVol.contains("batman 3") || lowerVol.contains("batman3") ||
            lowerVol.contains("dc super heroes") || lowerVol.contains("beyond gotham")

        if (idMatched && (hasPs2BootKey || rawId != null)) {
            val displayId = formatSerial(cleanId)
            return LegoBatmanCheck.Valid(discId = displayId, title = "LEGO Batman: The Videogame")
        }

        // Strict lock: if disc has a serial ID and it's NOT one of the 3 official LEGO Batman PS2 IDs, reject it!
        if (cleanId.isNotEmpty() && !idMatched) {
            val detected = if (cleanVol.isNotBlank()) "$cleanVol [$rawId]" else "[$rawId]"
            return LegoBatmanCheck.Rejected(
                reason = "Diblokir: '$detected' bukan LEGO Batman PS2. Port ini khusus LEGO Batman: The Videogame PS2 (SLUS-21785 / SLES-55135 / SLPS-25908).",
                detectedId = rawId,
                detectedTitle = cleanVol.ifBlank { null }
            )
        }

        if (hasPs2BootKey && lowerVol.contains("lego") && lowerVol.contains("batman") && !isSequel) {
            return LegoBatmanCheck.Valid(discId = "PS2-LEGO-BATMAN", title = "LEGO Batman: The Videogame")
        }

        val detail = if (cleanVol.isNotBlank()) {
            "Diblokir: '$cleanVol' bukan LEGO Batman PS2. Port ini khusus SLUS-21785 / SLES-55135 / SLPS-25908."
        } else {
            "Diblokir: Identitas disc PS2 (SYSTEM.CNF) tidak cocok. Port ini khusus LEGO Batman PS2 (SLUS-21785 / SLES-55135 / SLPS-25908)."
        }
        return LegoBatmanCheck.Rejected(reason = detail, detectedId = rawId, detectedTitle = cleanVol.ifBlank { null })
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

    private fun normalizeId(raw: String?): String =
        raw?.uppercase()?.replace(Regex("[^A-Z0-9]"), "").orEmpty()

    private fun formatSerial(cleanId: String): String {
        return if (cleanId.length >= 9) {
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
