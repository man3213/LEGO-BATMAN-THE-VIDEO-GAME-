package com.example

import com.example.data.LegoBatmanCheck
import com.example.data.LegoBatmanValidator
import com.example.data.Ps2BiosCheck
import com.example.data.Ps2BiosValidator
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegoBatmanValidatorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun acceptsValidSlus21785Ps2IsoEvenWithRandomName() {
        val iso = buildSyntheticPs2Iso(
            volumeId = "LEGO_BATMAN",
            systemCnf = "BOOT2 = cdrom0:\\SLUS_217.85;1\r\nVER = 1.00\r\nVMODE = NTSC\r\n"
        )
        val f = tmp.newFile("renamed_ps2.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected Valid but got $res", res is LegoBatmanCheck.Valid)
    }

    @Test
    fun acceptsValidSles55135AndSlps25908Ps2Iso() {
        val euIso = buildSyntheticPs2Iso(
            volumeId = "LEGO_BATMAN_PAL",
            systemCnf = "BOOT2 = cdrom0:\\SLES_551.35;1\r\nVER = 1.00\r\nVMODE = PAL\r\n"
        )
        val euFile = tmp.newFile("eu_copy.iso")
        euFile.writeBytes(euIso)
        assertTrue(LegoBatmanValidator.validateFile(euFile, euFile.name) is LegoBatmanCheck.Valid)

        val jpIso = buildSyntheticPs2Iso(
            volumeId = "LEGO_BATMAN_JP",
            systemCnf = "BOOT2 = cdrom0:\\SLPS_259.08;1\r\nVER = 1.00\r\nVMODE = NTSC\r\n"
        )
        val jpFile = tmp.newFile("jp_copy.iso")
        jpFile.writeBytes(jpIso)
        assertTrue(LegoBatmanValidator.validateFile(jpFile, jpFile.name) is LegoBatmanCheck.Valid)
    }

    @Test
    fun acceptsNonOriginalModdedAndRepackedLegoBatmanIsos() {
        // Modded disc with custom ELF serial and BOOT2
        val moddedIso = buildSyntheticPs2Iso(
            volumeId = "LEGO_BATMAN",
            systemCnf = "BOOT2 = cdrom0:\\MOD_999.01;1\r\n"
        )
        val moddedFile = tmp.newFile("custom_mod.iso")
        moddedFile.writeBytes(moddedIso)
        assertTrue(LegoBatmanValidator.validateFile(moddedFile, moddedFile.name) is LegoBatmanCheck.Valid)

        // Non-original rebuilt ISO with generic volume ID and missing SYSTEM.CNF
        val rebuiltIso = buildSyntheticPs2Iso(
            volumeId = "PS2DVD",
            systemCnf = null
        )
        val rebuiltFile = tmp.newFile("LEGO_Batman_Indo_Repack.iso")
        rebuiltFile.writeBytes(rebuiltIso)
        assertTrue(LegoBatmanValidator.validateFile(rebuiltFile, rebuiltFile.name) is LegoBatmanCheck.Valid)

        // Rebuilt ISO with numeric timestamp volume label from ImgBurn/UltraISO
        val tsIso = buildSyntheticPs2Iso(
            volumeId = "20261223_1100",
            systemCnf = "BOOT2 = cdrom0:\\GAME.ELF;1\r\n"
        )
        val tsFile = tmp.newFile("Lego_Batman_The_Videogame_Mod.iso")
        tsFile.writeBytes(tsIso)
        assertTrue(LegoBatmanValidator.validateFile(tsFile, tsFile.name) is LegoBatmanCheck.Valid)

        // BOOT= (non-BOOT2) unofficial/repacked LEGO Batman disc
        val boot1Iso = buildSyntheticPs2Iso(
            volumeId = "LEGO_BATMAN",
            systemCnf = "BOOT = cdrom:\\SLUS_217.85;1\r\n"
        )
        val boot1File = tmp.newFile("lego_batman_repack.iso")
        boot1File.writeBytes(boot1Iso)
        assertTrue(LegoBatmanValidator.validateFile(boot1File, boot1File.name) is LegoBatmanCheck.Valid)
    }

    @Test
    fun acceptsUdfOrNonStandardContainerLegoBatmanFiles() {
        // Non-ISO-9660 / UDF-only file named LEGO Batman
        val udfLike = tmp.newFile("LEGO_Batman_UDF.iso")
        udfLike.writeBytes(ByteArray(4096) { 0x42 })
        assertTrue(LegoBatmanValidator.validateFile(udfLike, udfLike.name) is LegoBatmanCheck.Valid)

        // CSO / ZSO magic even inside .iso extension
        val csoAsIso = tmp.newFile("LEGO_Batman_Compressed.iso")
        csoAsIso.writeBytes("CISO".toByteArray(Charsets.ISO_8859_1) + ByteArray(128))
        assertTrue(LegoBatmanValidator.validateFile(csoAsIso, csoAsIso.name) is LegoBatmanCheck.Valid)

        // .zso format
        val zso = tmp.newFile("LEGO_Batman_2_Mod.zso")
        zso.writeBytes("ZISO".toByteArray(Charsets.ISO_8859_1) + ByteArray(128))
        assertTrue(LegoBatmanValidator.validateFile(zso, zso.name) is LegoBatmanCheck.Valid)
    }

    @Test
    fun acceptsValidRaw2352Mode2BinAndIsoPs2Disc() {
        val iso = buildSyntheticPs2Iso(
            volumeId = "LEGO_BATMAN",
            systemCnf = "BOOT2 = cdrom0:\\SLUS_217.85;1\r\nVER = 1.00\r\n"
        )
        val bin = wrapAsRawMode2Bin(iso)
        val f = tmp.newFile("lego_batman_ps2.bin")
        f.writeBytes(bin)
        assertTrue("Expected Valid BIN", LegoBatmanValidator.validateFile(f, f.name) is LegoBatmanCheck.Valid)

        val rawAsIso = tmp.newFile("raw_dump.iso")
        rawAsIso.writeBytes(bin)
        assertTrue("Expected Valid raw 2352 ISO", LegoBatmanValidator.validateFile(rawAsIso, rawAsIso.name) is LegoBatmanCheck.Valid)
    }

    @Test
    fun blocksOtherPs2GameEvenIfRenamedToLegoBatman() {
        val iso = buildSyntheticPs2Iso(
            volumeId = "GTA_SAN_ANDREAS",
            systemCnf = "BOOT2 = cdrom0:\\SLUS_209.46;1\r\nVER = 1.03\r\n"
        )
        val f = tmp.newFile("LEGO_Batman_PS2.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected Rejected but got $res", res is LegoBatmanCheck.Rejected)
    }

    @Test
    fun blocksPspDiscEvenIfLegoBatman() {
        val iso = buildSyntheticPspIso("LEGO_BATMAN")
        val f = tmp.newFile("LEGO_Batman_PSP.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected PSP disc Rejected but got $res", res is LegoBatmanCheck.Rejected)
    }

    @Test
    fun validatesChdHeaderAndBlocksInvalidOrPspNames() {
        val goodChd = tmp.newFile("LEGO_Batman_SLUS_21785.chd")
        goodChd.writeBytes("MComprHD".toByteArray(Charsets.ISO_8859_1) + ByteArray(64))
        assertTrue(LegoBatmanValidator.validateFile(goodChd, goodChd.name) is LegoBatmanCheck.Valid)

        val badGameChd = tmp.newFile("God_of_War_2.chd")
        badGameChd.writeBytes("MComprHD".toByteArray(Charsets.ISO_8859_1) + ByteArray(64))
        assertTrue(LegoBatmanValidator.validateFile(badGameChd, badGameChd.name) is LegoBatmanCheck.Rejected)

        val pspChd = tmp.newFile("LEGO_Batman_ULUS10380.chd")
        pspChd.writeBytes("MComprHD".toByteArray(Charsets.ISO_8859_1) + ByteArray(64))
        assertTrue(LegoBatmanValidator.validateFile(pspChd, pspChd.name) is LegoBatmanCheck.Rejected)

        val corruptChd = tmp.newFile("LEGO_Batman.chd")
        corruptChd.writeBytes(ByteArray(128) { 0x33 })
        assertTrue(LegoBatmanValidator.validateFile(corruptChd, corruptChd.name) is LegoBatmanCheck.Rejected)
    }

    @Test
    fun blocksRandomNonLegoBatmanFile() {
        val junk = tmp.newFile("Random_Game.iso")
        junk.writeBytes(ByteArray(4096) { 0x42 })
        assertTrue(LegoBatmanValidator.validateFile(junk, junk.name) is LegoBatmanCheck.Rejected)
    }

    @Test
    fun validatesPs2BiosFiles() {
        val goodBios = tmp.newFile("SCPH-39001_USA.bin")
        goodBios.writeBytes(ByteArray(4 * 1024 * 1024))
        val res = Ps2BiosValidator.validateFile(goodBios, goodBios.name)
        assertTrue("Expected Valid BIOS but got $res", res is Ps2BiosCheck.Valid && res.isMainRom)

        val auxBios = tmp.newFile("SCPH-39001.nvm")
        auxBios.writeBytes(ByteArray(1024))
        val auxRes = Ps2BiosValidator.validateFile(auxBios, auxBios.name)
        assertTrue("Expected Valid AUX BIOS but got $auxRes", auxRes is Ps2BiosCheck.Valid && !auxRes.isMainRom)

        val tinyBios = tmp.newFile("fake_bios.bin")
        tinyBios.writeBytes(ByteArray(1024))
        assertTrue(Ps2BiosValidator.validateFile(tinyBios, tinyBios.name) is Ps2BiosCheck.Rejected)

        val badExt = tmp.newFile("bios.txt")
        badExt.writeBytes(ByteArray(4 * 1024 * 1024))
        assertTrue(Ps2BiosValidator.validateFile(badExt, badExt.name) is Ps2BiosCheck.Rejected)
    }

    private fun buildSyntheticPs2Iso(volumeId: String, systemCnf: String?): ByteArray {
        val sectorSize = 2048
        val totalSectors = 20
        val disc = ByteArray(totalSectors * sectorSize)

        val pvd = 16 * sectorSize
        disc[pvd] = 1
        "CD001".toByteArray(Charsets.ISO_8859_1).copyInto(disc, pvd + 1)
        "PLAYSTATION".toByteArray(Charsets.ISO_8859_1).copyInto(disc, pvd + 8)
        volumeId.padEnd(32).take(32).toByteArray(Charsets.ISO_8859_1).copyInto(disc, pvd + 40)
        putLe32(disc, pvd + 158, 17)
        putLe32(disc, pvd + 166, sectorSize)

        if (systemCnf != null) {
            val cnfBytes = systemCnf.toByteArray(Charsets.ISO_8859_1)
            writeDirRecord(disc, 17 * sectorSize, "SYSTEM.CNF;1", 18, cnfBytes.size, false)
            cnfBytes.copyInto(disc, 18 * sectorSize)
        }
        return disc
    }

    private fun buildSyntheticPspIso(volumeId: String): ByteArray {
        val sectorSize = 2048
        val totalSectors = 20
        val disc = ByteArray(totalSectors * sectorSize)

        val pvd = 16 * sectorSize
        disc[pvd] = 1
        "CD001".toByteArray(Charsets.ISO_8859_1).copyInto(disc, pvd + 1)
        volumeId.padEnd(32).take(32).toByteArray(Charsets.ISO_8859_1).copyInto(disc, pvd + 40)
        putLe32(disc, pvd + 158, 17)
        putLe32(disc, pvd + 166, sectorSize)

        var pos = 17 * sectorSize
        pos += writeDirRecord(disc, pos, "UMD_DATA.BIN;1", 18, 32, false)
        writeDirRecord(disc, pos, "PSP_GAME", 19, sectorSize, true)
        return disc
    }

    private fun wrapAsRawMode2Bin(iso: ByteArray): ByteArray {
        val sectorSize = 2048
        val rawSize = 2352
        val count = iso.size / sectorSize
        val out = ByteArray(count * rawSize)
        for (i in 0 until count) {
            iso.copyInto(out, destinationOffset = i * rawSize + 24, startIndex = i * sectorSize, endIndex = (i + 1) * sectorSize)
        }
        return out
    }

    private fun writeDirRecord(buf: ByteArray, off: Int, name: String, lba: Int, size: Int, isDir: Boolean): Int {
        val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
        var recLen = 33 + nameBytes.size
        if (recLen % 2 != 0) recLen++
        buf[off] = recLen.toByte()
        putLe32(buf, off + 2, lba)
        putLe32(buf, off + 10, size)
        buf[off + 25] = if (isDir) 0x02 else 0x00
        buf[off + 32] = nameBytes.size.toByte()
        nameBytes.copyInto(buf, off + 33)
        return recLen
    }

    private fun putLe32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }
}
