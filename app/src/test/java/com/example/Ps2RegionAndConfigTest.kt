package com.example

import com.example.data.BlendingAccuracyMode
import com.example.data.ColorPreset
import com.example.data.CpuSimdInfo
import com.example.data.DeviceHardwareProfile
import com.example.data.DeviceTier
import com.example.data.GameRegion
import com.example.data.GpuFamily
import com.example.data.HwDownloadMode
import com.example.data.Ps2RegionDetector
import com.example.data.RenderBackendMode
import com.example.data.ThermalStateLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ps2RegionAndConfigTest {

    @Test
    fun detectNtscUBySerialOrDefault() {
        val profile = Ps2RegionDetector.detectFromNameAndFile("LEGO Batman (USA) [SLUS-21785].iso")
        assertEquals(GameRegion.NTSC_U, profile.region)
        assertEquals("SLUS-21785", profile.serial)
        assertEquals(59.94, profile.region.targetVsyncHz, 0.001)
        assertFalse(profile.isPal)
    }

    @Test
    fun detectPalBySerialAndRegionName() {
        val profile = Ps2RegionDetector.detectFromNameAndFile("LEGO Batman (Europe) SLES_55135.iso")
        assertEquals(GameRegion.PAL, profile.region)
        assertEquals("SLES-55135", profile.serial)
        assertEquals(50.00, profile.region.targetVsyncHz, 0.001)
        assertTrue(profile.isPal)
    }

    @Test
    fun detectNtscJBySerial() {
        val profile = Ps2RegionDetector.detectFromNameAndFile("LEGO_Batman_SLPS_25908.chd")
        assertEquals(GameRegion.NTSC_J, profile.region)
        assertEquals("SLPS-25908", profile.serial)
        assertEquals(59.94, profile.region.targetVsyncHz, 0.001)
    }

    @Test
    fun deviceProfileFastmemSafetyAndVulkanRecommendation() {
        val lowRam = DeviceHardwareProfile(
            tier = DeviceTier.LOW,
            totalRamGb = 3.8f,
            cpuCores = 8,
            is64Bit = true,
            glesMajor = 3,
            glesVersion = "3.2",
            socHint = "mt6765",
            gpuName = "PowerVR GE8320",
            gpuFamily = GpuFamily.POWERVR,
            supportsVulkan11 = false,
            cpuSimd = CpuSimdInfo(hasNeon = true, hasCrc32 = false),
            thermalState = ThermalStateLabel.NORMAL,
            recommendedFboWidth = 640,
            recommendedFboHeight = 448,
            summary = "low"
        )
        assertFalse(lowRam.fastmemSafe)
        val lowRec = lowRam.recommendedSettings()
        assertEquals(RenderBackendMode.FORCE_GLES, lowRec.backendMode)
        assertFalse(lowRec.fastMemory)
        assertEquals(BlendingAccuracyMode.BASIC, lowRec.blendingAccuracy)
        assertEquals(HwDownloadMode.NO_READBACKS, lowRec.hwDownloadMode)

        val midVk = lowRam.copy(
            tier = DeviceTier.BALANCED,
            totalRamGb = 6.0f,
            supportsVulkan11 = true,
            recommendedFboWidth = 1280,
            recommendedFboHeight = 896
        )
        assertTrue(midVk.fastmemSafe)
        val midRec = midVk.recommendedSettings()
        assertEquals(RenderBackendMode.AUTO_VULKAN, midRec.backendMode)
        assertTrue(midRec.fastMemory)
        assertEquals(BlendingAccuracyMode.MEDIUM, midRec.blendingAccuracy)
        assertEquals(HwDownloadMode.ACCURATE, midRec.hwDownloadMode)
    }

    @Test
    fun colorPresetStandardIsNeutral() {
        val std = ColorPreset.PS2_STANDARD
        assertEquals(0.0f, std.brightness, 0.0001f)
        assertEquals(1.0f, std.contrast, 0.0001f)
        assertEquals(1.0f, std.gamma, 0.0001f)
        assertEquals(1.0f, std.saturation, 0.0001f)
        assertFalse(std.expandTvRange)
    }
}
